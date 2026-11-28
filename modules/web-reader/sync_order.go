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
	"slices"
	"strings"
)

const maxBookOrderSize = 12000

type ShelfBookOrder struct {
	Revision string   `json:"revision"`
	Arranged bool     `json:"arranged"`
	Books    []string `json:"books"`
}

func computeBookOrderRevision(seq int64, arranged bool, books []string) string {
	h := sha256.New()
	fmt.Fprintf(h, "order-v1:%d:%t:", seq, arranged)
	for _, id := range books {
		h.Write([]byte(id))
		h.Write([]byte{0})
	}
	return hex.EncodeToString(h.Sum(nil))
}

func activeShelfBookIDs(records []ShelfRecord) []string {
	ids := make([]string, 0, len(records))
	for _, rec := range records {
		if !rec.Deleted && rec.Book != nil {
			ids = append(ids, rec.ID)
		}
	}
	slices.Sort(ids)
	return ids
}

func reconcileBookOrder(stored []string, active []string) []string {
	activeSet := make(map[string]bool, len(active))
	for _, id := range active {
		activeSet[id] = true
	}
	seen := make(map[string]bool, len(active))
	result := make([]string, 0, len(active))
	for _, id := range stored {
		if activeSet[id] && !seen[id] {
			seen[id] = true
			result = append(result, id)
		}
	}
	for _, id := range active {
		if !seen[id] {
			seen[id] = true
			result = append(result, id)
		}
	}
	return result
}

// applyBookOrderSlice replaces the slots occupied by proposed books while leaving every other book in place.
func applyBookOrderSlice(current []string, proposed []string) []string {
	present := make(map[string]bool, len(current))
	for _, id := range current {
		present[id] = true
	}
	selected := make([]string, 0, len(proposed))
	selectedSet := make(map[string]bool, len(proposed))
	for _, id := range proposed {
		if present[id] && !selectedSet[id] {
			selectedSet[id] = true
			selected = append(selected, id)
		}
	}
	if len(selected) == 0 {
		return slices.Clone(current)
	}
	updated := make([]string, len(current))
	cursor := 0
	for i, id := range current {
		if selectedSet[id] {
			updated[i] = selected[cursor]
			cursor++
		} else {
			updated[i] = id
		}
	}
	return updated
}

func readBookOrderTx(ctx context.Context, tx *sql.Tx, active []string) (ShelfBookOrder, int64, error) {
	var rawBooks string
	var arrangedInt int
	var seq int64
	err := tx.QueryRowContext(ctx, "SELECT seq, arranged, books FROM shelf_order WHERE id=1").Scan(&seq, &arrangedInt, &rawBooks)
	if errors.Is(err, sql.ErrNoRows) {
		books := reconcileBookOrder(nil, active)
		return ShelfBookOrder{
			Revision: computeBookOrderRevision(0, false, books),
			Arranged: false,
			Books:    books,
		}, 0, nil
	}
	if err != nil {
		return ShelfBookOrder{}, 0, err
	}
	var stored []string
	if err := json.Unmarshal([]byte(rawBooks), &stored); err != nil {
		stored = nil
	}
	arranged := arrangedInt != 0
	books := reconcileBookOrder(stored, active)
	return ShelfBookOrder{
		Revision: computeBookOrderRevision(seq, arranged, books),
		Arranged: arranged,
		Books:    books,
	}, seq, nil
}

func (db *Store) readBookOrder(ctx context.Context, active []string) (ShelfBookOrder, error) {
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return ShelfBookOrder{}, err
	}
	defer tx.Rollback()
	order, _, err := readBookOrderTx(ctx, tx, active)
	return order, err
}

func (db *Store) updateBookOrder(ctx context.Context, expectedRevision string, proposed []string) (ShelfBookOrder, bool, error) {
	if len(proposed) > maxBookOrderSize {
		return ShelfBookOrder{}, false, errInvalid
	}
	seen := make(map[string]bool, len(proposed))
	for _, id := range proposed {
		if !recordID.MatchString(id) || seen[id] {
			return ShelfBookOrder{}, false, errInvalid
		}
		seen[id] = true
	}
	tx, err := db.BeginTx(ctx, nil)
	if err != nil {
		return ShelfBookOrder{}, false, err
	}
	defer tx.Rollback()
	snapshot, err := readShelf(ctx, tx)
	if err != nil {
		return ShelfBookOrder{}, false, err
	}
	active := activeShelfBookIDs(snapshot.Records)
	current, seq, err := readBookOrderTx(ctx, tx, active)
	if err != nil {
		return ShelfBookOrder{}, false, err
	}
	if expectedRevision == "" || expectedRevision != current.Revision {
		return current, true, nil
	}
	nextBooks := applyBookOrderSlice(current.Books, proposed)
	nextSeq := seq + 1
	nextRevision := computeBookOrderRevision(nextSeq, true, nextBooks)
	rawBooks, err := json.Marshal(nextBooks)
	if err != nil {
		return ShelfBookOrder{}, false, err
	}
	if _, err := tx.ExecContext(ctx, `INSERT INTO shelf_order(id,seq,revision,arranged,books) VALUES(1,?,?,1,?)
		ON CONFLICT(id) DO UPDATE SET seq=excluded.seq,revision=excluded.revision,arranged=excluded.arranged,books=excluded.books`,
		nextSeq, nextRevision, string(rawBooks)); err != nil {
		return ShelfBookOrder{}, false, err
	}
	if err := tx.Commit(); err != nil {
		return ShelfBookOrder{}, false, err
	}
	return ShelfBookOrder{Revision: nextRevision, Arranged: true, Books: nextBooks}, false, nil
}

func (s *ReaderServer) shelfOrder(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Books []string `json:"books"`
	}
	if parseBody(w, r, &body, 2<<20) != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_order"})
		return
	}
	expected := strings.Trim(strings.TrimSpace(r.Header.Get("If-Match")), "\"")
	order, conflict, err := s.db.updateBookOrder(r.Context(), expected, body.Books)
	if err != nil {
		status := http.StatusInternalServerError
		if errors.Is(err, errInvalid) {
			status = http.StatusBadRequest
		}
		writeJSON(w, status, map[string]string{"error": "shelf_order_failed"})
		return
	}
	if conflict {
		writeJSON(w, http.StatusConflict, order)
		return
	}
	writeJSON(w, http.StatusOK, order)
}
