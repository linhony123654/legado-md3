package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
	"time"
)

func TestTOCCacheEvictsOldBooksAndHonorsExplicitRefresh(t *testing.T) {
	var calls atomic.Int32
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		fmt.Fprintf(w, "<li><a href='/body'>Chapter %d</a></li>", calls.Add(1))
	}))
	defer site.Close()
	s := progressFixture(t, nil)
	s.engine = newEngine(site.Client().Transport)
	source := Source{URL: site.URL, Name: "TOC fixture", TOC: TOCRules{ChapterList: "@css:li a", ChapterName: "text", ChapterURL: "href"}}
	raw, _ := json.Marshal([]Source{source})
	if _, err := parseSources(t.Context(), s.db, raw); err != nil {
		t.Fatal(err)
	}
	bookAt := func(i int) Book {
		return Book{BookURL: fmt.Sprintf("%s/%d", site.URL, i), Origin: site.URL, TocURL: site.URL + "/toc", Name: "fixture"}
	}
	read := func(index int, refresh bool) string {
		t.Helper()
		toc, err := s.readTOC(t.Context(), bookAt(index), refresh)
		if err != nil || len(toc) != 1 {
			t.Fatalf("read: %+v, %v", toc, err)
		}
		return toc[0].Title
	}
	first := read(0, false)
	if cached := read(0, false); cached != first {
		t.Fatal("fresh TOC fetched twice")
	}
	fresh := read(0, true)
	if fresh == first || read(0, false) != fresh {
		t.Fatal("refresh did not replace cached TOC")
	}
	for i := 1; i <= 64; i++ {
		read(i, false)
	}
	if read(0, false) == fresh {
		t.Fatal("old TOC was retained after opening 64 distinct books")
	}
}

func TestTOCCacheBoundsBytesExpiresAndRejectsLateRefreshes(t *testing.T) {
	var c tocCache
	now := time.Now()
	shared := strings.Repeat("x", 1<<20)
	heavy := make([]Chapter, 17)
	for i := range heavy {
		heavy[i] = Chapter{BaseURL: shared}
	}
	c.store("first", recentTOC{heavy, now}, now)
	c.store("second", recentTOC{heavy, now}, now)
	if _, ok := c.load("first", now); ok {
		t.Fatal("byte budget did not evict the older catalogue")
	}
	if _, ok := c.load("second", now.Add(time.Minute-time.Nanosecond)); !ok {
		t.Fatal("fresh catalogue expired early")
	}
	if _, ok := c.load("second", now.Add(time.Minute)); ok {
		t.Fatal("old catalogue survived TTL")
	}
	c.store("book", recentTOC{[]Chapter{{Title: "New"}}, now}, now)
	c.store("book", recentTOC{[]Chapter{{Title: "Stale"}}, now.Add(-time.Second)}, now.Add(time.Second))
	if got, ok := c.load("book", now.Add(time.Second)); !ok || got.chapters[0].Title != "New" {
		t.Fatal("older in-flight response replaced a refresh")
	}
	oversize := append(append([]Chapter(nil), heavy...), heavy...)
	c.store("book", recentTOC{oversize, now.Add(time.Second)}, now.Add(time.Second))
	c.store("book", recentTOC{[]Chapter{{Title: "Stale"}}, now}, now.Add(2*time.Second))
	if _, ok := c.load("book", now.Add(2*time.Second)); ok || c.bytes > maxTOCBytes {
		t.Fatal("oversized refresh or late response remained in cache")
	}
}
