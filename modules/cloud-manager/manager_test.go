package main

import (
	"bytes"
	"crypto/md5"
	"encoding/json"
	"encoding/xml"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"sort"
	"strings"
	"sync"
	"testing"
	"time"
)

const fixtureToken = "cloud-manager-fixture-token-74230958"

func TestCloudFileLifecycle(t *testing.T) {
	fixture := &fixtureS3{objects: map[string][]byte{
		"legado/books/卷一/A + %?.txt":   []byte("chapter one"),
		"legado/books/卷一/occupied.txt": []byte("keep"),
		"legado/fonts/other.ttf":       []byte("font"),
		"legado/backup.zip":            []byte("ignore"),
	}}
	server := testManager(t, fixture)
	client := server.Client()

	call := func(method, route, body string, headers map[string]string, status int) []byte {
		t.Helper()
		req, err := http.NewRequest(method, server.URL+api+route, strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Authorization", "Bearer "+fixtureToken)
		for key, value := range headers {
			req.Header.Set(key, value)
		}
		res, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		data, err := io.ReadAll(res.Body)
		if err != nil || res.StatusCode != status {
			t.Fatalf("%s %s: status %d, want %d, body %s, error %v", method, route, res.StatusCode, status, data, err)
		}
		return data
	}

	const root = "/libraries/books"
	folder := call("GET", root+"/objects", "", nil, 200)
	var listing page
	if err := json.Unmarshal(folder, &listing); err != nil || len(listing.Entries) != 1 ||
		listing.Entries[0].Path != "卷一" || !listing.Entries[0].Directory {
		t.Fatalf("invalid root listing: %s (%v)", folder, err)
	}
	folder = call("GET", root+"/objects?prefix="+url.QueryEscape("卷一"), "", nil, 200)
	if err := json.Unmarshal(folder, &listing); err != nil || len(listing.Entries) != 2 ||
		listing.Entries[0].Path != "卷一/A + %?.txt" {
		t.Fatalf("invalid subfolder listing: %s (%v)", folder, err)
	}
	entry := listing.Entries[0]
	fileRoute := func(path string) string { return root + "/file?path=" + url.QueryEscape(path) }
	if data := call("GET", fileRoute(entry.Path), "", nil, 200); string(data) != "chapter one" {
		t.Fatalf("unexpected download: %q", data)
	}
	call("GET", fileRoute("../backup.zip"), "", nil, 400)
	call("PUT", fileRoute(".legado-trash/example"), "bad", map[string]string{"If-None-Match": "*"}, 400)
	call("PUT", fileRoute(entry.Path), "bad", map[string]string{"If-None-Match": "*"}, 409)

	mutate := func(action string, req mutation, status int) []byte {
		t.Helper()
		body, _ := json.Marshal(req)
		return call("POST", root+"/"+action, string(body), map[string]string{"Content-Type": "application/json"}, status)
	}
	mutate("move", mutation{Path: entry.Path, Destination: "卷一/occupied.txt", ETag: entry.ETag}, 409)
	mutate("move", mutation{Path: entry.Path, Destination: "renamed.txt", ETag: "\"stale\""}, 409)
	mutate("move", mutation{Path: entry.Path, Destination: "a/新书.txt", ETag: entry.ETag}, 204)
	call("GET", fileRoute(entry.Path), "", nil, 404)
	if data := call("GET", fileRoute("a/新书.txt"), "", nil, 200); string(data) != "chapter one" {
		t.Fatalf("destination differs: %q", data)
	}

	call("PUT", fileRoute("a/新书.txt"), "new draft", map[string]string{"If-Match": entry.ETag}, 204)
	mutate("trash", mutation{Path: "a/新书.txt", ETag: entry.ETag}, 409)
	mutate("trash", mutation{Path: "a/新书.txt", ETag: fixtureTag([]byte("new draft"))}, 204)
	call("GET", fileRoute("a/新书.txt"), "", nil, 404)
	raw := call("GET", root+"/trash", "", nil, 200)
	if err := json.Unmarshal(raw, &listing); err != nil || len(listing.Entries) != 2 {
		t.Fatalf("trashing and replacing should preserve two versions: %s (%v)", raw, err)
	}
	var previous, current object
	for _, item := range listing.Entries {
		if item.Path != "a/新书.txt" || item.TrashID == "" {
			t.Fatalf("incorrect original path: %+v", item)
		}
		if item.ETag == entry.ETag {
			previous = item
		} else {
			current = item
		}
	}
	mutate("restore", mutation{TrashID: previous.TrashID, ETag: previous.ETag}, 204)
	mutate("restore", mutation{TrashID: current.TrashID, ETag: current.ETag}, 409)
	mutate("purge", mutation{TrashID: current.TrashID, ETag: current.ETag}, 204)
	call("PUT", fileRoute("new.txt"), "new", map[string]string{"If-None-Match": "*"}, 204)
	call("GET", fileRoute(previous.Path), "", nil, 200)
	fixture.mu.Lock()
	defer fixture.mu.Unlock()
	if string(fixture.objects["legado/books/a/新书.txt"]) != "chapter one" ||
		string(fixture.objects["legado/books/卷一/occupied.txt"]) != "keep" ||
		string(fixture.objects["legado/backup.zip"]) != "ignore" {
		t.Fatalf("file contents changed unexpectedly: %v", fixture.objects)
	}
}

func TestSlowUploadRechecksDestinationAfterStaging(t *testing.T) {
	fixture := &fixtureS3{objects: map[string][]byte{}}
	store := httptest.NewServer(fixture)
	defer store.Close()
	handler := fixtureManager(store.URL)
	upload := func(body io.Reader) <-chan int {
		result := make(chan int, 1)
		go func() {
			req := httptest.NewRequest(http.MethodPut, api+"/libraries/books/file?path=new.txt", body)
			req.Header.Set("Authorization", "Bearer "+fixtureToken)
			req.Header.Set("If-None-Match", "*")
			response := httptest.NewRecorder()
			handler.ServeHTTP(response, req)
			result <- response.Code
		}()
		return result
	}

	reader, writer := io.Pipe()
	slow := upload(reader)
	defer func() {
		writer.Close()
		reader.Close()
	}()
	if _, err := io.WriteString(writer, "slow"); err != nil {
		t.Fatal(err)
	}
	fast := upload(strings.NewReader("fast"))
	select {
	case status := <-fast:
		if status != http.StatusNoContent {
			t.Fatalf("second upload: %d", status)
		}
	case <-time.After(2 * time.Second):
		writer.CloseWithError(io.ErrClosedPipe)
		<-slow
		<-fast
		t.Fatal("another upload was blocked while receiving the first request body")
	}
	writer.Close()
	if status := <-slow; status != http.StatusConflict {
		t.Fatalf("slow upload should see the newly occupied destination: %d", status)
	}
	fixture.mu.Lock()
	defer fixture.mu.Unlock()
	if got := string(fixture.objects["legado/books/new.txt"]); got != "fast" {
		t.Fatalf("stored content: %q", got)
	}
}

func TestCopyFailureKeepsSource(t *testing.T) {
	for _, scenario := range []struct {
		name       string
		failedCopy bool
		failedDrop bool
		status     int
	}{
		{"embedded S3 copy error", true, false, 502},
		{"source deletion failed", false, true, 409},
	} {
		t.Run(scenario.name, func(t *testing.T) {
			data := []byte("original")
			fixture := &fixtureS3{
				objects:    map[string][]byte{"legado/books/original.txt": data},
				failedCopy: scenario.failedCopy, failedDrop: scenario.failedDrop,
			}
			server := testManager(t, fixture)
			body, _ := json.Marshal(mutation{Path: "original.txt", Destination: "copy.txt", ETag: fixtureTag(data)})
			req, _ := http.NewRequest("POST", server.URL+api+"/libraries/books/move", bytes.NewReader(body))
			req.Header.Set("Authorization", "Bearer "+fixtureToken)
			req.Header.Set("Content-Type", "application/json")
			res, err := server.Client().Do(req)
			if err != nil {
				t.Fatal(err)
			}
			defer res.Body.Close()
			raw, _ := io.ReadAll(res.Body)
			if res.StatusCode != scenario.status {
				t.Fatalf("status %d, want %d: %s", res.StatusCode, scenario.status, raw)
			}
			fixture.mu.Lock()
			defer fixture.mu.Unlock()
			if !bytes.Equal(fixture.objects["legado/books/original.txt"], data) {
				t.Fatal("the original was lost after an incomplete move")
			}
			if scenario.failedCopy && fixture.deletes != 0 {
				t.Fatal("delete was attempted after a failed copy")
			}
			if scenario.failedDrop && (!bytes.Equal(fixture.objects["legado/books/copy.txt"], data) ||
				!bytes.Contains(raw, []byte("copy_kept"))) {
				t.Fatal("the verified copy should be retained and reported")
			}
		})
	}
}

func TestBrowserSessionAndScope(t *testing.T) {
	server := testManager(t, &fixtureS3{objects: map[string][]byte{}})
	client := server.Client()
	client.Jar, _ = cookiejar.New(nil)
	perform := func(method, route, body, origin string, status int) *http.Response {
		t.Helper()
		req, _ := http.NewRequest(method, server.URL+api+route, strings.NewReader(body))
		if body != "" {
			req.Header.Set("Content-Type", "application/json")
		}
		if origin != "" {
			req.Header.Set("Origin", origin)
		}
		res, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		if res.StatusCode != status {
			t.Fatalf("%s %s: status %d, want %d", method, route, res.StatusCode, status)
		}
		return res
	}
	perform("GET", "/libraries", "", "", 401).Body.Close()
	perform("POST", "/session", `{"token":"incorrect"}`, "", 401).Body.Close()
	res := perform("POST", "/session", fmt.Sprintf(`{"token":%q}`, fixtureToken), server.URL, 204)
	res.Body.Close()
	cookies := res.Cookies()
	if len(cookies) != 1 || !cookies[0].HttpOnly || cookies[0].SameSite != http.SameSiteStrictMode ||
		strings.Contains(cookies[0].Value, fixtureToken) {
		t.Fatalf("unexpected browser session cookie")
	}
	res = perform("GET", "/libraries", "", "", 200)
	data, _ := io.ReadAll(res.Body)
	res.Body.Close()
	if bytes.Contains(data, []byte("legado/books")) {
		t.Fatal("configuration exposes S3 prefixes")
	}
	perform("GET", "/libraries/unlisted/objects", "", "", 404).Body.Close()
	perform("POST", "/libraries/books/trash", "{}", "https://other.example", 403).Body.Close()
	perform("DELETE", "/session", "", server.URL, 204).Body.Close()
	perform("GET", "/libraries", "", "", 401).Body.Close()
}

func TestCloudManagerMkdirBatchRangeSearchFolderAndEmptyTrash(t *testing.T) {
	fixture := &fixtureS3{objects: map[string][]byte{
		"legado/books/dir1/a.txt": []byte("0123456789"),
		"legado/books/dir1/b.txt": []byte("hello world"),
		"legado/fonts/demo.ttf":   []byte("font-bytes"),
	}}
	server := testManager(t, fixture)
	client := server.Client()
	doReq := func(method, route, body string, headers map[string]string) (*http.Response, []byte) {
		t.Helper()
		req, err := http.NewRequest(method, server.URL+api+route, strings.NewReader(body))
		if err != nil {
			t.Fatal(err)
		}
		req.Header.Set("Authorization", "Bearer "+fixtureToken)
		for k, v := range headers {
			req.Header.Set(k, v)
		}
		res, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		raw, _ := io.ReadAll(res.Body)
		return res, raw
	}

	// Range download returns 206 Partial Content.
	res, raw := doReq("GET", "/libraries/books/file?path=dir1/a.txt", "", map[string]string{"Range": "bytes=2-5"})
	if res.StatusCode != http.StatusPartialContent || string(raw) != "2345" || res.Header.Get("Content-Range") != "bytes 2-5/10" {
		t.Fatalf("range download: %d %q %q", res.StatusCode, raw, res.Header.Get("Content-Range"))
	}

	// Font preview returns font/ttf.
	res, raw = doReq("GET", "/libraries/fonts/file?path=demo.ttf&preview=font", "", nil)
	if res.StatusCode != http.StatusOK || res.Header.Get("Content-Type") != "font/ttf" || string(raw) != "font-bytes" {
		t.Fatalf("font preview: %d %q %q", res.StatusCode, res.Header.Get("Content-Type"), raw)
	}

	// Server-side recursive search.
	res, raw = doReq("GET", "/libraries/books/objects?q=b.txt", "", nil)
	var searchPage page
	if res.StatusCode != 200 || json.Unmarshal(raw, &searchPage) != nil || len(searchPage.Entries) != 1 || searchPage.Entries[0].Path != "dir1/b.txt" {
		t.Fatalf("server search: %d %s", res.StatusCode, raw)
	}

	// Mkdir creates folder placeholder.
	res, raw = doReq("POST", "/libraries/books/mkdir", `{"path":"fresh"}`, map[string]string{"Content-Type": "application/json"})
	if res.StatusCode != http.StatusNoContent {
		t.Fatalf("mkdir: %d %s", res.StatusCode, raw)
	}

	// Folder recursive move dir1 -> dir2.
	res, raw = doReq("POST", "/libraries/books/move", `{"path":"dir1","destination":"dir2","directory":true}`, map[string]string{"Content-Type": "application/json"})
	if res.StatusCode != http.StatusNoContent {
		t.Fatalf("folder move: %d %s", res.StatusCode, raw)
	}
	if _, raw = doReq("GET", "/libraries/books/file?path=dir2/a.txt", "", nil); string(raw) != "0123456789" {
		t.Fatalf("moved folder content missing: %q", raw)
	}

	// Batch trash two files.
	batchBody, _ := json.Marshal(map[string]any{
		"action": "trash",
		"items": []mutation{
			{Path: "dir2/a.txt", ETag: fixtureTag([]byte("0123456789"))},
			{Path: "dir2/b.txt", ETag: fixtureTag([]byte("hello world"))},
		},
	})
	res, raw = doReq("POST", "/libraries/books/batch", string(batchBody), map[string]string{"Content-Type": "application/json"})
	if res.StatusCode != 200 || !strings.Contains(string(raw), `"succeeded":2`) {
		t.Fatalf("batch trash: %d %s", res.StatusCode, raw)
	}

	// Empty trash removes both archived objects.
	res, raw = doReq("POST", "/libraries/books/trash/empty", "", nil)
	if res.StatusCode != 200 || !strings.Contains(string(raw), `"deleted":2`) {
		t.Fatalf("empty trash: %d %s", res.StatusCode, raw)
	}
	res, raw = doReq("GET", "/libraries/books/trash", "", nil)
	var trashPage page
	if res.StatusCode != 200 || json.Unmarshal(raw, &trashPage) != nil || len(trashPage.Entries) != 0 {
		t.Fatalf("trash not empty: %s", raw)
	}
}

func testManager(t *testing.T, fixture *fixtureS3) *httptest.Server {
	t.Helper()
	store := httptest.NewServer(fixture)
	t.Cleanup(store.Close)
	server := httptest.NewServer(fixtureManager(store.URL))
	t.Cleanup(server.Close)
	return server
}

func fixtureManager(endpoint string) http.Handler {
	libraries := []library{
		{"books", "网盘书库", "books", "legado/books/"},
		{"gallery", "我的图库", "images", "legado/images/"},
		{"fonts", "字体管理", "fonts", "legado/fonts/"},
	}
	store := newS3Store(config{Endpoint: endpoint, Bucket: "fixture", Region: "cn-east-1", PathStyle: true},
		"fixture-access", "fixture-secret", "")
	assets, _ := fs.Sub(webAssets, "web")
	return newManager(store, libraries, fixtureToken).handler(assets)
}

type fixtureS3 struct {
	mu         sync.Mutex
	objects    map[string][]byte
	failedCopy bool
	failedDrop bool
	deletes    int
}

func (s *fixtureS3) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if !strings.HasPrefix(r.Header.Get("Authorization"), "AWS4-HMAC-SHA256 ") {
		w.WriteHeader(http.StatusUnauthorized)
		return
	}
	if r.URL.Query().Get("list-type") == "2" {
		s.list(w, r.URL.Query())
		return
	}
	key := strings.TrimPrefix(r.URL.Path, "/fixture/")
	data, exists := s.objects[key]
	if (r.Method == "HEAD" || r.Method == "GET") && !exists {
		w.WriteHeader(404)
		return
	}
	if match := r.Header.Get("If-Match"); match != "" && (!exists || match != fixtureTag(data)) {
		w.WriteHeader(412)
		return
	}
	if r.Header.Get("If-None-Match") == "*" && exists {
		w.WriteHeader(412)
		return
	}
	switch r.Method {
	case "HEAD", "GET":
		w.Header().Set("ETag", fixtureTag(data))
		w.Header().Set("Last-Modified", fixtureTime.Format(http.TimeFormat))
		if r.Method == "GET" {
			if rng := r.Header.Get("Range"); strings.HasPrefix(rng, "bytes=") {
				var start, end int
				if _, err := fmt.Sscanf(strings.TrimPrefix(rng, "bytes="), "%d-%d", &start, &end); err == nil &&
					start >= 0 && end >= start && end < len(data) {
					slice := data[start : end+1]
					w.Header().Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", start, end, len(data)))
					w.Header().Set("Content-Length", fmt.Sprint(len(slice)))
					w.WriteHeader(http.StatusPartialContent)
					_, _ = w.Write(slice)
					return
				}
			}
			w.Header().Set("Content-Length", fmt.Sprint(len(data)))
			_, _ = w.Write(data)
		} else {
			w.Header().Set("Content-Length", fmt.Sprint(len(data)))
		}
	case "PUT":
		if source := r.Header.Get("X-Amz-Copy-Source"); source != "" {
			decoded, err := url.PathUnescape(source)
			from, found := s.objects[strings.TrimPrefix(decoded, "fixture/")]
			if err != nil || !found || r.Header.Get("X-Amz-Copy-Source-If-Match") != fixtureTag(from) {
				w.WriteHeader(412)
				return
			}
			if s.failedCopy {
				_, _ = io.WriteString(w, "<Error><Code>InternalError</Code></Error>")
				return
			}
			s.objects[key] = bytes.Clone(from)
			_, _ = fmt.Fprintf(w, "<CopyObjectResult><ETag>%s</ETag></CopyObjectResult>", fixtureTag(from))
		} else {
			content, err := io.ReadAll(r.Body)
			if err != nil {
				w.WriteHeader(400)
				return
			}
			s.objects[key] = content
			w.Header().Set("ETag", fixtureTag(content))
		}
	case "DELETE":
		s.deletes++
		if s.failedDrop {
			w.WriteHeader(503)
			return
		}
		delete(s.objects, key)
		w.WriteHeader(204)
	default:
		w.WriteHeader(405)
	}
}

var fixtureTime = time.Date(2026, 11, 19, 16, 0, 0, 0, time.UTC)

// The fixture uses the same kind of quoted opaque value that S3 returns for an ETag.
func fixtureTag(data []byte) string {
	return fmt.Sprintf("%q", fmt.Sprintf("%x", md5.Sum(data)))
}

func (s *fixtureS3) list(w http.ResponseWriter, query url.Values) {
	type row struct {
		Key, ETag, LastModified string
		Size                    int
	}
	type folder struct{ Prefix string }
	result := struct {
		XMLName        xml.Name `xml:"ListBucketResult"`
		EncodingType   string
		IsTruncated    bool
		CommonPrefixes []folder
		Contents       []row
	}{EncodingType: "url"}
	prefix, delimiter := query.Get("prefix"), query.Get("delimiter")
	folders := map[string]bool{}
	keys := make([]string, 0, len(s.objects))
	for key := range s.objects {
		keys = append(keys, key)
	}
	sort.Strings(keys)
	escape := func(key string) string { return strings.ReplaceAll(url.QueryEscape(key), "+", "%20") }
	for _, key := range keys {
		relative, inside := strings.CutPrefix(key, prefix)
		if !inside {
			continue
		}
		if delimiter != "" {
			if head, _, nested := strings.Cut(relative, delimiter); nested {
				path := escape(prefix + head + delimiter)
				if !folders[path] {
					result.CommonPrefixes = append(result.CommonPrefixes, folder{path})
					folders[path] = true
				}
				continue
			}
		}
		data := s.objects[key]
		result.Contents = append(result.Contents, row{escape(key), fixtureTag(data), fixtureTime.Format(time.RFC3339), len(data)})
	}
	_ = xml.NewEncoder(w).Encode(result)
}
