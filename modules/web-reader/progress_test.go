package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"strings"
	"testing"
)

type fakeObjects struct {
	items          map[string][]byte
	tag            string
	competingWrite func()
}

func (f *fakeObjects) open(_ context.Context, key string) (io.ReadCloser, string, error) {
	body, ok := f.items[key]
	if !ok {
		return nil, "", errMissing
	}
	return io.NopCloser(bytes.NewReader(body)), f.tag, nil
}

func (f *fakeObjects) put(_ context.Context, key string, body []byte, tag string) error {
	if f.competingWrite != nil {
		f.competingWrite()
		f.competingWrite = nil
	}
	if _, ok := f.items[key]; ok && (tag == "" || tag != f.tag) {
		return errPrecondition
	}
	f.items[key] = bytes.Clone(body)
	f.tag = `"new"`
	return nil
}

func TestCloudProgressKeepsNewerAndroidWriteAfterRetry(t *testing.T) {
	book := Book{Origin: "fixture", Name: "🌧", Author: "作者"}
	checkpoint := func(index int, generation string) Checkpoint {
		return Checkpoint{Progress: Progress{Name: book.Name, Author: book.Author,
			Index: index, Title: fmt.Sprint(index)}, Generation: generation}
	}
	key := progressKey(book)
	if !strings.HasPrefix(key, "bookProgressHistory/") {
		t.Fatal(key)
	}
	f := &fakeObjects{items: map[string][]byte{}, tag: `"old"`}
	set := func(value Checkpoint) {
		// Android's archive omits version when its default applies.
		f.items[key], _ = json.Marshal(map[string]any{"latest": value})
	}
	set(checkpoint(1, "before"))
	f.competingWrite = func() { set(checkpoint(8, "after")); f.tag = `"competing"` }
	chapters := make([]Chapter, 9)
	for i := range chapters {
		chapters[i] = Chapter{Index: i, Title: fmt.Sprint(i)}
	}
	latest, err := commitProgress(context.Background(), f, book, checkpoint(7, "before"), chapters)
	if err != nil || latest == nil || latest.Generation != "after" || latest.Progress.Index != 8 {
		t.Fatalf("retry should keep Android overwrite: %+v %v", latest, err)
	}
	latest, err = commitProgress(context.Background(), f, book, checkpoint(2, "after"), chapters)
	if err != nil || latest == nil || latest.Progress.Index != 8 {
		t.Fatalf("a stale position must stay behind: %+v %v", latest, err)
	}
}

func TestCloudProgressCoalescesSameDeviceSequentialReadingAndRetainsSnapshots(t *testing.T) {
	book := Book{Origin: "fixture", Name: "Sequential", Author: "Author"}
	chapters := make([]Chapter, 12)
	for i := range chapters {
		chapters[i] = Chapter{Index: i, Title: fmt.Sprintf("Chapter %d", i)}
	}
	checkpoint := func(index, offset int, syncedAt int64, device, generation string) Checkpoint {
		return Checkpoint{
			Progress: Progress{
				Name:   book.Name,
				Author: book.Author,
				Index:  index,
				Offset: offset,
				Time:   syncedAt,
				Title:  chapters[index].Title,
			},
			SyncedAt:   syncedAt,
			DeviceName: device,
			Generation: generation,
		}
	}
	f := &fakeObjects{items: map[string][]byte{}}

	for _, step := range []struct {
		index, offset int
		syncedAt      int64
	}{
		{1, 10, 1000},
		{1, 100, 2000},
		{2, 20, 3000},
		{4, 30, 4000},
	} {
		if _, err := commitProgress(context.Background(), f, book, checkpoint(step.index, step.offset, step.syncedAt, "Web", ""), chapters); err != nil {
			t.Fatalf("commit sequential step %+v: %v", step, err)
		}
	}

	doc, _, err := loadProgress(context.Background(), f, book)
	if err != nil {
		t.Fatalf("loadProgress after sequential steps: %v", err)
	}
	if doc.Latest == nil || doc.Latest.Progress.Index != 4 || len(doc.Previous) != 0 {
		t.Fatalf("expected single head at chapter 4 with empty history, got latest=%+v previous=%+v", doc.Latest, doc.Previous)
	}

	if _, err := commitProgress(context.Background(), f, book, checkpoint(9, 0, 5000, "Web", ""), chapters); err != nil {
		t.Fatalf("commit large jump: %v", err)
	}
	if _, err := commitProgress(context.Background(), f, book, checkpoint(10, 0, 6000, "Android", ""), chapters); err != nil {
		t.Fatalf("commit device switch: %v", err)
	}
	if _, err := commitProgressOverwrite(context.Background(), f, book, checkpoint(3, 0, 7000, "Android", "g1"), chapters); err != nil {
		t.Fatalf("commit overwrite: %v", err)
	}

	doc, _, err = loadProgress(context.Background(), f, book)
	if err != nil {
		t.Fatalf("loadProgress after retained snapshots: %v", err)
	}
	if doc.Latest == nil || doc.Latest.Progress.Index != 3 {
		t.Fatalf("expected latest at chapter 3, got %+v", doc.Latest)
	}
	var gotPrev []int
	for _, item := range doc.Previous {
		gotPrev = append(gotPrev, item.Progress.Index)
	}
	wantPrev := []int{10, 9, 4}
	if len(gotPrev) != len(wantPrev) {
		t.Fatalf("previous chapters = %v, want %v", gotPrev, wantPrev)
	}
	for i := range wantPrev {
		if gotPrev[i] != wantPrev[i] {
			t.Fatalf("previous chapters = %v, want %v", gotPrev, wantPrev)
		}
	}
}
