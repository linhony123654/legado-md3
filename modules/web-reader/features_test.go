package main

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"golang.org/x/text/encoding/simplifiedchinese"
)

func TestRuleEngineChainedJSChildrenFirstMatchAndGBKSearch(t *testing.T) {
	gbkBytes, _ := simplifiedchinese.GB18030.NewEncoder().Bytes([]byte("剑来"))
	gbkPage, _ := simplifiedchinese.GB18030.NewEncoder().Bytes([]byte(`<div class="list"><div class="2col"><a href="/b1"><span>剑来</span><b>烽火</b></a></div></div>`))
	var gotRawQuery, gotHeader string
	site := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/gbk":
			gotRawQuery = r.URL.RawQuery
			gotHeader = r.Header.Get("X-Dyn")
			w.Write(gbkPage)
		case "/explore":
			fmt.Fprint(w, `<ul><li><a href="/e1">发现书籍</a></li></ul>`)
		default:
			http.NotFound(w, r)
		}
	}))
	defer site.Close()

	engine := newEngine(site.Client().Transport)
	src := Source{
		URL:        site.URL,
		Name:       "GBK源",
		Header:     `@js: JSON.stringify({"X-Dyn": java.md5Encode16("ok")})`,
		SearchURL:  `/gbk?q={{key}}&p={{page}},{"charset":"gbk"}`,
		ExploreURL: "热门::/explore?p={{page}}",
		Search: SearchRules{
			BookList: "class.list@children",
			Name:     "tag.span@text\n@js: result + '-JS'",
			Author:   "tag.b@text",
			BookURL:  "tag.a@href",
		},
		Explore: SearchRules{
			BookList: "@css:ul li a",
			Name:     "text",
			BookURL:  "href",
		},
	}

	ctx := context.Background()
	books, err := engine.searchPage(ctx, src, "剑来", 2)
	if err != nil || len(books) != 1 {
		t.Fatalf("gbk search: %+v %v", books, err)
	}
	if !strings.Contains(gotRawQuery, "p=2") || !strings.Contains(strings.ToUpper(gotRawQuery), fmt.Sprintf("%%%02X%%%02X", gbkBytes[0], gbkBytes[1])) {
		t.Fatalf("expected GBK query encoding, got %q", gotRawQuery)
	}
	if len(gotHeader) != 16 {
		t.Fatalf("expected dynamic md5Encode16 header, got %q", gotHeader)
	}
	if books[0].Name != "剑来-JS" || books[0].Author != "烽火" {
		t.Fatalf("chained JS or children selector failed: %+v", books[0])
	}

	// Test ### first-match-only replacement.
	scope := &ruleScope{ctx: ctx, engine: engine, source: src}
	val, err := scope.string("foo bar foo", "##foo##baz###")
	if err != nil || val != "baz bar foo" {
		t.Fatalf("first-match replacement: %q %v", val, err)
	}

	// Test explore kinds & explore list.
	kinds, err := engine.exploreKinds(ctx, src)
	if err != nil || len(kinds) != 1 || kinds[0].Title != "热门" {
		t.Fatalf("exploreKinds: %+v %v", kinds, err)
	}
	explored, err := engine.explore(ctx, src, kinds[0].URL, 1)
	if err != nil || len(explored) != 1 || explored[0].Name != "发现书籍" {
		t.Fatalf("explore: %+v %v", explored, err)
	}
}

func TestChapterInlineImagesPreserveAndroidOffsets(t *testing.T) {
	ch := semanticChapterWithBase("第一章", `<p>前文</p><p><img data-src="/pic/1.jpg"></p><p>后文</p>`, "https://books.test/c1")
	if len(ch.Paragraphs) != 3 {
		t.Fatalf("expected 3 paragraphs: %+v", ch.Paragraphs)
	}
	if !strings.Contains(ch.Paragraphs[1].HTML, `/api/v1/image?path=https%3A%2F%2Fbooks.test%2Fpic%2F1.jpg`) {
		t.Fatalf("missing proxied image tag: %q", ch.Paragraphs[1].HTML)
	}
	// Paragraph 0: "　　前文" (4 chars + 1 sep = 5), Paragraph 1: "\uFFFC" (1 char + 1 sep = 2 -> end 7).
	if ch.Paragraphs[0].End != 5 || ch.Paragraphs[1].Start != 5 || ch.Paragraphs[1].End != 7 {
		t.Fatalf("image paragraph offsets broke Android parity: %+v", ch.Paragraphs)
	}
}

func TestProgressOverwriteClearHistoryAndSourceManagement(t *testing.T) {
	srv, handler, token := newTestSyncServer(t)
	objects := &fakeObjects{items: map[string][]byte{}, tag: `"v1"`}
	srv.progress = objects
	ctx := context.Background()

	// Partial source import: 1 valid + 1 invalid succeeds partially instead of failing whole batch.
	rawSources := `[
		{"bookSourceUrl":"https://good.test","bookSourceName":"好源","ruleToc":{"chapterList":"li a","chapterName":"text","chapterUrl":"href"}},
		{"bookSourceUrl":"not-a-url","bookSourceName":"坏源"}
	]`
	impReq := httptest.NewRequest(http.MethodPost, "/api/v1/saveBookSources", strings.NewReader(rawSources))
	impReq.Header.Set("Authorization", "Bearer "+token)
	impRec := httptest.NewRecorder()
	handler.ServeHTTP(impRec, impReq)
	var impResp struct {
		IsSuccess bool               `json:"isSuccess"`
		Data      SourceImportReport `json:"data"`
	}
	if err := json.Unmarshal(impRec.Body.Bytes(), &impResp); err != nil || !impResp.IsSuccess ||
		impResp.Data.Imported != 1 || impResp.Data.Skipped != 1 {
		t.Fatalf("partial source import: %s", impRec.Body.String())
	}

	// Toggle & delete source.
	togReq := httptest.NewRequest(http.MethodPost, "/api/v1/bookSource/toggle", strings.NewReader(`{"id":"https://good.test","enabled":false}`))
	togReq.Header.Set("Authorization", "Bearer "+token)
	togRec := httptest.NewRecorder()
	handler.ServeHTTP(togRec, togReq)
	if src, err := srv.db.source(ctx, "https://good.test"); err != nil || src.Enabled == nil || *src.Enabled {
		t.Fatalf("toggle source failed: %+v %v", src, err)
	}

	delReq := httptest.NewRequest(http.MethodDelete, "/api/v1/bookSource?id=https://good.test", nil)
	delReq.Header.Set("Authorization", "Bearer "+token)
	delRec := httptest.NewRecorder()
	handler.ServeHTTP(delRec, delReq)
	if _, err := srv.db.source(ctx, "https://good.test"); err != errMissing {
		t.Fatalf("expected source deleted, got err=%v", err)
	}

	// Cloud progress overwrite backward + clearHistory.
	book := Book{Origin: "https://src.test", BookURL: "https://src.test/b1", Name: "Book", Author: "Auth"}
	chapters := []Chapter{
		{Index: 0, Title: "第一章", URL: "https://src.test/c0"},
		{Index: 1, Title: "第二章", URL: "https://src.test/c1"},
		{Index: 2, Title: "第三章", URL: "https://src.test/c2"},
	}
	if _, err := commitProgress(ctx, objects, book, Checkpoint{
		Progress: Progress{Name: book.Name, Author: book.Author, Index: 2, Title: "第三章"},
		SyncedAt: 1000,
	}, chapters); err != nil {
		t.Fatal(err)
	}
	overwritten, err := commitProgressOverwrite(ctx, objects, book, Checkpoint{
		Progress: Progress{Name: book.Name, Author: book.Author, Index: 0, Title: "第一章"},
		SyncedAt: 2000,
	}, chapters)
	if err != nil || overwritten.Progress.Index != 0 || overwritten.Generation == "" {
		t.Fatalf("overwrite progress failed: %+v %v", overwritten, err)
	}
	doc, _, err := loadProgress(ctx, objects, book)
	if err != nil || len(doc.Previous) != 1 {
		t.Fatalf("expected previous history preserved: %+v %v", doc, err)
	}
	if _, err := clearProgressHistory(ctx, objects, book); err != nil {
		t.Fatal(err)
	}
	doc, _, err = loadProgress(ctx, objects, book)
	if err != nil || len(doc.Previous) != 0 || doc.Latest.Progress.Index != 0 {
		t.Fatalf("clear history failed: %+v %v", doc, err)
	}

	// ReadConfig persistence.
	cfgReq := httptest.NewRequest(http.MethodPost, "/api/v1/readConfig", strings.NewReader(`{"theme":6,"fontSize":20}`))
	cfgReq.Header.Set("Authorization", "Bearer "+token)
	cfgRec := httptest.NewRecorder()
	handler.ServeHTTP(cfgRec, cfgReq)
	getCfgReq := httptest.NewRequest(http.MethodGet, "/api/v1/readConfig", nil)
	getCfgReq.Header.Set("Authorization", "Bearer "+token)
	getCfgRec := httptest.NewRecorder()
	handler.ServeHTTP(getCfgRec, getCfgReq)
	if !strings.Contains(getCfgRec.Body.String(), `"fontSize":20`) {
		t.Fatalf("readConfig roundtrip failed: %s", getCfgRec.Body.String())
	}
}

func TestWebDavObjectStoreRoundTripWithWeakEtagCompat(t *testing.T) {
	files := map[string][]byte{}
	dav := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.Method {
		case "MKCOL":
			w.WriteHeader(http.StatusCreated)
		case http.MethodGet:
			data, ok := files[r.URL.Path]
			if !ok {
				http.NotFound(w, r)
				return
			}
			w.Header().Set("ETag", `W/"weak-1"`)
			w.Write(data)
		case http.MethodPut:
			if r.Header.Get("If-None-Match") != "" {
				w.WriteHeader(http.StatusNotImplemented)
				return
			}
			body, _ := io.ReadAll(r.Body)
			files[r.URL.Path] = bytes.Clone(body)
			w.WriteHeader(http.StatusCreated)
		default:
			w.WriteHeader(http.StatusMethodNotAllowed)
		}
	}))
	defer dav.Close()

	store := newWebDavObjects(webdavConfig{URL: dav.URL, Username: "u", AllowWeakEtag: true}, "p")
	ctx := context.Background()
	if err := store.put(ctx, "bookProgressHistory/a.json", []byte(`{"version":1}`), ""); err != nil {
		t.Fatalf("webdav put with weak compat failed: %v", err)
	}
	data, tag, err := readObject(ctx, store, "bookProgressHistory/a.json", 1024)
	if err != nil || string(data) != `{"version":1}` || tag != `"weak-compat"` {
		t.Fatalf("webdav read: %q %q %v", data, tag, err)
	}
}
