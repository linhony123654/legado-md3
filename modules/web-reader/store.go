package main

import (
	"context"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"regexp"
	"slices"
	"strings"
	"sync/atomic"

	_ "modernc.org/sqlite"
)

type Book struct {
	BookURL    string   `json:"bookUrl"`
	Origin     string   `json:"origin"`
	TocURL     string   `json:"tocUrl,omitempty"`
	Name       string   `json:"name"`
	Author     string   `json:"author"`
	CoverURL   string   `json:"coverUrl,omitempty"`
	Intro      string   `json:"intro,omitempty"`
	Kind       string   `json:"kind,omitempty"`
	OriginName string   `json:"originName,omitempty"`
	Groups     []string `json:"groups,omitempty"`
}

func (b Book) id() string {
	sum := sha256.Sum256([]byte(b.Origin + "\x00" + b.BookURL))
	return hex.EncodeToString(sum[:])
}

type Group struct {
	Name  string `json:"name"`
	Order int    `json:"order"`
}

type ShelfRecord struct {
	ID       string `json:"id"`
	Revision int64  `json:"revision"`
	Deleted  bool   `json:"deleted,omitempty"`
	Book     *Book  `json:"book,omitempty"`
	Group    *Group `json:"group,omitempty"`
}

type ShelfSnapshot struct {
	Revision    int64           `json:"revision"`
	Records     []ShelfRecord   `json:"records"`
	Conflicts   []string        `json:"conflicts"`
	BookOrder   *ShelfBookOrder `json:"bookOrder,omitempty"`
	MarkSync    bool            `json:"markSync,omitempty"`
	HistorySync bool            `json:"historySync,omitempty"`
}

type Store struct {
	*sql.DB
	catalogueWrites atomic.Int64
}

var (
	errInvalid = errors.New("invalid request")
	errMissing = errors.New("not found")
	recordID   = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{0,79}$`)
)

func openStore(filename string) (*Store, error) {
	db, err := sql.Open("sqlite", filename)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if _, err = db.Exec(`
		PRAGMA journal_mode = WAL;
		PRAGMA synchronous = NORMAL;
		PRAGMA busy_timeout = 5000;
		CREATE TABLE IF NOT EXISTS shelf (
			id TEXT PRIMARY KEY, revision INTEGER NOT NULL, record TEXT NOT NULL
		);
		CREATE TABLE IF NOT EXISTS sources (id TEXT PRIMARY KEY, source TEXT NOT NULL);
		CREATE TABLE IF NOT EXISTS catalogue (id TEXT PRIMARY KEY, book TEXT NOT NULL);
		CREATE TABLE IF NOT EXISTS progress (id TEXT PRIMARY KEY, checkpoint TEXT NOT NULL);
		CREATE TABLE IF NOT EXISTS deferred_progress (
			id TEXT NOT NULL, checkpoint TEXT NOT NULL, PRIMARY KEY(id,checkpoint)
		);
		CREATE TABLE IF NOT EXISTS shelf_order (
			id INTEGER PRIMARY KEY CHECK (id = 1),
			seq INTEGER NOT NULL DEFAULT 0,
			revision TEXT NOT NULL,
			arranged INTEGER NOT NULL DEFAULT 0,
			books TEXT NOT NULL DEFAULT '[]'
		);
		CREATE TABLE IF NOT EXISTS reading_marks (
			key TEXT PRIMARY KEY,
			book_id TEXT NOT NULL,
			revision TEXT NOT NULL,
			version INTEGER NOT NULL,
			mark TEXT,
			updated_at INTEGER NOT NULL
		);
		CREATE INDEX IF NOT EXISTS idx_reading_marks_book ON reading_marks(book_id);
		CREATE TABLE IF NOT EXISTS reading_sessions (
			id TEXT PRIMARY KEY,
			book_id TEXT NOT NULL,
			device TEXT NOT NULL,
			origin TEXT NOT NULL,
			start_ms INTEGER NOT NULL,
			end_ms INTEGER NOT NULL,
			chapter INTEGER NOT NULL
		);
		CREATE INDEX IF NOT EXISTS idx_reading_sessions_start ON reading_sessions(start_ms DESC, id DESC);
		CREATE TABLE IF NOT EXISTS reading_meta (
			key TEXT PRIMARY KEY,
			value TEXT NOT NULL
		);
		CREATE TABLE IF NOT EXISTS read_config (
			id INTEGER PRIMARY KEY CHECK (id = 1),
			config TEXT NOT NULL
		);
	`); err != nil {
		db.Close()
		return nil, err
	}
	return &Store{DB: db}, nil
}

func (db *Store) loadReadConfig(ctx context.Context) (json.RawMessage, error) {
	var raw string
	err := db.QueryRowContext(ctx, "SELECT config FROM read_config WHERE id=1").Scan(&raw)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return json.RawMessage(raw), nil
}

func (db *Store) saveReadConfig(ctx context.Context, raw json.RawMessage) error {
	if !json.Valid(raw) || len(raw) > 32<<10 {
		return errInvalid
	}
	_, err := db.ExecContext(ctx,
		"INSERT INTO read_config(id,config) VALUES(1,?) ON CONFLICT(id) DO UPDATE SET config=excluded.config",
		string(raw))
	return err
}

func httpURL(value string) bool {
	// Legado permits a JSON request-options suffix after an absolute URL.
	base, _ := splitAddress(value)
	parsed, err := url.Parse(base)
	return err == nil && parsed.Hostname() != "" && parsed.User == nil &&
		(parsed.Scheme == "http" || parsed.Scheme == "https")
}

func validateRecord(record *ShelfRecord) error {
	if !recordID.MatchString(record.ID) || record.Revision < 0 {
		return errInvalid
	}
	switch {
	case record.Deleted:
		if record.Book != nil || record.Group != nil {
			return errInvalid
		}
	case record.Group != nil:
		if record.Book != nil || strings.TrimSpace(record.Group.Name) == "" || len(record.Group.Name) > 512 {
			return errInvalid
		}
	case record.Book != nil:
		book := *record.Book
		if record.ID != book.id() || !httpURL(book.BookURL) || strings.ContainsRune(book.Origin+book.BookURL, 0) ||
			book.Origin == "" || strings.TrimSpace(book.Name) == "" || len(book.BookURL) > 8192 ||
			len(book.Origin) > 8192 || len(book.Intro) > 64<<10 || len(book.Groups) > 64 {
			return errInvalid
		}
		book.Groups = slices.Clone(book.Groups)
		slices.Sort(book.Groups)
		book.Groups = slices.Compact(book.Groups)
		for _, id := range book.Groups {
			if !recordID.MatchString(id) {
				return errInvalid
			}
		}
		record.Book = &book
	default:
		return errInvalid
	}
	return nil
}

func readShelf(ctx context.Context, tx *sql.Tx) (ShelfSnapshot, error) {
	result := ShelfSnapshot{Records: []ShelfRecord{}, Conflicts: []string{}}
	rows, err := tx.QueryContext(ctx, "SELECT record FROM shelf ORDER BY id")
	if err != nil {
		return result, err
	}
	defer rows.Close()
	for rows.Next() {
		var raw string
		var record ShelfRecord
		if err := rows.Scan(&raw); err != nil {
			return result, err
		}
		if err := json.Unmarshal([]byte(raw), &record); err != nil {
			return result, err
		}
		result.Revision = max(result.Revision, record.Revision)
		result.Records = append(result.Records, record)
	}
	return result, rows.Err()
}

func (db *Store) syncShelf(ctx context.Context, changes []ShelfRecord) (ShelfSnapshot, error) {
	seen := make(map[string]bool, len(changes))
	for index := range changes {
		change := &changes[index]
		if seen[change.ID] || validateRecord(change) != nil {
			return ShelfSnapshot{}, errInvalid
		}
		seen[change.ID] = true
	}
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return ShelfSnapshot{}, err
	}
	defer tx.Rollback()
	snapshot, err := readShelf(ctx, tx)
	if err != nil {
		return snapshot, err
	}
	records := make(map[string]ShelfRecord, len(snapshot.Records))
	for _, record := range snapshot.Records {
		records[record.ID] = record
	}
	for _, change := range changes {
		current := records[change.ID]
		if shelfValuesEqual(current, change) {
			continue
		}
		if current.Revision != change.Revision {
			snapshot.Conflicts = append(snapshot.Conflicts, change.ID)
			continue
		}
		if current.Book != nil && change.Group != nil || current.Group != nil && change.Book != nil {
			return ShelfSnapshot{}, errInvalid
		}
		snapshot.Revision++
		change.Revision = snapshot.Revision
		body, err := json.Marshal(change)
		if err != nil {
			return snapshot, err
		}
		if _, err = tx.ExecContext(ctx, `INSERT INTO shelf(id,revision,record) VALUES(?,?,?)
			ON CONFLICT(id) DO UPDATE SET revision=excluded.revision,record=excluded.record`,
			change.ID, change.Revision, body); err != nil {
			return snapshot, err
		}
		records[change.ID] = change
	}
	snapshot.Records = snapshot.Records[:0]
	for _, record := range records {
		snapshot.Records = append(snapshot.Records, record)
	}
	slices.SortFunc(snapshot.Records, func(a, b ShelfRecord) int { return strings.Compare(a.ID, b.ID) })
	return snapshot, tx.Commit()
}

func shelfValuesEqual(current, next ShelfRecord) bool {
	if current.ID != next.ID {
		return false
	}
	current.Revision = next.Revision
	left, _ := json.Marshal(current)
	right, _ := json.Marshal(next)
	return string(left) == string(right)
}

func (db *Store) rememberBook(ctx context.Context, book Book) error {
	body, err := json.Marshal(book)
	if err != nil {
		return err
	}
	_, err = db.ExecContext(ctx, `INSERT INTO catalogue(id,book) VALUES(?,?)
		ON CONFLICT(id) DO UPDATE SET book=excluded.book`, book.id(), body)
	if err == nil && db.catalogueWrites.Add(1)%200 == 0 {
		_, _ = db.ExecContext(ctx, `DELETE FROM catalogue WHERE rowid NOT IN (
			SELECT rowid FROM catalogue ORDER BY rowid DESC LIMIT 2000
		)`)
	}
	return err
}

func (db *Store) allLocalProgress(ctx context.Context) (map[string]browserProgress, error) {
	rows, err := db.QueryContext(ctx, "SELECT id, checkpoint FROM progress")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := make(map[string]browserProgress)
	for rows.Next() {
		var id string
		var raw []byte
		if err := rows.Scan(&id, &raw); err != nil {
			return nil, err
		}
		var progress browserProgress
		if err := json.Unmarshal(raw, &progress); err != nil {
			continue
		}
		result[id] = progress
	}
	return result, rows.Err()
}

func (db *Store) book(ctx context.Context, id string) (Book, error) {
	book, _, err := db.bookRecord(ctx, id)
	return book, err
}

func (db *Store) bookRecord(ctx context.Context, id string) (Book, ShelfRecord, error) {
	var shelfJSON, catalogueJSON sql.NullString
	err := db.QueryRowContext(ctx, `SELECT (SELECT record FROM shelf WHERE id=?),
		(SELECT book FROM catalogue WHERE id=?)`, id, id).Scan(&shelfJSON, &catalogueJSON)
	var shelf ShelfRecord
	if err != nil {
		return Book{}, shelf, err
	}
	var cached Book
	hasCached := false
	if catalogueJSON.Valid {
		if err := json.Unmarshal([]byte(catalogueJSON.String), &cached); err == nil && cached.id() == id {
			hasCached = true
		}
	}
	if shelfJSON.Valid {
		if err := json.Unmarshal([]byte(shelfJSON.String), &shelf); err != nil {
			return Book{}, shelf, err
		}
		if shelf.Book != nil && !shelf.Deleted {
			book := *shelf.Book
			if hasCached {
				if book.TocURL == "" {
					book.TocURL = cached.TocURL
				}
				if book.CoverURL == "" {
					book.CoverURL = cached.CoverURL
				}
				if book.Intro == "" {
					book.Intro = cached.Intro
				}
				if book.Kind == "" {
					book.Kind = cached.Kind
				}
				if book.OriginName == "" {
					book.OriginName = cached.OriginName
				}
			}
			return book, shelf, nil
		}
	}
	if !catalogueJSON.Valid {
		return Book{}, shelf, errMissing
	}
	var book Book
	err = json.Unmarshal([]byte(catalogueJSON.String), &book)
	if err == nil && book.id() != id {
		err = fmt.Errorf("catalogue identity mismatch")
	}
	return book, shelf, err
}
