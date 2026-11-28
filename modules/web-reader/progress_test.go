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
