package main

import (
	"bytes"
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http/httptest"
	"path/filepath"
	"sync"
	"testing"
	"time"
)

// pauseFirstRead leaves other S3 requests free to complete while one download is slow.
type pauseFirstRead struct {
	objects          *fakeObjects
	key              string
	entered, release chan struct{}
	mu               sync.Mutex
	started          bool
}

func (p *pauseFirstRead) open(ctx context.Context, key string) (io.ReadCloser, string, error) {
	p.mu.Lock()
	body, tag, err := p.objects.open(ctx, key)
	if key == p.key && !p.started {
		p.started = true
		close(p.entered)
		p.mu.Unlock()
		select {
		case <-ctx.Done():
			if body != nil {
				body.Close()
			}
			return nil, "", ctx.Err()
		case <-p.release:
		}
	} else {
		p.mu.Unlock()
	}
	return body, tag, err
}

func (p *pauseFirstRead) put(ctx context.Context, key string, body []byte, tag string) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.objects.put(ctx, key, body, tag)
}

func progressFixture(t *testing.T, objects objectStore, books ...Book) *ReaderServer {
	t.Helper()
	db, err := openStore(filepath.Join(t.TempDir(), "reader.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	s := newReaderServer(db, nil, "fixture")
	s.progress = objects
	for _, book := range books {
		if err := db.rememberBook(t.Context(), book); err != nil {
			t.Fatal(err)
		}
		s.toc.store(book.id(), recentTOC{[]Chapter{{Index: 0, Title: "Chapter"}}, time.Now()}, time.Now())
	}
	return s
}

func saveTestPosition(ctx context.Context, s *ReaderServer, book Book, offset int) *httptest.ResponseRecorder {
	payload, _ := json.Marshal(map[string]any{"url": book.id(), "name": book.Name, "author": book.Author,
		"durChapterIndex": 0, "durChapterPos": offset, "durChapterTime": 1, "durChapterTitle": "Chapter"})
	req := httptest.NewRequestWithContext(ctx, "POST", "/api/v1/saveBookProgress", bytes.NewReader(payload))
	w := httptest.NewRecorder()
	s.saveProgress(w, req)
	return w
}

func TestSlowCloudReadDoesNotBlockAnotherBook(t *testing.T) {
	slow := Book{Name: "Slow", BookURL: "https://example.org/slow", Origin: "fixture"}
	fast := Book{Name: "Fast", BookURL: "https://example.org/fast", Origin: "fixture"}
	objects := &pauseFirstRead{objects: &fakeObjects{items: map[string][]byte{}}, key: progressKey(slow),
		entered: make(chan struct{}), release: make(chan struct{})}
	s := progressFixture(t, objects, slow, fast)
	var workers sync.WaitGroup
	defer workers.Wait()
	defer close(objects.release)
	workers.Go(func() {
		s.readProgress(httptest.NewRecorder(),
			httptest.NewRequestWithContext(t.Context(), "GET", "/api/v1/progress?url="+slow.id(), nil))
	})
	select {
	case <-objects.entered:
	case <-time.After(3 * time.Second):
		t.Fatal("first read did not reach S3")
	}
	done := make(chan struct{})
	workers.Go(func() { saveTestPosition(t.Context(), s, fast, 5); close(done) })
	select {
	case <-done:
	case <-time.After(time.Second):
		t.Fatal("an unrelated cloud read blocked saving the second book")
	}
	stored, err := s.db.localProgress(t.Context(), fast.id())
	if err != nil || stored.Progress.Offset != 5 || stored.Pending {
		t.Fatalf("fast book did not sync: %+v, %v", stored, err)
	}
}

func TestCatalogueConflictRemainsPendingUntilRetry(t *testing.T) {
	book := Book{Name: "Conflict", BookURL: "https://example.org/conflict", Origin: "fixture"}
	cloud := Checkpoint{Progress: Progress{Name: book.Name, Title: "Old chapter", Offset: 1, Time: 1}}
	key := progressKey(book)
	doc := progressDocument{Version: 1, Latest: &cloud}
	remote, _ := json.Marshal(doc)
	objects := &fakeObjects{items: map[string][]byte{key: remote}, tag: `"old"`}
	s := progressFixture(t, objects, book)
	response := saveTestPosition(t.Context(), s, book, 5)
	var saved struct {
		IsSuccess bool
		Data      browserProgress
	}
	if err := json.Unmarshal(response.Body.Bytes(), &saved); err != nil || !saved.IsSuccess || !saved.Data.Pending || !saved.Data.CatalogueConflict {
		t.Fatalf("conflict must be acknowledged as local, pending progress: %s", response.Body.String())
	}
	if !bytes.Equal(remote, objects.items[key]) {
		t.Fatal("conflict overwrote remote position")
	}
	stored, err := s.db.localProgress(t.Context(), book.id())
	if err != nil || !stored.Pending || stored.Progress.Offset != 5 {
		t.Fatalf("missing pending checkpoint: %+v, %v", stored, err)
	}
	// The cloud chapter may temporarily become readable when the local TOC changes.
	// Reading it must not discard the pending checkpoint from the original TOC.
	originalTOC, _ := s.toc.load(book.id(), time.Now())
	s.toc.store(book.id(), recentTOC{[]Chapter{{Index: 0, Title: "Old chapter"}}, time.Now()}, time.Now())
	view := httptest.NewRecorder()
	s.readProgress(view, httptest.NewRequestWithContext(t.Context(), "GET", "/api/v1/progress?url="+book.id(), nil))
	var read struct{ Data progressView }
	if err := json.Unmarshal(view.Body.Bytes(), &read); err != nil || read.Data.Progress.Title != "Old chapter" || !read.Data.CatalogueConflict {
		t.Fatalf("missing readable cloud position or local conflict: %s", view.Body.String())
	}
	stored, err = s.db.localProgress(t.Context(), book.id())
	if err != nil || !stored.CatalogueConflict || !stored.Pending || stored.Progress.Title != "Chapter" {
		t.Fatalf("reading the cloud discarded pending progress: %+v, %v", stored, err)
	}
	s.toc.store(book.id(), recentTOC{originalTOC.chapters, time.Now()}, time.Now())
	cloud.Progress.Title = "Chapter"
	objects.items[key], _ = json.Marshal(doc)
	s.flushPendingProgress(t.Context())
	stored, err = s.db.localProgress(t.Context(), book.id())
	head, _, loadErr := loadProgress(t.Context(), objects, book)
	if err != nil || loadErr != nil || stored.Pending || stored.CatalogueConflict || stored.Progress.Offset != 5 || head.Latest == nil || head.Latest.Progress.Offset != 5 {
		t.Fatalf("compatible retry did not finish: %+v %+v %v %v", stored, head, err, loadErr)
	}
}

func TestLateCloudAcknowledgementCannotReplaceNewerDevicePosition(t *testing.T) {
	book := Book{Name: "Concurrent", BookURL: "https://example.org/concurrent", Origin: "fixture"}
	head := Checkpoint{Progress: Progress{Name: book.Name, Title: "Chapter", Offset: 2, Time: 1}}
	body, _ := json.Marshal(progressDocument{Version: 1, Latest: &head})
	key := progressKey(book)
	objects := &pauseFirstRead{objects: &fakeObjects{items: map[string][]byte{key: body}, tag: `"old"`},
		key: key, entered: make(chan struct{}), release: make(chan struct{})}
	server := progressFixture(t, objects, book)
	var release sync.Once
	unblock := func() { release.Do(func() { close(objects.release) }) }
	var workers sync.WaitGroup
	defer workers.Wait()
	defer unblock()
	done := make(chan *httptest.ResponseRecorder, 1)
	workers.Go(func() { done <- saveTestPosition(t.Context(), server, book, 1) })
	select {
	case <-objects.entered:
	case <-time.After(3 * time.Second):
		t.Fatal("first save did not reach S3")
	}
	ctx, cancel := context.WithTimeout(t.Context(), time.Second)
	defer cancel()
	response := saveTestPosition(ctx, server, book, 5)
	if ctx.Err() != nil {
		t.Fatalf("first save blocked the subsequent one: %s", response.Body.String())
	}
	unblock()
	late := <-done
	var saved struct{ Data browserProgress }
	if err := json.Unmarshal(late.Body.Bytes(), &saved); err != nil || saved.Data.Progress.Offset != 5 {
		t.Fatalf("late cloud acknowledgement reverted the response: %s", late.Body.String())
	}
	local, err := server.db.localProgress(t.Context(), book.id())
	if err != nil || local.Progress.Offset != 5 || local.Pending {
		t.Fatalf("late cloud acknowledgement reverted durable progress: %+v, %v", local, err)
	}
}

func TestRetryVisitsPendingBooksBeyondFirstPage(t *testing.T) {
	book := Book{Name: "Queued", BookURL: "https://example.org/queued", Origin: "fixture"}
	objects := &fakeObjects{items: map[string][]byte{}}
	server := progressFixture(t, objects, book)
	queued := browserProgress{
		Checkpoint: Checkpoint{Progress: Progress{Name: book.Name, Title: "Chapter", Offset: 8, Time: 1}},
		Pending:    true,
	}
	_, _, err := server.db.acceptProgress(t.Context(), book.id(), []Chapter{{Title: "Chapter"}}, queued)
	if err != nil {
		t.Fatal(err)
	}
	// Previously removed books remain unavailable on every retry. They sort before
	// the readable book and fill the first page of 100 work items.
	_, err = server.db.Exec(`WITH RECURSIVE removed(n) AS
		(VALUES(1) UNION ALL SELECT n+1 FROM removed WHERE n<100)
		INSERT INTO progress(id,checkpoint)
		SELECT printf('%064x',n), '{"pending":true}' FROM removed`)
	if err != nil {
		t.Fatal(err)
	}
	server.flushPendingProgress(t.Context())
	position, err := server.db.localProgress(t.Context(), book.id())
	if err != nil || position.Pending || position.Progress.Offset != 8 || len(objects.items) != 1 {
		t.Fatalf("later book was starved: %+v, %v", position, err)
	}
}

func TestLeavingOtherCatalogueKeepsBothPositionsAcrossRestart(t *testing.T) {
	for name, generationB := range map[string]string{"same_generation": "", "different_generation": "remote-reset"} {
		for offsetCase, advance := range map[string]int{"leave_unchanged": 0, "advance_then_leave": 2} {
			t.Run(name+"/"+offsetCase, func(t *testing.T) {
				book := Book{Name: "Two editions", Origin: "fixture", BookURL: "https://example.org/editions"}
				objects := &fakeObjects{items: map[string][]byte{}, tag: `"remote"`}
				filename := filepath.Join(t.TempDir(), "existing.db")
				open := func() *ReaderServer {
					db, err := openStore(filename)
					if err != nil {
						t.Fatal(err)
					}
					t.Cleanup(func() { db.Close() })
					server := newReaderServer(db, nil, "fixture")
					server.progress = objects
					return server
				}
				s := open()
				if err := s.db.rememberBook(t.Context(), book); err != nil {
					t.Fatal(err)
				}
				setTOC := func(title string) {
					s.toc.store(book.id(), recentTOC{[]Chapter{{Title: title}}, time.Now()}, time.Now())
				}
				setHead := func(title, generation string) {
					head := Checkpoint{Progress: Progress{Name: book.Name, Title: title, Offset: 1, Time: 1}, Generation: generation}
					objects.items[progressKey(book)], _ = json.Marshal(progressDocument{Version: 1, Latest: &head})
				}
				request := func(method, path string, body []byte) progressView {
					t.Helper()
					req := httptest.NewRequestWithContext(t.Context(), method, "/api/v1/"+path, bytes.NewReader(body))
					req.Header.Set("Authorization", "Bearer fixture")
					res := httptest.NewRecorder()
					s.handler(nil).ServeHTTP(res, req)
					var env struct {
						IsSuccess bool
						Data      progressView
					}
					if err := json.Unmarshal(res.Body.Bytes(), &env); err != nil || !env.IsSuccess || res.Code != 200 {
						t.Fatalf("bad response: %s", res.Body.String())
					}
					return env.Data
				}
				save := func(p Progress, generation string) progressView {
					body, _ := json.Marshal(struct {
						Progress
						ID         string `json:"url"`
						Generation string `json:"generation"`
					}{p, book.id(), generation})
					return request("POST", "saveBookProgress", body)
				}
				read := func() progressView { return request("GET", "progress?url="+book.id(), nil) }
				setTOC("Original")
				setHead("Alternate", generationB)
				first := save(Progress{Name: book.Name, Title: "Original", Offset: 7, Time: 1}, "")
				if !first.Pending || !first.CatalogueConflict {
					t.Fatalf("original not pending: %+v", first)
				}
				setTOC("Alternate")
				visible := read()
				if visible.Progress.Title != "Alternate" || visible.Generation != generationB {
					t.Fatalf("wrong GET: %+v", visible)
				}
				visible.Progress.Offset += advance
				second := save(visible.Progress, visible.Generation)
				if second.Progress != visible.Progress || second.Generation != generationB || !second.Pending || !second.CatalogueConflict {
					t.Fatalf("auto-save acknowledged unrelated progress: %+v", second)
				}
				if shown := read(); shown.Progress != visible.Progress || !shown.Pending || !shown.CatalogueConflict {
					t.Fatalf("GET did not report outstanding catalogue conflict: %+v", shown)
				}
				other, _, err := loadProgress(t.Context(), objects, book)
				if err != nil || other.Latest == nil || other.Latest.Progress != visible.Progress {
					t.Fatalf("alternate progress was lost: %+v, %v", other, err)
				}
				if err := s.db.Close(); err != nil {
					t.Fatal(err)
				}
				s = open()
				setTOC("Original")
				if held := read(); held.Progress != first.Progress || !held.Pending {
					t.Fatalf("original pending reading position not recovered after restart: %+v", held)
				}
				setHead("Original", "")
				s.flushPendingProgress(t.Context())
				restored, _, err := loadProgress(t.Context(), objects, book)
				if err != nil || restored.Latest == nil || restored.Latest.Progress != first.Progress {
					t.Fatalf("original position not replayed: %+v, %v", restored, err)
				}
				if result := read(); result.Pending || result.CatalogueConflict || result.Progress != first.Progress {
					t.Fatalf("queue not acknowledged: %+v", result)
				}
			})
		}
	}
}

func TestAlternatingCataloguesCoalesceAndLimitKeepsLastAcceptedPosition(t *testing.T) {
	server := progressFixture(t, nil)
	const id = "catalogue-switches"
	save := func(title string, offset int) error {
		_, _, err := server.db.acceptProgress(t.Context(), id, []Chapter{{Title: title}}, browserProgress{
			Checkpoint: Checkpoint{Progress: Progress{Name: "book", Title: title, Offset: offset, Time: 1}}, Pending: true})
		return err
	}
	for i := range 80 {
		if err := save(fmt.Sprintf("catalogue-%d", i%2), i); err != nil {
			t.Fatal(err)
		}
	}
	held, err := deferredProgress(t.Context(), server.db, id)
	if err != nil || len(held) != 1 || held[0].Progress.Offset != 78 {
		t.Fatalf("repeated switches accumulated obsolete records: %+v %v", held, err)
	}
	for i := 2; i <= 32; i++ {
		if err := save(fmt.Sprintf("catalogue-%d", i), i); err != nil {
			t.Fatal(err)
		}
	}
	if err := save("overflow", 99); !errors.Is(err, errDeferredLimit) {
		t.Fatalf("unresolved catalogue limit not reported: %v", err)
	}
	active, err := server.db.localProgress(t.Context(), id)
	if err != nil || active.Progress.Title != "catalogue-32" {
		t.Fatalf("rejected save replaced accepted position: %+v %v", active, err)
	}
	if err := save("catalogue-0", 1); err != nil {
		t.Fatal(err)
	}
	active, err = server.db.localProgress(t.Context(), id)
	if err != nil || active.Progress.Offset != 78 || !active.Pending {
		t.Fatalf("returning to previous catalogue lost the further position: %+v %v", active, err)
	}
}

func TestLegacySQLitePendingCheckpointSurvivesUpgrade(t *testing.T) {
	filename := filepath.Join(t.TempDir(), "legacy.db")
	legacy, err := sql.Open("sqlite", filename)
	if err != nil {
		t.Fatal(err)
	}
	_, err = legacy.Exec(`CREATE TABLE progress (id TEXT PRIMARY KEY, checkpoint TEXT NOT NULL);
	INSERT INTO progress VALUES('legacy', '{"progress":{"name":"Book","durChapterTitle":"A","durChapterPos":7},"pending":true}')`)
	legacy.Close()
	if err != nil {
		t.Fatal(err)
	}
	db, err := openStore(filename)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	_, other, err := db.acceptProgress(t.Context(), "legacy", []Chapter{{Title: "B"}}, browserProgress{
		Checkpoint: Checkpoint{Progress: Progress{Name: "Book", Title: "B", Offset: 3}}, Pending: true})
	held, readErr := deferredProgress(t.Context(), db, "legacy")
	if err != nil || readErr != nil || !other || len(held) != 1 || held[0].Progress.Offset != 7 {
		t.Fatalf("upgrade lost legacy pending checkpoint: %+v %v %v", held, err, readErr)
	}
}
