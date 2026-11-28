package main

import (
	"context"
	"fmt"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestImportedSourceSearchDetailsChaptersAndContent(t *testing.T) {
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/search":
			if r.URL.Query().Get("q") != "雨 夜" {
				t.Error("search key was not encoded")
			}
			w.Header().Set("Content-Type", "application/json")
			fmt.Fprint(w, `{"results":[{"name":"雨夜","author":"作者","url":"/book"}]}`)
		case "/book":
			fmt.Fprint(w, `<h1>雨夜</h1><p id="intro">山间的故事。</p><a id="toc" href="/toc">目录</a>`)
		case "/toc":
			fmt.Fprint(w, `<ul><li><a href="/c1">第一章</a></li></ul><a id="next" href="/toc2">下一页</a>`)
		case "/toc2":
			fmt.Fprint(w, `<ul><li><a href="/c2">第二章</a></li></ul>`)
		case "/c2":
			fmt.Fprint(w, `<article><p>又见🌧️。</p><p><b>下一段</b></p><script>spill()</script></article>`)
		default:
			http.NotFound(w, r)
		}
	}))
	defer site.Close()

	engine := newEngine(site.Client().Transport)
	src := Source{
		URL: site.URL, Name: "Fixture",
		SearchURL: `@js: baseUrl + "/search?q=" + encodeURIComponent(key)`,
		Search:    SearchRules{BookList: "$.results[*]", Name: "$.name", Author: "$.author", BookURL: "$.url"},
		Info:      InfoRules{Name: "//h1/text()", Intro: "@css:#intro@text", TocURL: "id.toc@href"},
		TOC:       TOCRules{ChapterList: "@css:li a", ChapterName: "text", ChapterURL: "href", NextTocURL: "@css:#next@href"},
		Content:   ContentRules{Content: "@css:article@html##又见##再见"},
	}
	ctx := context.Background()
	found, err := engine.search(ctx, src, "雨 夜")
	if err != nil || len(found) != 1 || found[0].BookURL != site.URL+"/book" {
		t.Fatalf("search: %+v %v", found, err)
	}
	book, err := engine.details(ctx, src, found[0])
	if err != nil || book.Intro != "山间的故事。" || book.TocURL != site.URL+"/toc" {
		t.Fatalf("details: %+v %v", book, err)
	}
	chapters, err := engine.chapters(ctx, src, book)
	if err != nil || len(chapters) != 2 || chapters[1].Index != 1 || chapters[1].URL != site.URL+"/c2" {
		t.Fatalf("catalogue: %+v %v", chapters, err)
	}
	body, err := engine.content(ctx, src, chapters[1], "")
	if err != nil {
		t.Fatal(err)
	}
	result := semanticChapter(chapters[1].Title, body)
	if len(result.Paragraphs) != 2 || result.Paragraphs[0].HTML != "　　再见🌧️。" ||
		result.Paragraphs[0].End != 9 || result.Paragraphs[1].Start != 9 {
		t.Fatalf("content and UTF-16 positions: %+v", result)
	}
}
