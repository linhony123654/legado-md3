package main

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"slices"
	"strconv"
	"strings"

	"github.com/google/uuid"
)

type Progress struct {
	Name   string `json:"name"`
	Author string `json:"author"`
	Index  int    `json:"durChapterIndex"`
	Offset int    `json:"durChapterPos"`
	Time   int64  `json:"durChapterTime"`
	Title  string `json:"durChapterTitle"`
}

type Checkpoint struct {
	Progress   Progress `json:"progress"`
	SyncedAt   int64    `json:"syncedAt"`
	DeviceName string   `json:"deviceName,omitempty"`
	Generation string   `json:"generation,omitempty"`
}

type progressDocument struct {
	Version  int          `json:"version,omitempty"`
	Latest   *Checkpoint  `json:"latest,omitempty"`
	Previous []Checkpoint `json:"previous,omitempty"`
}

type browserProgress struct {
	Checkpoint
	Pending           bool `json:"pending,omitempty"`
	CatalogueConflict bool `json:"catalogueConflict,omitempty"`
}

var errCatalogue = errors.New("reading progress belongs to a different chapter list")

func progressKey(book Book) string {
	sum := sha256.Sum256([]byte(strconv.Itoa(utf16Length(book.Name)) + ":" + book.Name + book.Author))
	return "bookProgressHistory/" + hex.EncodeToString(sum[:]) + ".json"
}

func (p Progress) compare(other Progress) int {
	if p.Index != other.Index {
		return p.Index - other.Index
	}
	return p.Offset - other.Offset
}

func (p Progress) validFor(book Book) bool {
	return p.Name == book.Name && p.Author == book.Author && p.Index >= 0 && p.Index < 100000 &&
		p.Offset >= 0 && p.Offset < 2147483647
}

func sameChapter(position Progress, chapters []Chapter) bool {
	if position.Index < 0 || position.Index >= len(chapters) {
		return false
	}
	title := strings.TrimSpace(position.Title)
	return title != "" && chapters[position.Index].Index == position.Index &&
		strings.TrimSpace(chapters[position.Index].Title) == title
}

func loadProgress(ctx context.Context, objects objectStore, book Book) (progressDocument, string, error) {
	doc := progressDocument{Version: 1}
	data, tag, err := readObject(ctx, objects, progressKey(book), 256<<10)
	if errors.Is(err, errMissing) {
		return doc, "", nil
	}
	if err != nil {
		return doc, "", err
	}
	if err = json.Unmarshal(data, &doc); err != nil {
		return doc, "", err
	}
	if doc.Version != 1 || len(doc.Previous) > 29 || doc.Latest != nil && !doc.Latest.Progress.validFor(book) {
		return doc, "", errors.New("invalid cloud reading progress")
	}
	for _, record := range doc.Previous {
		if !record.Progress.validFor(book) {
			return doc, "", errors.New("invalid cloud reading history")
		}
	}
	return doc, tag, nil
}

const historyJumpChapterThreshold = 5

func shouldRetainPreviousCheckpoint(previous, candidate Checkpoint, overwrite bool) bool {
	if overwrite {
		return true
	}
	if previous.Generation != candidate.Generation {
		return true
	}
	if strings.TrimSpace(previous.DeviceName) != strings.TrimSpace(candidate.DeviceName) {
		return true
	}
	chapterDelta := candidate.Progress.Index - previous.Progress.Index
	return chapterDelta < 0 || chapterDelta >= historyJumpChapterThreshold
}

func appendCheckpointHistory(previous []Checkpoint, current *Checkpoint, candidate Checkpoint, retainPrevious bool) []Checkpoint {
	if retainPrevious && current != nil {
		previous = append([]Checkpoint{*current}, previous...)
	}
	previous = slices.DeleteFunc(previous, func(item Checkpoint) bool {
		return item.Progress.compare(candidate.Progress) == 0
	})
	slices.SortStableFunc(previous, func(a, b Checkpoint) int {
		if a.SyncedAt == b.SyncedAt {
			return 0
		}
		if a.SyncedAt > b.SyncedAt {
			return -1
		}
		return 1
	})
	previous = slices.CompactFunc(previous, func(a, b Checkpoint) bool {
		return a.Progress.compare(b.Progress) == 0 && a.Progress.Time == b.Progress.Time
	})
	if len(previous) > 29 {
		previous = previous[:29]
	}
	return previous
}

func commitProgress(ctx context.Context, objects objectStore, book Book, candidate Checkpoint, chapters []Chapter) (*Checkpoint, error) {
	if !candidate.Progress.validFor(book) || !sameChapter(candidate.Progress, chapters) {
		return nil, errCatalogue
	}
	for range 5 {
		doc, tag, err := loadProgress(ctx, objects, book)
		if err != nil {
			return nil, err
		}
		current := doc.Latest
		generation := ""
		if current != nil {
			generation = current.Generation
			if !sameChapter(current.Progress, chapters) {
				return current, errCatalogue
			}
			if candidate.Progress.compare(current.Progress) <= 0 {
				return current, nil
			}
		}
		if generation != candidate.Generation {
			return current, nil
		}

		retain := current != nil && shouldRetainPreviousCheckpoint(*current, candidate, false)
		doc.Previous = appendCheckpointHistory(doc.Previous, current, candidate, retain)
		doc.Latest = &candidate
		if current != nil && (len(tag) < 3 || !strings.HasPrefix(tag, "\"") || !strings.HasSuffix(tag, "\"")) {
			return current, errors.New("S3 did not return a strong revision")
		}
		body, err := json.Marshal(doc)
		if err != nil {
			return nil, err
		}
		if len(body) > 256<<10 {
			return nil, errors.New("cloud reading history exceeds size limit")
		}
		err = objects.put(ctx, progressKey(book), body, tag)
		if errors.Is(err, errPrecondition) {
			continue
		}
		if err != nil {
			return nil, err
		}
		return doc.Latest, nil
	}
	return nil, errPrecondition
}

// commitProgressOverwrite intentionally starts a new generation UUID so explicit backward jumps
// or manual resume-point overwrites take precedence across Android and Web devices.
func commitProgressOverwrite(ctx context.Context, objects objectStore, book Book, candidate Checkpoint, chapters []Chapter) (*Checkpoint, error) {
	if !candidate.Progress.validFor(book) || !sameChapter(candidate.Progress, chapters) {
		return nil, errCatalogue
	}
	if candidate.Generation == "" {
		candidate.Generation = uuid.NewString()
	}
	for range 5 {
		doc, tag, err := loadProgress(ctx, objects, book)
		if err != nil {
			return nil, err
		}
		current := doc.Latest
		doc.Previous = appendCheckpointHistory(doc.Previous, current, candidate, current != nil)
		doc.Latest = &candidate
		if current != nil && (len(tag) < 3 || !strings.HasPrefix(tag, "\"") || !strings.HasSuffix(tag, "\"")) {
			return current, errors.New("storage did not return a strong revision")
		}
		body, err := json.Marshal(doc)
		if err != nil {
			return nil, err
		}
		if len(body) > 256<<10 {
			return nil, errors.New("cloud reading history exceeds size limit")
		}
		err = objects.put(ctx, progressKey(book), body, tag)
		if errors.Is(err, errPrecondition) {
			continue
		}
		if err != nil {
			return nil, err
		}
		return doc.Latest, nil
	}
	return nil, errPrecondition
}

func clearProgressHistory(ctx context.Context, objects objectStore, book Book) (*Checkpoint, error) {
	for range 5 {
		doc, tag, err := loadProgress(ctx, objects, book)
		if err != nil {
			return nil, err
		}
		if doc.Latest == nil && len(doc.Previous) == 0 {
			return nil, nil
		}
		if len(doc.Previous) == 0 {
			return doc.Latest, nil
		}
		if len(tag) < 3 || !strings.HasPrefix(tag, "\"") || !strings.HasSuffix(tag, "\"") {
			return doc.Latest, errors.New("storage did not return a strong revision")
		}
		doc.Previous = nil
		body, err := json.Marshal(doc)
		if err != nil {
			return nil, err
		}
		err = objects.put(ctx, progressKey(book), body, tag)
		if errors.Is(err, errPrecondition) {
			continue
		}
		if err != nil {
			return nil, err
		}
		return doc.Latest, nil
	}
	return nil, errPrecondition
}

const selectProgress = "SELECT checkpoint FROM progress WHERE id=?"

func decodeProgress(row *sql.Row) (browserProgress, error) {
	var raw []byte
	err := row.Scan(&raw)
	var progress browserProgress
	if errors.Is(err, sql.ErrNoRows) {
		return progress, nil
	}
	if err == nil {
		err = json.Unmarshal(raw, &progress)
	}
	return progress, err
}

func (db *Store) localProgress(ctx context.Context, id string) (browserProgress, error) {
	return decodeProgress(db.QueryRowContext(ctx, selectProgress, id))
}

// Keep the read/compare/write atomic without holding SQLite open during a cloud request.
func (db *Store) updateProgress(ctx context.Context, id string, update func(*sql.Tx, browserProgress) (browserProgress, error)) (browserProgress, error) {
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return browserProgress{}, err
	}
	defer tx.Rollback()
	current, err := decodeProgress(tx.QueryRowContext(ctx, selectProgress, id))
	if err != nil {
		return current, err
	}
	next, err := update(tx, current)
	if err != nil {
		return current, err
	}
	if next == current {
		return current, tx.Commit()
	}
	data, err := json.Marshal(next)
	if err != nil {
		return current, err
	}
	_, err = tx.ExecContext(ctx, `INSERT INTO progress(id,checkpoint) VALUES(?,?)
		ON CONFLICT(id) DO UPDATE SET checkpoint=excluded.checkpoint`, id, data)
	if err != nil {
		return current, err
	}
	return next, tx.Commit()
}

// A cloud response may only acknowledge the checkpoint that triggered the request.
func (db *Store) replaceProgress(ctx context.Context, id string, before, after browserProgress) (browserProgress, error) {
	return db.updateProgress(ctx, id, func(_ *sql.Tx, current browserProgress) (browserProgress, error) {
		if current == before {
			return after, nil
		}
		return current, nil
	})
}

// A book can acquire a different catalogue while its previous checkpoint is still
// pending. Keep that checkpoint in the same transaction as the newly accepted one.
func (db *Store) acceptProgress(ctx context.Context, id string, toc []Chapter, candidate browserProgress) (browserProgress, bool, error) {
	var otherPending bool
	position, err := db.updateProgress(ctx, id, func(tx *sql.Tx, current browserProgress) (browserProgress, error) {
		held, err := deferredProgress(ctx, tx, id)
		if err != nil {
			return current, err
		}
		remaining := len(held)
		otherPending = remaining > 0
		next := candidate
		currentMatches := sameChapter(current.Progress, toc)
		if currentMatches {
			if current.Generation != candidate.Generation {
				return current, nil
			}
			if current.Progress.compare(candidate.Progress) >= 0 {
				next = current
			}
		}
		// Coalesce older positions from this same catalogue and generation before
		// parking the edition we are leaving. Alternating editions costs one row.
		for _, saved := range held {
			if saved.Generation != next.Generation || !sameChapter(saved.Progress, toc) {
				continue
			}
			if saved.Progress.compare(next.Progress) > 0 {
				next = browserProgress{Checkpoint: saved.Checkpoint, Pending: true}
			}
			if _, err := tx.ExecContext(ctx, deleteDeferred, id, saved.raw); err != nil {
				return current, err
			}
			remaining--
		}
		if current.Pending && !currentMatches {
			const maxDeferredCatalogues = 32
			if remaining >= maxDeferredCatalogues {
				return current, errDeferredLimit
			}
			raw, err := json.Marshal(current.Checkpoint)
			if err != nil {
				return current, err
			}
			if _, err := tx.ExecContext(ctx, "INSERT OR IGNORE INTO deferred_progress(id,checkpoint) VALUES(?,?)", id, string(raw)); err != nil {
				return current, err
			}
			remaining++
		}
		otherPending = remaining > 0
		return next, nil
	})
	return position, otherPending, err
}

var errDeferredLimit = errors.New("too many unresolved catalogues for one book")

const deleteDeferred = "DELETE FROM deferred_progress WHERE id=? AND checkpoint=?"

type deferredCheckpoint struct {
	Checkpoint
	raw string
}

func deferredProgress(ctx context.Context, db interface {
	QueryContext(context.Context, string, ...any) (*sql.Rows, error)
}, id string) ([]deferredCheckpoint, error) {
	rows, err := db.QueryContext(ctx, "SELECT checkpoint FROM deferred_progress WHERE id=? ORDER BY rowid DESC", id)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var deferred []deferredCheckpoint
	for rows.Next() {
		var checkpoint deferredCheckpoint
		if err := rows.Scan(&checkpoint.raw); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(checkpoint.raw), &checkpoint.Checkpoint); err != nil {
			return nil, err
		}
		deferred = append(deferred, checkpoint)
	}
	return deferred, rows.Err()
}
