package main

import (
	"context"
	"path/filepath"
	"slices"
	"testing"
)

func TestShelfMergesIndependentEditsAndRejectsStaleResurrection(t *testing.T) {
	ctx := context.Background()
	dbFile := filepath.Join(t.TempDir(), "reader.db")
	db, err := openStore(dbFile)
	if err != nil {
		t.Fatal(err)
	}
	book := Book{Origin: "fixture", BookURL: "https://example.org/one", Name: "One"}
	other := Book{Origin: "fixture", BookURL: "https://example.org/two", Name: "Two"}
	first, err := db.syncShelf(ctx, []ShelfRecord{{ID: book.id(), Book: &book}})
	if err != nil || len(first.Records) != 1 || first.Records[0].Revision <= 0 {
		t.Fatalf("initial upload: %+v %v", first, err)
	}
	rev := first.Records[0].Revision
	group := Group{Name: "在读"}
	next, err := db.syncShelf(ctx, []ShelfRecord{
		{ID: "group-1", Group: &group},
		{ID: other.id(), Book: &other},
		{ID: book.id(), Revision: rev, Deleted: true},
	})
	if err != nil || len(next.Records) != 3 || len(next.Conflicts) != 0 {
		t.Fatalf("merge: %+v %v", next, err)
	}
	if err := db.Close(); err != nil {
		t.Fatal(err)
	}
	db, err = openStore(dbFile)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	book.Groups = []string{"group-1"}
	retry, err := db.syncShelf(ctx, []ShelfRecord{
		{ID: book.id(), Revision: rev, Book: &book},
		{ID: other.id(), Book: &other}, // acknowledgment could have been lost
	})
	if err != nil || !slices.Equal(retry.Conflicts, []string{book.id()}) || retry.Revision != next.Revision {
		t.Fatalf("stale edit plus retry: %+v %v", retry, err)
	}
	for _, record := range retry.Records {
		if record.ID == book.id() && (!record.Deleted || record.Book != nil) {
			t.Fatal("stale upload restored a deleted book")
		}
	}
}
