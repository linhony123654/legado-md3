package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestReadingMarksSyncLifecycleConflictAndETag(t *testing.T) {
	_, handler, token := newTestSyncServer(t)
	book := Book{Origin: "https://src.test", BookURL: "https://src.test/novel", Name: "Novel", Author: "Author"}
	bookID := book.id()
	chIdx := 3
	mark := ReadingMark{
		Time:         1752105600000,
		BookName:     book.Name,
		BookAuthor:   book.Author,
		BookURL:      book.BookURL,
		ChapterIndex: &chIdx,
		ChapterName:  "第三章",
		ChapterPos:   42,
		BookText:     "风雨欲来",
		Content:      "伏笔",
	}

	postChanges := func(changes []ReadingMarkChange) (int, ReadingMarksReply) {
		body, _ := json.Marshal(map[string]any{"changes": changes})
		req := httptest.NewRequest(http.MethodPost, "/api/v1/reading-marks/android/sync", bytes.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+token)
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, req)
		var reply ReadingMarksReply
		_ = json.Unmarshal(rec.Body.Bytes(), &reply)
		return rec.Code, reply
	}

	// Create bookmark.
	code, created := postChanges([]ReadingMarkChange{
		{Key: mark.key(), BookID: bookID, Revision: "", Mark: &mark},
	})
	if code != http.StatusOK || len(created.Records) != 1 || len(created.Conflicts) != 0 {
		t.Fatalf("create mark: %d %+v", code, created)
	}
	rec1 := created.Records[0]
	if !hex64Pattern.MatchString(rec1.Revision) || rec1.Version != 1 || rec1.Mark == nil {
		t.Fatalf("invalid created record: %+v", rec1)
	}

	// Update note with valid revision.
	mark.Content = "确认伏笔"
	code, updated := postChanges([]ReadingMarkChange{
		{Key: mark.key(), BookID: bookID, Revision: rec1.Revision, Mark: &mark},
	})
	if code != http.StatusOK || len(updated.Conflicts) != 0 || updated.Records[0].Version != 2 {
		t.Fatalf("update mark: %d %+v", code, updated)
	}
	rec2 := updated.Records[0]

	// Stale revision produces conflict and returns latest server record.
	mark.Content = "冲突草稿"
	code, conflicted := postChanges([]ReadingMarkChange{
		{Key: mark.key(), BookID: bookID, Revision: rec1.Revision, Mark: &mark},
	})
	if code != http.StatusOK || len(conflicted.Conflicts) != 1 || conflicted.Conflicts[0] != mark.key() ||
		len(conflicted.Records) != 1 || conflicted.Records[0].Revision != rec2.Revision {
		t.Fatalf("expected conflict with latest baseline: %d %+v", code, conflicted)
	}

	// Tombstone deletion.
	code, deleted := postChanges([]ReadingMarkChange{
		{Key: mark.key(), BookID: bookID, Revision: rec2.Revision, Mark: nil},
	})
	if code != http.StatusOK || len(deleted.Conflicts) != 0 || deleted.Records[0].Mark != nil || deleted.Records[0].Version != 3 {
		t.Fatalf("delete mark: %d %+v", code, deleted)
	}

	// GET with ETag returns 200 then 304 on repeat.
	getReq := httptest.NewRequest(http.MethodGet, "/api/v1/reading-marks/android/sync", nil)
	getReq.Header.Set("Authorization", "Bearer "+token)
	getRec := httptest.NewRecorder()
	handler.ServeHTTP(getRec, getReq)
	if getRec.Code != http.StatusOK {
		t.Fatalf("GET marks: %d", getRec.Code)
	}
	etag := getRec.Header().Get("ETag")
	if etag == "" {
		t.Fatal("missing ETag header on GET marks")
	}

	notModReq := httptest.NewRequest(http.MethodGet, "/api/v1/reading-marks/android/sync", nil)
	notModReq.Header.Set("Authorization", "Bearer "+token)
	notModReq.Header.Set("If-None-Match", etag)
	notModRec := httptest.NewRecorder()
	handler.ServeHTTP(notModRec, notModReq)
	if notModRec.Code != http.StatusNotModified {
		t.Fatalf("expected 304, got %d", notModRec.Code)
	}
}
