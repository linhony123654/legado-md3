package main

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
)

var hex64Pattern = regexp.MustCompile(`^[a-f0-9]{64}$`)

type ReadingMark struct {
	ID           string `json:"id,omitempty"`
	Time         int64  `json:"time,omitempty"`
	BookName     string `json:"bookName,omitempty"`
	BookAuthor   string `json:"bookAuthor,omitempty"`
	BookURL      string `json:"bookUrl,omitempty"`
	ChapterIndex *int   `json:"chapterIndex,omitempty"`
	ChapterName  string `json:"chapterName,omitempty"`
	ChapterPos   int    `json:"chapterPos,omitempty"`
	BookText     string `json:"bookText,omitempty"`
	Content      string `json:"content,omitempty"`
	AnchorJSON   string `json:"anchorJson,omitempty"`
	StyleJSON    string `json:"styleJson,omitempty"`
	Note         string `json:"note,omitempty"`
	Enabled      *bool  `json:"enabled,omitempty"`
	CreatedAt    int64  `json:"createdAt,omitempty"`
	UpdatedAt    int64  `json:"updatedAt,omitempty"`
}

func (m ReadingMark) key() string {
	if m.Time != 0 {
		return "bookmark:" + strconv.FormatInt(m.Time, 10)
	}
	return "mark:" + m.ID
}

type ReadingMarkChange struct {
	Key      string       `json:"key"`
	BookID   string       `json:"bookId"`
	Revision string       `json:"revision"`
	Mark     *ReadingMark `json:"mark,omitempty"`
}

type ReadingMarkRecord struct {
	Key      string       `json:"key"`
	BookID   string       `json:"bookId"`
	Revision string       `json:"revision"`
	Version  int          `json:"version"`
	Mark     *ReadingMark `json:"mark,omitempty"`
}

type ReadingMarksReply struct {
	Records   []ReadingMarkRecord `json:"records"`
	Conflicts []string            `json:"conflicts"`
	Next      *string             `json:"next"`
}

func computeMarkRevision(key, bookID string, version int, markJSON string) string {
	h := sha256.New()
	fmt.Fprintf(h, "mark-v1:%s\x00%s\x00%d\x00%s", key, bookID, version, markJSON)
	return hex.EncodeToString(h.Sum(nil))
}

func validateMarkChange(change ReadingMarkChange) error {
	if len(change.Key) == 0 || len(change.Key) > 200 || !hex64Pattern.MatchString(change.BookID) {
		return errInvalid
	}
	if change.Revision != "" && !hex64Pattern.MatchString(change.Revision) {
		return errInvalid
	}
	if change.Mark != nil {
		if change.Mark.key() != change.Key {
			return errInvalid
		}
		if change.Mark.Time == 0 && strings.TrimSpace(change.Mark.ID) == "" {
			return errInvalid
		}
		if len(change.Mark.BookText) > 64<<10 || len(change.Mark.Content) > 64<<10 ||
			len(change.Mark.Note) > 64<<10 || len(change.Mark.AnchorJSON) > 32<<10 ||
			len(change.Mark.StyleJSON) > 16<<10 {
			return errInvalid
		}
	}
	return nil
}

func marshalMarkPayload(mark *ReadingMark) (sql.NullString, string, error) {
	if mark == nil {
		return sql.NullString{}, "", nil
	}
	raw, err := json.Marshal(mark)
	if err != nil {
		return sql.NullString{}, "", err
	}
	text := string(raw)
	return sql.NullString{String: text, Valid: true}, text, nil
}

func (db *Store) applyMarkChanges(ctx context.Context, changes []ReadingMarkChange) (ReadingMarksReply, error) {
	reply := ReadingMarksReply{Records: []ReadingMarkRecord{}, Conflicts: []string{}}
	seen := make(map[string]bool, len(changes))
	for _, change := range changes {
		if seen[change.Key] || validateMarkChange(change) != nil {
			return reply, errInvalid
		}
		seen[change.Key] = true
	}
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return reply, err
	}
	defer tx.Rollback()
	now := time.Now().UnixMilli()
	for _, change := range changes {
		var existingBookID, existingRev string
		var existingVersion int
		var existingMark sql.NullString
		err := tx.QueryRowContext(ctx,
			"SELECT book_id, revision, version, mark FROM reading_marks WHERE key=?",
			change.Key).Scan(&existingBookID, &existingRev, &existingVersion, &existingMark)
		if errors.Is(err, sql.ErrNoRows) {
			if change.Revision != "" {
				reply.Conflicts = append(reply.Conflicts, change.Key)
				continue
			}
			nullPayload, textPayload, err := marshalMarkPayload(change.Mark)
			if err != nil {
				return reply, err
			}
			version := 1
			rev := computeMarkRevision(change.Key, change.BookID, version, textPayload)
			if _, err := tx.ExecContext(ctx,
				"INSERT INTO reading_marks(key,book_id,revision,version,mark,updated_at) VALUES(?,?,?,?,?,?)",
				change.Key, change.BookID, rev, version, nullPayload, now); err != nil {
				return reply, err
			}
			reply.Records = append(reply.Records, ReadingMarkRecord{
				Key: change.Key, BookID: change.BookID, Revision: rev, Version: version, Mark: change.Mark,
			})
			continue
		}
		if err != nil {
			return reply, err
		}
		var parsedExisting *ReadingMark
		if existingMark.Valid {
			var decoded ReadingMark
			if err := json.Unmarshal([]byte(existingMark.String), &decoded); err == nil {
				parsedExisting = &decoded
			}
		}
		existingRecord := ReadingMarkRecord{
			Key: change.Key, BookID: existingBookID, Revision: existingRev, Version: existingVersion, Mark: parsedExisting,
		}
		if existingBookID != change.BookID || change.Revision != existingRev {
			reply.Conflicts = append(reply.Conflicts, change.Key)
			reply.Records = append(reply.Records, existingRecord)
			continue
		}
		nullPayload, textPayload, err := marshalMarkPayload(change.Mark)
		if err != nil {
			return reply, err
		}
		if existingMark.Valid == nullPayload.Valid && existingMark.String == nullPayload.String {
			reply.Records = append(reply.Records, existingRecord)
			continue
		}
		nextVersion := existingVersion + 1
		nextRev := computeMarkRevision(change.Key, change.BookID, nextVersion, textPayload)
		if _, err := tx.ExecContext(ctx,
			"UPDATE reading_marks SET revision=?, version=?, mark=?, updated_at=? WHERE key=?",
			nextRev, nextVersion, nullPayload, now, change.Key); err != nil {
			return reply, err
		}
		reply.Records = append(reply.Records, ReadingMarkRecord{
			Key: change.Key, BookID: change.BookID, Revision: nextRev, Version: nextVersion, Mark: change.Mark,
		})
	}
	return reply, tx.Commit()
}

func (db *Store) marksETag(ctx context.Context, bookID string) (string, error) {
	var rows *sql.Rows
	var err error
	if bookID != "" {
		rows, err = db.QueryContext(ctx, "SELECT key, revision, version FROM reading_marks WHERE book_id=? ORDER BY key", bookID)
	} else {
		rows, err = db.QueryContext(ctx, "SELECT key, revision, version FROM reading_marks ORDER BY key")
	}
	if err != nil {
		return "", err
	}
	defer rows.Close()
	h := sha256.New()
	for rows.Next() {
		var key, rev string
		var ver int
		if err := rows.Scan(&key, &rev, &ver); err != nil {
			return "", err
		}
		fmt.Fprintf(h, "%s:%s:%d\n", key, rev, ver)
	}
	if err := rows.Err(); err != nil {
		return "", err
	}
	return `"` + hex.EncodeToString(h.Sum(nil))[:24] + `"`, nil
}

func (db *Store) listMarks(ctx context.Context, after, bookID string, limit int) (ReadingMarksReply, error) {
	reply := ReadingMarksReply{Records: []ReadingMarkRecord{}, Conflicts: []string{}}
	if limit <= 0 || limit > 200 {
		limit = 200
	}
	var rows *sql.Rows
	var err error
	if bookID != "" {
		rows, err = db.QueryContext(ctx,
			"SELECT key, book_id, revision, version, mark FROM reading_marks WHERE book_id=? AND key > ? ORDER BY key LIMIT ?",
			bookID, after, limit+1)
	} else {
		rows, err = db.QueryContext(ctx,
			"SELECT key, book_id, revision, version, mark FROM reading_marks WHERE key > ? ORDER BY key LIMIT ?",
			after, limit+1)
	}
	if err != nil {
		return reply, err
	}
	defer rows.Close()
	for rows.Next() {
		var key, bid, rev string
		var ver int
		var raw sql.NullString
		if err := rows.Scan(&key, &bid, &rev, &ver, &raw); err != nil {
			return reply, err
		}
		var mark *ReadingMark
		if raw.Valid {
			var decoded ReadingMark
			if err := json.Unmarshal([]byte(raw.String), &decoded); err != nil {
				continue
			}
			mark = &decoded
		}
		reply.Records = append(reply.Records, ReadingMarkRecord{
			Key: key, BookID: bid, Revision: rev, Version: ver, Mark: mark,
		})
	}
	if err := rows.Err(); err != nil {
		return reply, err
	}
	if len(reply.Records) > limit {
		next := reply.Records[limit-1].Key
		reply.Records = reply.Records[:limit]
		reply.Next = &next
	}
	return reply, nil
}

func (s *ReaderServer) readingMarksSync(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var body struct {
			Changes []ReadingMarkChange `json:"changes"`
		}
		if parseBody(w, r, &body, 8<<20) != nil || len(body.Changes) > 200 {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_mark_change"})
			return
		}
		reply, err := s.db.applyMarkChanges(r.Context(), body.Changes)
		if err != nil {
			status := http.StatusInternalServerError
			if errors.Is(err, errInvalid) {
				status = http.StatusBadRequest
			}
			writeJSON(w, status, map[string]string{"error": "mark_sync_failed"})
			return
		}
		writeJSON(w, http.StatusOK, reply)
		return
	}
	after := r.URL.Query().Get("after")
	bookID := r.URL.Query().Get("bookId")
	if bookID != "" && !hex64Pattern.MatchString(bookID) {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_book_id"})
		return
	}
	if after == "" {
		etag, err := s.db.marksETag(r.Context(), bookID)
		if err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "mark_sync_failed"})
			return
		}
		w.Header().Set("ETag", etag)
		if r.Header.Get("If-None-Match") == etag {
			w.WriteHeader(http.StatusNotModified)
			return
		}
	}
	reply, err := s.db.listMarks(r.Context(), after, bookID, 200)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{"error": "mark_sync_failed"})
		return
	}
	writeJSON(w, http.StatusOK, reply)
}
