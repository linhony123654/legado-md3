package main

import (
	"context"
	"database/sql"
	"errors"
	"log"
	"net/http"
	"sync"
	"time"

	"github.com/google/uuid"
)

func (s *ReaderServer) clearRetryBackoff(id string) {
	s.retryMu.Lock()
	delete(s.retries, id)
	s.retryMu.Unlock()
}

func (s *ReaderServer) shouldRetryBook(id string, now time.Time) bool {
	s.retryMu.Lock()
	defer s.retryMu.Unlock()
	if st, ok := s.retries[id]; ok && now.Before(st.nextAt) {
		return false
	}
	return true
}

func (s *ReaderServer) recordRetryFailure(id string, catalogueConflict bool) {
	s.retryMu.Lock()
	defer s.retryMu.Unlock()
	if s.retries == nil {
		s.retries = make(map[string]retryState)
	}
	st := s.retries[id]
	st.failures++
	var wait time.Duration
	if catalogueConflict {
		wait = 15 * time.Minute
	} else {
		switch st.failures {
		case 1:
			wait = 12 * time.Second
		case 2:
			wait = 30 * time.Second
		case 3:
			wait = 2 * time.Minute
		default:
			wait = 10 * time.Minute
		}
	}
	st.nextAt = time.Now().Add(wait)
	s.retries[id] = st
}

type progressView struct {
	browserProgress
	History  []Checkpoint `json:"history,omitempty"`
	Mismatch *Checkpoint  `json:"mismatch,omitempty"`
	Offline  bool         `json:"offline,omitempty"`
}

func (s *ReaderServer) readProgress(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()
	id := r.URL.Query().Get("url")
	book, err := s.db.book(ctx, id)
	if err != nil {
		respond(w, nil, err)
		return
	}
	toc, err := s.readTOC(ctx, book, false)
	if err != nil {
		respond(w, nil, err)
		return
	}
	local, err := s.db.localProgress(ctx, id)
	if err != nil {
		respond(w, nil, err)
		return
	}
	active := local
	deferred, err := deferredProgress(ctx, s.db, id)
	if err != nil {
		respond(w, nil, err)
		return
	}
	for _, checkpoint := range deferred {
		if !sameChapter(checkpoint.Progress, toc) {
			continue
		}
		if !sameChapter(local.Progress, toc) || checkpoint.Generation == local.Generation && checkpoint.Progress.compare(local.Progress) > 0 {
			local = browserProgress{Checkpoint: checkpoint.Checkpoint, Pending: true, CatalogueConflict: true}
		}
	}
	localMatches := sameChapter(local.Progress, toc)
	view := progressView{browserProgress: local}
	sendView := func() {
		if len(deferred) > 0 {
			view.Pending = true
			view.CatalogueConflict = true
		}
		respond(w, view, nil)
	}
	if !localMatches {
		view.Progress = Progress{Name: book.Name, Author: book.Author}
	}
	if s.progress == nil {
		sendView()
		return
	}
	doc, _, err := loadProgress(ctx, s.progress, book)
	if err != nil {
		view.Offline = true
		sendView()
		return
	}
	cloud := doc.Latest
	if cloud != nil {
		for _, checkpoint := range append([]Checkpoint{*cloud}, doc.Previous...) {
			if sameChapter(checkpoint.Progress, toc) {
				view.History = append(view.History, checkpoint)
			}
		}
		if !sameChapter(cloud.Progress, toc) {
			view.Mismatch = cloud
		} else if local.Pending && !localMatches {
			// Offer the compatible cloud position for reading, but keep the device's
			// incompatible checkpoint queued in SQLite.
			view.Checkpoint = *cloud
			view.CatalogueConflict = true
		} else if cloud.Generation != local.Generation || !localMatches ||
			cloud.Progress.compare(local.Progress) >= 0 {
			next := browserProgress{Checkpoint: *cloud}
			if local != active {
				// The retry worker acknowledges a deferred checkpoint against its own row.
				view.browserProgress = next
			} else if next != local {
				view.browserProgress, err = s.db.replaceProgress(ctx, id, local, next)
				if err != nil {
					respond(w, nil, err)
					return
				}
			}
		}
	}
	sendView()
}

func (s *ReaderServer) saveProgress(w http.ResponseWriter, r *http.Request) {
	var request struct {
		Progress
		ID         string `json:"url"`
		Generation string `json:"generation"`
		Force      bool   `json:"force"`
	}
	if parseBody(w, r, &request, 32<<10) != nil {
		respond(w, nil, errInvalid)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	book, err := s.db.book(ctx, request.ID)
	if err != nil {
		respond(w, nil, err)
		return
	}
	toc, err := s.readTOC(ctx, book, false)
	if err != nil {
		respond(w, nil, err)
		return
	}
	if !request.Progress.validFor(book) || !sameChapter(request.Progress, toc) || len(request.Generation) > 80 {
		respond(w, nil, errCatalogue)
		return
	}
	candidate := browserProgress{
		Checkpoint: Checkpoint{Progress: request.Progress, SyncedAt: time.Now().UnixMilli(), DeviceName: "Web",
			Generation: request.Generation},
		Pending: s.progress != nil,
	}
	var (
		local        browserProgress
		otherPending bool
	)
	if request.Force && s.progress == nil {
		local, err = s.db.updateProgress(ctx, request.ID, func(_ *sql.Tx, _ browserProgress) (browserProgress, error) {
			return candidate, nil
		})
	} else {
		local, otherPending, err = s.db.acceptProgress(ctx, request.ID, toc, candidate)
	}
	if err != nil {
		respond(w, nil, err)
		return
	}
	s.clearRetryBackoff(request.ID)
	if local.Pending && s.progress != nil && local.Generation == candidate.Generation && sameChapter(local.Progress, toc) {
		stored := s.flushPosition(ctx, book, local, toc)
		if sameChapter(stored.Progress, toc) {
			local = stored
		} else {
			// Another request parked this checkpoint while the upload was in flight.
			otherPending = true
		}
	}
	if otherPending {
		local.Pending = true
		local.CatalogueConflict = true
	}
	respond(w, local, nil)
}

func (s *ReaderServer) overwriteProgress(w http.ResponseWriter, r *http.Request) {
	var request struct {
		Progress
		ID string `json:"url"`
	}
	if parseBody(w, r, &request, 32<<10) != nil {
		respond(w, nil, errInvalid)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	book, err := s.db.book(ctx, request.ID)
	if err != nil {
		respond(w, nil, err)
		return
	}
	toc, err := s.readTOC(ctx, book, false)
	if err != nil {
		respond(w, nil, err)
		return
	}
	if !request.Progress.validFor(book) || !sameChapter(request.Progress, toc) {
		respond(w, nil, errCatalogue)
		return
	}
	checkpoint := Checkpoint{
		Progress:   request.Progress,
		SyncedAt:   time.Now().UnixMilli(),
		DeviceName: "Web",
		Generation: uuid.NewString(),
	}
	if s.progress != nil {
		head, err := commitProgressOverwrite(ctx, s.progress, book, checkpoint, toc)
		if err != nil {
			respond(w, nil, err)
			return
		}
		if head != nil {
			checkpoint = *head
		}
	}
	stored, err := s.db.updateProgress(ctx, request.ID, func(tx *sql.Tx, _ browserProgress) (browserProgress, error) {
		if _, err := tx.ExecContext(ctx, "DELETE FROM deferred_progress WHERE id=?", request.ID); err != nil {
			return browserProgress{}, err
		}
		return browserProgress{Checkpoint: checkpoint}, nil
	})
	if err != nil {
		respond(w, nil, err)
		return
	}
	s.clearRetryBackoff(request.ID)
	respond(w, stored, nil)
}

func (s *ReaderServer) clearCloudHistory(w http.ResponseWriter, r *http.Request) {
	var request struct {
		ID string `json:"url"`
	}
	if parseBody(w, r, &request, 16<<10) != nil || request.ID == "" {
		respond(w, nil, errInvalid)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	book, err := s.db.book(ctx, request.ID)
	if err != nil {
		respond(w, nil, err)
		return
	}
	if s.progress != nil {
		if _, err := clearProgressHistory(ctx, s.progress, book); err != nil {
			respond(w, nil, err)
			return
		}
	}
	respond(w, true, nil)
}

func (s *ReaderServer) flushPosition(ctx context.Context, book Book, local browserProgress, toc []Chapter) browserProgress {
	head, err := commitProgress(ctx, s.progress, book, local.Checkpoint, toc)
	next := local
	switch {
	case errors.Is(err, errCatalogue):
		s.recordRetryFailure(book.id(), true)
		next.CatalogueConflict = true
	case err != nil || head == nil:
		if err != nil {
			log.Printf("web-reader progress sync failed for %s: %v", book.id()[:12], err)
			s.recordRetryFailure(book.id(), false)
		}
		return local
	default:
		s.clearRetryBackoff(book.id())
		next = browserProgress{Checkpoint: *head}
	}
	if next == local {
		return local
	}
	stored, err := s.db.replaceProgress(ctx, book.id(), local, next)
	if err != nil {
		// The pending checkpoint was persisted before the upload and can be retried.
		return local
	}
	return stored
}

func (s *ReaderServer) retryProgress(ctx context.Context) {
	ticker := time.NewTicker(12 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			s.flushPendingProgressWithBackoff(ctx, true)
		}
	}
}

func (s *ReaderServer) flushPendingProgress(ctx context.Context) {
	s.flushPendingProgressWithBackoff(ctx, false)
}

func (s *ReaderServer) flushPendingProgressWithBackoff(ctx context.Context, respectBackoff bool) {
	// Conflicts can stay queued across many passes. Visit every pending book in key
	// order so a permanently incompatible catalogue cannot starve later books.
	var after string
	const batchSize = 100
	for ctx.Err() == nil {
		rows, err := s.db.QueryContext(ctx, `SELECT id FROM progress
			WHERE id > ? AND json_extract(checkpoint,'$.pending')=1
			UNION SELECT id FROM deferred_progress WHERE id > ? ORDER BY id LIMIT ?`, after, after, batchSize)
		if err != nil {
			return
		}
		var ids []string
		for rows.Next() {
			var id string
			if err := rows.Scan(&id); err != nil {
				rows.Close()
				return
			}
			ids = append(ids, id)
		}
		rows.Close()
		if rows.Err() != nil {
			return
		}

		var workers sync.WaitGroup
		slots := make(chan struct{}, 4)
		now := time.Now()
		for _, id := range ids {
			if ctx.Err() != nil {
				break
			}
			if respectBackoff && !s.shouldRetryBook(id, now) {
				continue
			}
			slots <- struct{}{}
			workers.Go(func() {
				defer func() { <-slots }()
				s.retryBookProgress(ctx, id)
			})
		}
		workers.Wait()
		if len(ids) < batchSize {
			return
		}
		after = ids[len(ids)-1]
	}
}

func (s *ReaderServer) retryBookProgress(parent context.Context, id string) {
	ctx, cancel := context.WithTimeout(parent, 20*time.Second)
	defer cancel()
	local, err := s.db.localProgress(ctx, id)
	if err != nil {
		return
	}
	book, err := s.db.book(ctx, id)
	if err != nil {
		return
	}
	toc, err := s.readTOC(ctx, book, false)
	if err != nil {
		log.Printf("web-reader retry TOC failed for %s: %v", id[:12], err)
		s.recordRetryFailure(id, false)
		return
	}
	if local.Pending {
		local = s.flushPosition(ctx, book, local, toc)
	}
	deferred, err := deferredProgress(ctx, s.db, id)
	if err != nil {
		return
	}
	for _, saved := range deferred {
		if !sameChapter(saved.Progress, toc) {
			continue
		}
		head, err := commitProgress(ctx, s.progress, book, saved.Checkpoint, toc)
		if err != nil || head == nil || head.Generation != saved.Generation {
			continue
		}
		// An ack removes only this precise checkpoint. A simultaneous new device
		// position keeps ownership of the active row via the same comparison as GET.
		updated, err := s.db.updateProgress(ctx, id, func(tx *sql.Tx, current browserProgress) (browserProgress, error) {
			if _, err := tx.ExecContext(ctx, deleteDeferred, id, saved.raw); err != nil {
				return current, err
			}
			if current == local && !current.Pending && (!sameChapter(current.Progress, toc) ||
				current.Generation == head.Generation && head.Progress.compare(current.Progress) >= 0) {
				return browserProgress{Checkpoint: *head}, nil
			}
			return current, nil
		})
		if err != nil {
			return
		}
		local = updated
	}
}
