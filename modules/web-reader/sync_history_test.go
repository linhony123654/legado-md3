package main

import (
	"bytes"
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestReadingHistorySyncReportAndPagination(t *testing.T) {
	srv, handler, token := newTestSyncServer(t)
	ctx := context.Background()
	sharedBook := Book{Origin: "https://src.test", BookURL: "https://src.test/shared", Name: "Shared Novel", Author: "Writer"}
	privateBook := Book{Origin: "https://src.test", BookURL: "https://src.test/private", Name: "Private Novel", Author: "Hidden"}
	if _, err := srv.db.syncShelf(ctx, []ShelfRecord{{ID: sharedBook.id(), Book: &sharedBook}}); err != nil {
		t.Fatal(err)
	}

	start1 := time.Date(2025, 7, 10, 10, 0, 0, 0, time.UTC).UnixMilli()
	end1 := start1 + 120_000
	start2 := time.Date(2025, 7, 10, 14, 0, 0, 0, time.UTC).UnixMilli()
	end2 := start2 + 60_000

	upload := func(checkpoint string, sessions []ReadingHistorySession) HistorySyncReceipt {
		body, _ := json.Marshal(map[string]any{
			"checkpoint": checkpoint,
			"timezone":   "UTC",
			"sessions":   sessions,
		})
		req := httptest.NewRequest(http.MethodPost, "/api/v1/reading-stats/android/sync", bytes.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+token)
		rec := httptest.NewRecorder()
		handler.ServeHTTP(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("upload history: %d %s", rec.Code, rec.Body.String())
		}
		var reply struct {
			Data HistorySyncReceipt `json:"data"`
		}
		if err := json.Unmarshal(rec.Body.Bytes(), &reply); err != nil {
			t.Fatal(err)
		}
		return reply.Data
	}

	// First upload: 1 shared session accepted, 1 unshared book ignored.
	r1 := upload("", []ReadingHistorySession{
		{BookID: sharedBook.id(), Device: "dev-hash", StartMs: start1, EndMs: end1, Chapter: 5},
		{BookID: privateBook.id(), Device: "dev-hash", StartMs: start2, EndMs: end2, Chapter: 2},
	})
	if r1.Reset || r1.Stored != 1 || r1.Existing != 0 || r1.Ignored != 1 || len(r1.Acknowledged) != 1 || r1.Checkpoint == "" {
		t.Fatalf("unexpected first receipt: %+v", r1)
	}

	// Re-uploading the same session deduplicates into existing=1.
	r2 := upload(r1.Checkpoint, []ReadingHistorySession{
		{BookID: sharedBook.id(), Device: "dev-hash", StartMs: start1, EndMs: end1, Chapter: 5},
	})
	if r2.Reset || r2.Stored != 0 || r2.Existing != 1 || len(r2.Acknowledged) != 1 {
		t.Fatalf("unexpected dedup receipt: %+v", r2)
	}

	// Mismatched checkpoint triggers reset=true.
	rReset := upload("stale-checkpoint", []ReadingHistorySession{
		{BookID: sharedBook.id(), Device: "dev-hash", StartMs: start1, EndMs: end1, Chapter: 5},
	})
	if !rReset.Reset || rReset.Checkpoint != r1.Checkpoint {
		t.Fatalf("expected reset receipt: %+v", rReset)
	}

	// Record a web session as well.
	if err := srv.db.recordWebSession(ctx, sharedBook.id(), start2, end2, 6); err != nil {
		t.Fatal(err)
	}

	// Fetch day report.
	repReq := httptest.NewRequest(http.MethodGet, "/api/v1/reading-stats/android/report?period=day&date=2025-07-10&tz=UTC", nil)
	repReq.Header.Set("Authorization", "Bearer "+token)
	repRec := httptest.NewRecorder()
	handler.ServeHTTP(repRec, repReq)
	if repRec.Code != http.StatusOK {
		t.Fatalf("report: %d %s", repRec.Code, repRec.Body.String())
	}
	var repEnvelope struct {
		Data ReadingReport `json:"data"`
	}
	if err := json.Unmarshal(repRec.Body.Bytes(), &repEnvelope); err != nil {
		t.Fatal(err)
	}
	rep := repEnvelope.Data
	if rep.DurationMs != 180_000 || rep.ReadingDays != 1 || rep.BookCount != 1 ||
		len(rep.Buckets) != 1 || rep.Buckets[0].Date != "2025-07-10" ||
		len(rep.Books) != 1 || rep.Books[0].Name != "Shared Novel" {
		t.Fatalf("unexpected report: %+v", rep)
	}

	// Fetch history page: newest first (web session at 14:00, then android session at 10:00).
	histReq := httptest.NewRequest(http.MethodGet, "/api/v1/reading-stats/android/history?period=day&date=2025-07-10&tz=UTC", nil)
	histReq.Header.Set("Authorization", "Bearer "+token)
	histRec := httptest.NewRecorder()
	handler.ServeHTTP(histRec, histReq)
	var histEnvelope struct {
		Data ReadingHistoryPage `json:"data"`
	}
	if err := json.Unmarshal(histRec.Body.Bytes(), &histEnvelope); err != nil {
		t.Fatal(err)
	}
	if len(histEnvelope.Data.Items) != 2 || histEnvelope.Data.Items[0].Origin != "web" || histEnvelope.Data.Items[1].Origin != "android" {
		t.Fatalf("unexpected history items: %+v", histEnvelope.Data)
	}
}
