package main

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"math"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"
)

type ReadingHistorySession struct {
	BookID  string `json:"bookId"`
	Device  string `json:"device"`
	StartMs int64  `json:"startMs"`
	EndMs   int64  `json:"endMs"`
	Chapter int    `json:"chapter"`
}

type HistorySyncReceipt struct {
	Checkpoint   string `json:"checkpoint"`
	Reset        bool   `json:"reset"`
	Stored       int    `json:"stored"`
	Existing     int    `json:"existing"`
	Ignored      int    `json:"ignored"`
	Acknowledged []int  `json:"acknowledged"`
}

type ReadingReportBucket struct {
	Date       string `json:"date"`
	DurationMs int64  `json:"durationMs"`
}

type ReadingReportBook struct {
	Name       string `json:"name"`
	Author     string `json:"author"`
	DurationMs int64  `json:"durationMs"`
}

type ReadingReport struct {
	Period      string                `json:"period"`
	DurationMs  int64                 `json:"durationMs"`
	ReadingDays int                   `json:"readingDays"`
	BookCount   int                   `json:"bookCount"`
	Buckets     []ReadingReportBucket `json:"buckets"`
	Books       []ReadingReportBook   `json:"books"`
}

type ReadingHistoryEntry struct {
	ID      string `json:"id"`
	Name    string `json:"name"`
	Author  string `json:"author"`
	Origin  string `json:"origin"`
	StartMs int64  `json:"startMs"`
	EndMs   int64  `json:"endMs"`
	Chapter int    `json:"chapter"`
}

type ReadingHistoryPage struct {
	Items []ReadingHistoryEntry `json:"items"`
	Next  *string               `json:"next"`
}

func newRandomHex(bytesLen int) string {
	buf := make([]byte, bytesLen)
	_, _ = rand.Read(buf)
	return hex.EncodeToString(buf)
}

func (db *Store) historyCheckpointTx(ctx context.Context, tx *sql.Tx) (string, error) {
	var checkpoint string
	err := tx.QueryRowContext(ctx, "SELECT value FROM reading_meta WHERE key='history_checkpoint'").Scan(&checkpoint)
	if errors.Is(err, sql.ErrNoRows) {
		checkpoint = newRandomHex(16)
		if _, err := tx.ExecContext(ctx,
			"INSERT INTO reading_meta(key,value) VALUES('history_checkpoint',?)", checkpoint); err != nil {
			return "", err
		}
		return checkpoint, nil
	}
	return checkpoint, err
}

func sessionHashID(origin, bookID, device string, startMs, endMs int64, chapter int) string {
	h := sha256.New()
	fmt.Fprintf(h, "%s\x00%s\x00%s\x00%d\x00%d\x00%d", origin, bookID, device, startMs, endMs, chapter)
	return origin + ":" + hex.EncodeToString(h.Sum(nil))[:32]
}

func validSession(sess ReadingHistorySession) bool {
	return hex64Pattern.MatchString(sess.BookID) &&
		len(sess.Device) > 0 && len(sess.Device) <= 128 &&
		sess.StartMs >= 946684800000 &&
		sess.EndMs > sess.StartMs &&
		sess.EndMs-sess.StartMs <= 604800000 &&
		sess.Chapter >= 0 && sess.Chapter < 10000000
}

func (db *Store) syncReadingSessions(ctx context.Context, clientCheckpoint string, sessions []ReadingHistorySession) (HistorySyncReceipt, error) {
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return HistorySyncReceipt{}, err
	}
	defer tx.Rollback()

	checkpoint, err := db.historyCheckpointTx(ctx, tx)
	if err != nil {
		return HistorySyncReceipt{}, err
	}
	if clientCheckpoint != "" && clientCheckpoint != checkpoint {
		if err := tx.Commit(); err != nil {
			return HistorySyncReceipt{}, err
		}
		return HistorySyncReceipt{
			Checkpoint:   checkpoint,
			Reset:        true,
			Acknowledged: []int{},
		}, nil
	}

	shelf, err := readShelf(ctx, tx)
	if err != nil {
		return HistorySyncReceipt{}, err
	}
	activeBooks := make(map[string]Book, len(shelf.Records))
	for _, rec := range shelf.Records {
		if !rec.Deleted && rec.Book != nil {
			activeBooks[rec.ID] = *rec.Book
		}
	}

	receipt := HistorySyncReceipt{
		Checkpoint:   checkpoint,
		Acknowledged: []int{},
	}
	for index, sess := range sessions {
		if !validSession(sess) {
			receipt.Ignored++
			continue
		}
		if _, ok := activeBooks[sess.BookID]; !ok {
			receipt.Ignored++
			continue
		}
		id := sessionHashID("android", sess.BookID, sess.Device, sess.StartMs, sess.EndMs, sess.Chapter)
		res, err := tx.ExecContext(ctx,
			`INSERT OR IGNORE INTO reading_sessions(id,book_id,device,origin,start_ms,end_ms,chapter) VALUES(?,?,?,'android',?,?,?)`,
			id, sess.BookID, sess.Device, sess.StartMs, sess.EndMs, sess.Chapter)
		if err != nil {
			return HistorySyncReceipt{}, err
		}
		affected, _ := res.RowsAffected()
		if affected > 0 {
			receipt.Stored++
		} else {
			receipt.Existing++
		}
		receipt.Acknowledged = append(receipt.Acknowledged, index)
	}
	return receipt, tx.Commit()
}

func (db *Store) recordWebSession(ctx context.Context, bookID string, startMs, endMs int64, chapter int) error {
	if !hex64Pattern.MatchString(bookID) || startMs < 946684800000 || endMs <= startMs || endMs-startMs > 604800000 || chapter < 0 {
		return errInvalid
	}
	id := sessionHashID("web", bookID, "browser", startMs, endMs, chapter)
	_, err := db.ExecContext(ctx,
		`INSERT OR IGNORE INTO reading_sessions(id,book_id,device,origin,start_ms,end_ms,chapter) VALUES(?,?,'browser','web',?,?,?)`,
		id, bookID, startMs, endMs, chapter)
	return err
}

func parsePeriodBounds(kind, dateStr, tz string) (int64, int64, *time.Location, error) {
	loc := time.UTC
	if tz != "" {
		if loaded, err := time.LoadLocation(tz); err == nil {
			loc = loaded
		}
	}
	ref := time.Now().In(loc)
	if dateStr != "" {
		parsed, err := time.ParseInLocation("2006-01-02", dateStr, loc)
		if err != nil {
			return 0, 0, nil, errInvalid
		}
		ref = parsed
	}
	dayStart := time.Date(ref.Year(), ref.Month(), ref.Day(), 0, 0, 0, 0, loc)
	switch strings.ToLower(kind) {
	case "", "day":
		return dayStart.UnixMilli(), dayStart.AddDate(0, 0, 1).UnixMilli(), loc, nil
	case "week":
		offset := (int(dayStart.Weekday()) + 6) % 7 // Monday = 0
		monday := dayStart.AddDate(0, 0, -offset)
		return monday.UnixMilli(), monday.AddDate(0, 0, 7).UnixMilli(), loc, nil
	case "month":
		first := time.Date(dayStart.Year(), dayStart.Month(), 1, 0, 0, 0, 0, loc)
		return first.UnixMilli(), first.AddDate(0, 1, 0).UnixMilli(), loc, nil
	case "year":
		first := time.Date(dayStart.Year(), time.January, 1, 0, 0, 0, 0, loc)
		return first.UnixMilli(), first.AddDate(1, 0, 0).UnixMilli(), loc, nil
	case "all":
		return 0, math.MaxInt64, loc, nil
	default:
		return 0, 0, nil, errInvalid
	}
}

func (db *Store) activeShelfBooksMap(ctx context.Context) (map[string]Book, error) {
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return nil, err
	}
	defer tx.Rollback()
	shelf, err := readShelf(ctx, tx)
	if err != nil {
		return nil, err
	}
	books := make(map[string]Book, len(shelf.Records))
	for _, rec := range shelf.Records {
		if !rec.Deleted && rec.Book != nil {
			books[rec.ID] = *rec.Book
		}
	}
	return books, nil
}

func (db *Store) readingReport(ctx context.Context, period, dateStr, tz string) (ReadingReport, error) {
	startMs, endMs, loc, err := parsePeriodBounds(period, dateStr, tz)
	if err != nil {
		return ReadingReport{}, err
	}
	activeBooks, err := db.activeShelfBooksMap(ctx)
	if err != nil {
		return ReadingReport{}, err
	}
	rows, err := db.QueryContext(ctx,
		"SELECT book_id, start_ms, end_ms FROM reading_sessions WHERE end_ms > ? AND start_ms < ? ORDER BY start_ms ASC",
		startMs, endMs)
	if err != nil {
		return ReadingReport{}, err
	}
	defer rows.Close()

	type bookKey struct{ name, author string }
	bucketTotals := map[string]int64{}
	bookTotals := map[bookKey]int64{}
	var totalDuration int64

	for rows.Next() {
		var bookID string
		var sMs, eMs int64
		if err := rows.Scan(&bookID, &sMs, &eMs); err != nil {
			return ReadingReport{}, err
		}
		book, ok := activeBooks[bookID]
		if !ok {
			continue
		}
		clippedStart := max(sMs, startMs)
		clippedEnd := min(eMs, endMs)
		if clippedEnd <= clippedStart {
			continue
		}
		dur := clippedEnd - clippedStart
		totalDuration += dur
		bk := bookKey{book.Name, book.Author}
		bookTotals[bk] += dur

		// Attribute duration across local calendar days spanned by the interval.
		cur := clippedStart
		for cur < clippedEnd {
			t := time.UnixMilli(cur).In(loc)
			dayKey := t.Format("2006-01-02")
			nextDay := time.Date(t.Year(), t.Month(), t.Day(), 0, 0, 0, 0, loc).AddDate(0, 0, 1).UnixMilli()
			segEnd := min(clippedEnd, nextDay)
			if segEnd <= cur {
				break
			}
			bucketTotals[dayKey] += segEnd - cur
			cur = segEnd
		}
	}
	if err := rows.Err(); err != nil {
		return ReadingReport{}, err
	}

	buckets := make([]ReadingReportBucket, 0, len(bucketTotals))
	for day, dur := range bucketTotals {
		if dur > 0 {
			buckets = append(buckets, ReadingReportBucket{Date: day, DurationMs: dur})
		}
	}
	slices.SortFunc(buckets, func(a, b ReadingReportBucket) int { return strings.Compare(a.Date, b.Date) })

	books := make([]ReadingReportBook, 0, len(bookTotals))
	for bk, dur := range bookTotals {
		if dur > 0 {
			books = append(books, ReadingReportBook{Name: bk.name, Author: bk.author, DurationMs: dur})
		}
	}
	slices.SortFunc(books, func(a, b ReadingReportBook) int {
		if a.DurationMs != b.DurationMs {
			if a.DurationMs > b.DurationMs {
				return -1
			}
			return 1
		}
		if c := strings.Compare(a.Name, b.Name); c != 0 {
			return c
		}
		return strings.Compare(a.Author, b.Author)
	})

	kind := strings.ToLower(period)
	if kind == "" {
		kind = "day"
	}
	return ReadingReport{
		Period:      kind,
		DurationMs:  totalDuration,
		ReadingDays: len(buckets),
		BookCount:   len(books),
		Buckets:     buckets,
		Books:       books,
	}, nil
}

func (db *Store) readingHistoryPage(ctx context.Context, period, dateStr, tz, after string, limit int) (ReadingHistoryPage, error) {
	startMs, endMs, _, err := parsePeriodBounds(period, dateStr, tz)
	if err != nil {
		return ReadingHistoryPage{}, err
	}
	activeBooks, err := db.activeShelfBooksMap(ctx)
	if err != nil {
		return ReadingHistoryPage{}, err
	}
	if limit <= 0 || limit > 100 {
		limit = 50
	}
	var cursorStart int64 = math.MaxInt64
	cursorID := ""
	hasCursor := false
	if after != "" {
		prefix, rest, ok := strings.Cut(after, ":")
		if !ok || rest == "" {
			return ReadingHistoryPage{}, errInvalid
		}
		parsed, err := strconv.ParseInt(prefix, 10, 64)
		if err != nil {
			return ReadingHistoryPage{}, errInvalid
		}
		cursorStart = parsed
		cursorID = rest
		hasCursor = true
	}

	var rows *sql.Rows
	if hasCursor {
		rows, err = db.QueryContext(ctx,
			`SELECT id, book_id, origin, start_ms, end_ms, chapter FROM reading_sessions
			 WHERE end_ms > ? AND start_ms < ?
			   AND (start_ms < ? OR (start_ms = ? AND id < ?))
			 ORDER BY start_ms DESC, id DESC`,
			startMs, endMs, cursorStart, cursorStart, cursorID)
	} else {
		rows, err = db.QueryContext(ctx,
			`SELECT id, book_id, origin, start_ms, end_ms, chapter FROM reading_sessions
			 WHERE end_ms > ? AND start_ms < ?
			 ORDER BY start_ms DESC, id DESC`,
			startMs, endMs)
	}
	if err != nil {
		return ReadingHistoryPage{}, err
	}
	defer rows.Close()

	items := make([]ReadingHistoryEntry, 0, limit+1)
	for rows.Next() {
		var id, bookID, origin string
		var sMs, eMs int64
		var chapter int
		if err := rows.Scan(&id, &bookID, &origin, &sMs, &eMs, &chapter); err != nil {
			return ReadingHistoryPage{}, err
		}
		book, ok := activeBooks[bookID]
		if !ok {
			continue
		}
		items = append(items, ReadingHistoryEntry{
			ID:      id,
			Name:    book.Name,
			Author:  book.Author,
			Origin:  origin,
			StartMs: sMs,
			EndMs:   eMs,
			Chapter: chapter,
		})
		if len(items) > limit {
			break
		}
	}
	if err := rows.Err(); err != nil {
		return ReadingHistoryPage{}, err
	}
	page := ReadingHistoryPage{Items: items}
	if len(items) > limit {
		page.Items = items[:limit]
		last := page.Items[limit-1]
		next := fmt.Sprintf("%d:%s", last.StartMs, last.ID)
		page.Next = &next
	}
	return page, nil
}

func (s *ReaderServer) readingStatsSync(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Checkpoint string                  `json:"checkpoint"`
		Timezone   string                  `json:"timezone"`
		Sessions   []ReadingHistorySession `json:"sessions"`
	}
	if parseBody(w, r, &body, 4<<20) != nil || len(body.Sessions) > 512 {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_history_upload"})
		return
	}
	receipt, err := s.db.syncReadingSessions(r.Context(), body.Checkpoint, body.Sessions)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "history_sync_failed"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"data": receipt})
}

func (s *ReaderServer) readingStatsReport(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	report, err := s.db.readingReport(r.Context(), q.Get("period"), q.Get("date"), q.Get("tz"))
	if err != nil {
		status := http.StatusInternalServerError
		if errors.Is(err, errInvalid) {
			status = http.StatusBadRequest
		}
		writeJSON(w, status, map[string]string{"error": "reading_report_failed"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"data": report})
}

func (s *ReaderServer) readingStatsHistory(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	page, err := s.db.readingHistoryPage(r.Context(), q.Get("period"), q.Get("date"), q.Get("tz"), q.Get("after"), 50)
	if err != nil {
		status := http.StatusInternalServerError
		if errors.Is(err, errInvalid) {
			status = http.StatusBadRequest
		}
		writeJSON(w, status, map[string]string{"error": "reading_history_failed"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"data": page})
}

func (s *ReaderServer) recordWebReadingSession(w http.ResponseWriter, r *http.Request) {
	var body struct {
		BookID  string `json:"bookId"`
		StartMs int64  `json:"startMs"`
		EndMs   int64  `json:"endMs"`
		Chapter int    `json:"chapter"`
	}
	if parseBody(w, r, &body, 16<<10) != nil {
		respond(w, nil, errInvalid)
		return
	}
	err := s.db.recordWebSession(r.Context(), body.BookID, body.StartMs, body.EndMs, body.Chapter)
	respond(w, true, err)
}
