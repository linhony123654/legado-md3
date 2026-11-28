package main

import (
	"archive/zip"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"testing"
)

func TestCloudCachedChapterRequiresMatchingSourceAndChapter(t *testing.T) {
	book := Book{Origin: "https://example.org", BookURL: "https://example.org/book", Name: "缓存小说"}
	chapter := Chapter{Index: 0, Title: "第一章", URL: "/chapter1", BaseURL: book.BookURL, Cached: true}
	entry := cacheEntry{Book: book, ZIPFileName: "archive.zip", Mode: "BOOK"}
	index, _ := json.Marshal(cacheIndex{Version: 1, Items: []cacheEntry{entry}})
	manifest, _ := json.Marshal(cacheManifest{Book: book, Version: 1, Chapters: []Chapter{chapter}})
	var buffer bytes.Buffer
	archive := zip.NewWriter(&buffer)
	expected := "山间的第一封来信。"
	file, err := archive.Create("cache_manifest.json")
	if err != nil {
		t.Fatal(err)
	}
	if _, err := file.Write(manifest); err != nil {
		t.Fatal(err)
	}
	file, err = archive.Create(fmt.Sprintf("00000-%s.nb", md5Middle(chapter.Title)))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := file.Write([]byte(expected)); err != nil {
		t.Fatal(err)
	}
	if err := archive.Close(); err != nil {
		t.Fatal(err)
	}
	objects := &fakeObjects{items: map[string][]byte{"books/cache_index.json": index, "books/archive.zip": buffer.Bytes()}}
	cache := &chapterCache{store: objects, folder: t.TempDir()}
	ctx := context.Background()
	found, err := cache.find(ctx, book)
	if err != nil {
		t.Fatal(err)
	}
	body, err := cache.body(ctx, found, chapter)
	if err != nil || body != expected {
		t.Fatalf("body: %q, %v", body, err)
	}
	chapter.Title = "第二章"
	if _, err := cache.body(ctx, found, chapter); !errors.Is(err, errMissing) {
		t.Fatal(err)
	}
	book.Origin = "https://elsewhere.example.org"
	if _, err := cache.find(ctx, book); !errors.Is(err, errMissing) {
		t.Fatal(err)
	}
}
