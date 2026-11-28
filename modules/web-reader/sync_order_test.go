package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"slices"
	"testing"
)

func newTestSyncServer(t *testing.T) (*ReaderServer, http.Handler, string) {
	t.Helper()
	db, err := openStore(filepath.Join(t.TempDir(), "reader.db"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { db.Close() })
	token := "abcdefghijklmnopqrstuvwxyz012345"
	srv := newReaderServer(db, newEngine(http.DefaultTransport), token)
	return srv, srv.handler(nil), token
}

func TestShelfOrderNegotiationPartialReorderAndConflict(t *testing.T) {
	srv, handler, token := newTestSyncServer(t)
	ctx := context.Background()
	b1 := Book{Origin: "https://src.test", BookURL: "https://src.test/1", Name: "Alpha"}
	b2 := Book{Origin: "https://src.test", BookURL: "https://src.test/2", Name: "Beta"}
	b3 := Book{Origin: "https://src.test", BookURL: "https://src.test/3", Name: "Gamma"}
	if _, err := srv.db.syncShelf(ctx, []ShelfRecord{
		{ID: b1.id(), Book: &b1},
		{ID: b2.id(), Book: &b2},
		{ID: b3.id(), Book: &b3},
	}); err != nil {
		t.Fatal(err)
	}

	// Without capability header, bookOrder/markSync/historySync are omitted.
	req := httptest.NewRequest(http.MethodGet, "/api/v1/shelf", nil)
	req.Header.Set("Authorization", "Bearer "+token)
	rec := httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("GET shelf: %d %s", rec.Code, rec.Body.String())
	}
	var plain ShelfSnapshot
	if err := json.Unmarshal(rec.Body.Bytes(), &plain); err != nil {
		t.Fatal(err)
	}
	if plain.BookOrder != nil || plain.MarkSync || plain.HistorySync {
		t.Fatalf("unexpected capabilities without headers: %+v", plain)
	}

	// With capability headers, all 3 protocols are advertised.
	req = httptest.NewRequest(http.MethodGet, "/api/v1/shelf", nil)
	req.Header.Set("Authorization", "Bearer "+token)
	req.Header.Set("X-Legado-Shelf-Order", "1")
	req.Header.Set("X-Legado-Mark-Sync", "1")
	req.Header.Set("X-Legado-Reading-History", "1")
	rec = httptest.NewRecorder()
	handler.ServeHTTP(rec, req)
	var negotiated ShelfSnapshot
	if err := json.Unmarshal(rec.Body.Bytes(), &negotiated); err != nil {
		t.Fatal(err)
	}
	if negotiated.BookOrder == nil || negotiated.BookOrder.Arranged || len(negotiated.BookOrder.Books) != 3 ||
		!negotiated.MarkSync || !negotiated.HistorySync {
		t.Fatalf("negotiated snapshot: %+v", negotiated)
	}
	etag1 := rec.Header().Get("ETag")

	// Partial slice reorder swaps the first two slots and keeps the third untouched.
	initial := negotiated.BookOrder.Books
	proposed := []string{initial[1], initial[0]}
	body, _ := json.Marshal(map[string]any{"books": proposed})
	putReq := httptest.NewRequest(http.MethodPut, "/api/v1/shelf/order", bytes.NewReader(body))
	putReq.Header.Set("Authorization", "Bearer "+token)
	putReq.Header.Set("If-Match", `"`+negotiated.BookOrder.Revision+`"`)
	putRec := httptest.NewRecorder()
	handler.ServeHTTP(putRec, putReq)
	if putRec.Code != http.StatusOK {
		t.Fatalf("PUT order: %d %s", putRec.Code, putRec.Body.String())
	}
	var updated ShelfBookOrder
	if err := json.Unmarshal(putRec.Body.Bytes(), &updated); err != nil {
		t.Fatal(err)
	}
	want := []string{initial[1], initial[0], initial[2]}
	if !updated.Arranged || !slices.Equal(updated.Books, want) || updated.Revision == negotiated.BookOrder.Revision {
		t.Fatalf("updated order: %+v want %v", updated, want)
	}

	// Stale If-Match returns 409 with latest order.
	staleReq := httptest.NewRequest(http.MethodPut, "/api/v1/shelf/order", bytes.NewReader(body))
	staleReq.Header.Set("Authorization", "Bearer "+token)
	staleReq.Header.Set("If-Match", `"`+negotiated.BookOrder.Revision+`"`)
	staleRec := httptest.NewRecorder()
	handler.ServeHTTP(staleRec, staleReq)
	if staleRec.Code != http.StatusConflict {
		t.Fatalf("expected 409 conflict, got %d", staleRec.Code)
	}
	var conflictOrder ShelfBookOrder
	if err := json.Unmarshal(staleRec.Body.Bytes(), &conflictOrder); err != nil {
		t.Fatal(err)
	}
	if conflictOrder.Revision != updated.Revision {
		t.Fatalf("conflict should return latest revision: %+v", conflictOrder)
	}

	// Shelf ETag must change after order update (must not return 304).
	etagReq := httptest.NewRequest(http.MethodGet, "/api/v1/shelf", nil)
	etagReq.Header.Set("Authorization", "Bearer "+token)
	etagReq.Header.Set("X-Legado-Shelf-Order", "1")
	etagReq.Header.Set("X-Legado-Mark-Sync", "1")
	etagReq.Header.Set("X-Legado-Reading-History", "1")
	etagReq.Header.Set("If-None-Match", etag1)
	etagRec := httptest.NewRecorder()
	handler.ServeHTTP(etagRec, etagReq)
	if etagRec.Code != http.StatusOK {
		t.Fatalf("expected 200 after order update, got %d", etagRec.Code)
	}

	// GET /api/v1/getBookshelf should return books in the custom synced order.
	bsReq := httptest.NewRequest(http.MethodGet, "/api/v1/getBookshelf", nil)
	bsReq.Header.Set("Authorization", "Bearer "+token)
	bsRec := httptest.NewRecorder()
	handler.ServeHTTP(bsRec, bsReq)
	var envelope struct {
		IsSuccess bool      `json:"isSuccess"`
		Data      []WebBook `json:"data"`
	}
	if err := json.Unmarshal(bsRec.Body.Bytes(), &envelope); err != nil || !envelope.IsSuccess {
		t.Fatalf("bookshelf: %s", bsRec.Body.String())
	}
	gotIDs := []string{envelope.Data[0].ID, envelope.Data[1].ID, envelope.Data[2].ID}
	if !slices.Equal(gotIDs, want) {
		t.Fatalf("bookshelf order = %v, want %v", gotIDs, want)
	}
}
