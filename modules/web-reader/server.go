package main

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const apiPrefix = "/api/v1"

type retryState struct {
	failures int
	nextAt   time.Time
}

type loginLimiter struct {
	mu       sync.Mutex
	attempts map[string][]time.Time
}

func (l *loginLimiter) allow(ip string) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.attempts == nil {
		l.attempts = make(map[string][]time.Time)
	}
	cutoff := time.Now().Add(-time.Minute)
	recent := l.attempts[ip][:0]
	for _, ts := range l.attempts[ip] {
		if ts.After(cutoff) {
			recent = append(recent, ts)
		}
	}
	l.attempts[ip] = recent
	return len(recent) < 10
}

func (l *loginLimiter) recordFailure(ip string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.attempts == nil {
		l.attempts = make(map[string][]time.Time)
	}
	l.attempts[ip] = append(l.attempts[ip], time.Now())
	if len(l.attempts) > 1024 {
		cutoff := time.Now().Add(-time.Minute)
		for key, list := range l.attempts {
			if len(list) == 0 || list[len(list)-1].Before(cutoff) {
				delete(l.attempts, key)
			}
		}
	}
}

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func isHTTPSRequest(r *http.Request) bool {
	if r.TLS != nil {
		return true
	}
	proto := strings.TrimSpace(strings.Split(r.Header.Get("X-Forwarded-Proto"), ",")[0])
	return strings.EqualFold(proto, "https")
}

type ReaderServer struct {
	db       *Store
	engine   *Engine
	token    [32]byte
	cache    *chapterCache
	progress objectStore
	toc      tocCache
	limiter  loginLimiter
	retryMu  sync.Mutex
	retries  map[string]retryState
}

func newReaderServer(db *Store, engine *Engine, token string) *ReaderServer {
	return &ReaderServer{db: db, engine: engine, token: sha256.Sum256([]byte(token))}
}

const loginPage = `<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>阅读 · 登录</title><style>
:root{color-scheme:light dark;font:16px system-ui;background:#eeefef;color:#182427}
body{margin:0;min-height:100dvh;display:grid;place-items:center}
form{width:min(320px,calc(100vw - 80px));border-radius:24px;padding:28px;background:white;box-shadow:0 10px 40px #26323712}
h1{font:600 26px system-ui;margin:0 0 24px}label,input,button{display:block;width:100%;box-sizing:border-box}
input,button{font:inherit;padding:12px 14px;border-radius:10px;margin-top:10px}
input{border:1px solid #869696;background:transparent;color:inherit}
button{border:0;background:#205e5c;color:white;cursor:pointer;margin-top:16px}
[role=alert]{color:#a73131;margin-bottom:10px}
@media(prefers-color-scheme:dark){:root{background:#151e20;color:#e5eceb}form{background:#1d292b}}
</style><form method="post" action="/session"><h1>阅读</h1>
<label for="token">服务令牌</label><input id="token" name="token" type="password" autocomplete="current-password" required maxlength="128">
<button>打开书架</button></form></html>`

func (s *ReaderServer) matchesToken(value string) bool {
	hash := sha256.Sum256([]byte(value))
	return hmac.Equal(hash[:], s.token[:])
}

func (s *ReaderServer) signSession(expiry string) string {
	mac := hmac.New(sha256.New, s.token[:])
	mac.Write([]byte("legado-web-reader:" + expiry))
	return hex.EncodeToString(mac.Sum(nil))
}

func (s *ReaderServer) authorized(r *http.Request) bool {
	if bearer, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer "); ok {
		return s.matchesToken(bearer)
	}
	cookie, err := r.Cookie("legado_reader")
	if err != nil {
		return false
	}
	expiry, signature, ok := strings.Cut(cookie.Value, ".")
	expiresAt, err := strconv.ParseInt(expiry, 10, 64)
	return ok && err == nil && expiresAt > time.Now().Unix() &&
		hmac.Equal([]byte(signature), []byte(s.signSession(expiry)))
}

func sameSiteRequest(r *http.Request) bool {
	if r.Header.Get("Sec-Fetch-Site") == "cross-site" {
		return false
	}
	origin := r.Header.Get("Origin")
	if origin == "" {
		return true
	}
	parsed, err := url.Parse(origin)
	return err == nil && (parsed.Scheme == "https" || parsed.Scheme == "http") && strings.EqualFold(parsed.Host, r.Host)
}

func (s *ReaderServer) session(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 2048)
	if !sameSiteRequest(r) {
		http.Error(w, "Forbidden", http.StatusForbidden)
		return
	}
	ip := clientIP(r)
	if !s.limiter.allow(ip) {
		w.Header().Set("Retry-After", "60")
		http.Error(w, "Too Many Requests", http.StatusTooManyRequests)
		return
	}
	if err := r.ParseForm(); err != nil || !s.matchesToken(strings.TrimSpace(r.PostForm.Get("token"))) {
		s.limiter.recordFailure(ip)
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.WriteHeader(http.StatusUnauthorized)
		io.WriteString(w, strings.Replace(loginPage, "<label", "<div role=alert>令牌错误，请重试</div><label", 1))
		return
	}
	const maxAge = 86400 * 7
	expiry := strconv.FormatInt(time.Now().Unix()+maxAge, 10)
	http.SetCookie(w, &http.Cookie{Name: "legado_reader", Value: expiry + "." + s.signSession(expiry),
		Path: "/", MaxAge: maxAge, HttpOnly: true, SameSite: http.SameSiteStrictMode,
		Secure: isHTTPSRequest(r)})
	http.Redirect(w, r, "/", http.StatusSeeOther)
}

func (s *ReaderServer) logout(w http.ResponseWriter, r *http.Request) {
	if !sameSiteRequest(r) {
		http.Error(w, "Forbidden", http.StatusForbidden)
		return
	}
	http.SetCookie(w, &http.Cookie{
		Name: "legado_reader", Value: "", Path: "/", MaxAge: -1,
		HttpOnly: true, SameSite: http.SameSiteStrictMode, Secure: isHTTPSRequest(r),
	})
	http.Redirect(w, r, "/", http.StatusSeeOther)
}

func (s *ReaderServer) handler(assets fs.FS) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	})
	mux.HandleFunc("POST /session", s.session)
	mux.HandleFunc("POST /logout", s.logout)
	handle := func(pattern string, fn http.HandlerFunc) { mux.HandleFunc(pattern, fn) }
	handle("GET "+apiPrefix+"/shelf", s.shelf)
	handle("POST "+apiPrefix+"/shelf/sync", s.shelf)
	handle("GET "+apiPrefix+"/getBookshelf", s.bookshelf)
	handle("GET "+apiPrefix+"/book", s.book)
	handle("GET "+apiPrefix+"/getChapterList", s.chapterList)
	handle("GET "+apiPrefix+"/refreshToc", s.chapterList)
	handle("GET "+apiPrefix+"/getBookContent", s.chapterContent)
	handle("GET "+apiPrefix+"/progress", s.readProgress)
	handle("POST "+apiPrefix+"/saveBookProgress", s.saveProgress)
	handle("GET "+apiPrefix+"/searchBook", s.search)
	handle("GET "+apiPrefix+"/getBookSources", s.sources)
	handle("POST "+apiPrefix+"/saveBookSources", s.sources)
	handle("GET "+apiPrefix+"/cover", s.cover)
	if assets != nil {
		mux.Handle("GET /", http.FileServerFS(assets))
	}
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		switch {
		case strings.HasPrefix(r.URL.Path, "/assets/"):
			w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
		case r.URL.Path == apiPrefix+"/cover":
			w.Header().Set("Cache-Control", "private, max-age=3600")
		default:
			w.Header().Set("Cache-Control", "no-store")
		}
		w.Header().Set("Referrer-Policy", "same-origin")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self' https: data:; img-src 'self' data: blob:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")
		if strings.HasPrefix(r.URL.Path, apiPrefix+"/") {
			if !sameSiteRequest(r) {
				writeJSON(w, http.StatusForbidden, map[string]string{"error": "forbidden"})
				return
			}
			if !s.authorized(r) {
				writeJSON(w, http.StatusUnauthorized, map[string]string{"error": "unauthorized"})
				return
			}
		}
		if r.URL.Path == "/" && !s.authorized(r) {
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			io.WriteString(w, loginPage)
			return
		}
		mux.ServeHTTP(w, r)
	})
}

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(value)
}

func respond(w http.ResponseWriter, data any, err error) {
	message := ""
	switch {
	case err == nil:
	case errors.Is(err, errInvalid):
		message = "请求或书源格式有误"
	case errors.Is(err, errMissing):
		message = "未找到这本书或章节"
	case errors.Is(err, errUnsupported):
		message = "这个书源需要网页暂未支持的规则，可在安卓阅读或上传章节缓存"
	case errors.Is(err, errCatalogue):
		message = "电子书目录与云端记录不同"
	case errors.Is(err, errDeferredLimit):
		message = "这本书的待同步目录过多，请在已有目录的进度同步后重试"
	default:
		log.Printf("web-reader internal error: %v", err)
		message = "无法读取数据，请检查书源或存储连接后重试"
	}
	writeJSON(w, http.StatusOK, map[string]any{"isSuccess": err == nil, "data": data, "errorMsg": message})
}

func parseBody(w http.ResponseWriter, r *http.Request, target any, limit int64) error {
	decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, limit))
	if err := decoder.Decode(target); err != nil {
		return errInvalid
	}
	if err := decoder.Decode(new(any)); err != io.EOF {
		return errInvalid
	}
	return nil
}

func shelfSnapshotETag(snapshot ShelfSnapshot) string {
	h := sha256.New()
	fmt.Fprintf(h, "r:%d;n:%d;", snapshot.Revision, len(snapshot.Records))
	for _, rec := range snapshot.Records {
		fmt.Fprintf(h, "%s:%d:%t;", rec.ID, rec.Revision, rec.Deleted)
	}
	return `"` + hex.EncodeToString(h.Sum(nil))[:24] + `"`
}

func (s *ReaderServer) shelf(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Changes []ShelfRecord `json:"changes"`
	}
	if r.Method == http.MethodPost {
		if parseBody(w, r, &body, 16<<20) != nil || len(body.Changes) > 4096 {
			writeJSON(w, http.StatusBadRequest, map[string]string{"error": "invalid_change"})
			return
		}
	}
	result, err := s.db.syncShelf(r.Context(), body.Changes)
	if err != nil {
		log.Printf("web-reader shelf sync failed: %v", err)
		status := http.StatusInternalServerError
		if errors.Is(err, errInvalid) {
			status = http.StatusBadRequest
		}
		writeJSON(w, status, map[string]string{"error": "shelf_sync_failed"})
		return
	}
	etag := shelfSnapshotETag(result)
	w.Header().Set("ETag", etag)
	if r.Method == http.MethodGet && r.Header.Get("If-None-Match") == etag {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	writeJSON(w, http.StatusOK, result)
}

type WebBook struct {
	Book
	ID          string `json:"bookUrl"` // The Vue routing key is the shelf record ID in standalone mode.
	OriginalURL string `json:"originalUrl"`
	Index       int    `json:"durChapterIndex"`
	Offset      int    `json:"durChapterPos"`
	LastRead    int64  `json:"durChapterTime"`
	ChapterTitle string `json:"durChapterTitle,omitempty"`
	RespondTime *int   `json:"respondTime,omitempty"`
	Shelved     bool   `json:"shelved"`
	Revision    int64  `json:"revision"`
}

func toWebBook(book Book, progress Progress) WebBook {
	book.Intro = strings.TrimSpace(plainHTML(book.Intro))
	return WebBook{Book: book, ID: book.id(), OriginalURL: book.BookURL,
		Index: progress.Index, Offset: progress.Offset, LastRead: progress.Time, ChapterTitle: progress.Title}
}

func (s *ReaderServer) bookshelf(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	shelf, err := s.db.syncShelf(ctx, nil)
	if err != nil {
		respond(w, nil, err)
		return
	}
	allProgress, err := s.db.allLocalProgress(ctx)
	if err != nil {
		respond(w, nil, err)
		return
	}
	data := []WebBook{}
	for _, record := range shelf.Records {
		if record.Deleted || record.Book == nil {
			continue
		}
		progress := allProgress[record.ID]
		book := toWebBook(*record.Book, progress.Progress)
		book.Shelved, book.Revision = true, record.Revision
		data = append(data, book)
	}
	respond(w, data, nil)
}

func (s *ReaderServer) book(w http.ResponseWriter, r *http.Request) {
	ctx := r.Context()
	id := r.URL.Query().Get("url")
	book, record, err := s.db.bookRecord(ctx, id)
	if err != nil {
		respond(w, nil, err)
		return
	}
	if source, err := s.db.source(ctx, book.Origin); err == nil && source.Type == 0 {
		ctx, cancel := context.WithTimeout(ctx, 6*time.Second)
		if detailed, err := s.engine.details(ctx, source, book); err == nil {
			detailed.Name, detailed.Author = book.Name, book.Author
			book = detailed
			s.db.rememberBook(ctx, book)
		}
		cancel()
	}
	progress, err := s.db.localProgress(r.Context(), id)
	if err != nil {
		respond(w, nil, err)
		return
	}
	result := toWebBook(book, progress.Progress)
	result.Shelved, result.Revision = record.Book != nil, record.Revision
	respond(w, result, nil)
}

func (s *ReaderServer) readTOC(ctx context.Context, book Book, refresh bool) ([]Chapter, error) {
	id := book.id()
	if refresh {
		s.toc.invalidate(id)
		s.clearRetryBackoff(id)
	} else {
		if cached, ok := s.toc.load(id, time.Now()); ok {
			return cached.chapters, nil
		}
	}
	return s.toc.do(id, func() ([]Chapter, error) {
		started := time.Now()
		if !refresh {
			if cached, ok := s.toc.load(id, started); ok {
				return cached.chapters, nil
			}
		}
		source, err := s.db.source(ctx, book.Origin)
		var toc []Chapter
		if err == nil && source.Type == 0 {
			toc, err = s.engine.chapters(ctx, source, book)
		}
		if len(toc) == 0 && s.cache != nil {
			if entry, cacheErr := s.cache.find(ctx, book); cacheErr == nil {
				manifest, cacheErr := s.cache.manifest(ctx, entry)
				if cacheErr == nil {
					toc, err = manifest.Chapters, nil
				} else {
					err = cacheErr
				}
			}
		}
		if len(toc) == 0 {
			if err == nil || errors.Is(err, errMissing) {
				err = errUnsupported
			}
			return nil, err
		}
		s.toc.store(id, recentTOC{toc, started}, time.Now())
		return toc, nil
	})
}

func (s *ReaderServer) chapterList(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 35*time.Second)
	defer cancel()
	book, err := s.db.book(ctx, r.URL.Query().Get("url"))
	if err != nil {
		respond(w, nil, err)
		return
	}
	toc, err := s.readTOC(ctx, book, strings.HasSuffix(r.URL.Path, "/refreshToc"))
	respond(w, toc, err)
}

func (s *ReaderServer) chapterContent(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 90*time.Second)
	defer cancel()
	book, err := s.db.book(ctx, r.URL.Query().Get("url"))
	if err != nil {
		respond(w, nil, err)
		return
	}
	index, err := strconv.Atoi(r.URL.Query().Get("index"))
	if err != nil || index < 0 {
		respond(w, nil, errInvalid)
		return
	}
	toc, err := s.readTOC(ctx, book, false)
	if err != nil {
		respond(w, nil, err)
		return
	}
	if index >= len(toc) {
		respond(w, nil, errMissing)
		return
	}
	chapter := toc[index]
	if s.cache != nil {
		if item, err := s.cache.find(ctx, book); err == nil {
			if body, err := s.cache.body(ctx, item, chapter); err == nil {
				respond(w, semanticChapter(chapter.Title, body), nil)
				return
			}
		}
	}
	source, err := s.db.source(ctx, book.Origin)
	if err != nil {
		respond(w, nil, err)
		return
	}
	next := ""
	if index+1 < len(toc) {
		next = toc[index+1].URL
	}
	body, err := s.engine.content(ctx, source, chapter, next)
	if err != nil {
		respond(w, nil, err)
		return
	}
	respond(w, semanticChapter(chapter.Title, body), nil)
}

func (s *ReaderServer) sources(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodPost {
		var raw json.RawMessage
		if err := parseBody(w, r, &raw, 8<<20); err != nil {
			respond(w, nil, err)
			return
		}
		count, err := parseSources(r.Context(), s.db, raw)
		respond(w, count, err)
		return
	}
	sources, err := s.db.sources(r.Context())
	type description struct {
		ID      string `json:"id"`
		Name    string `json:"name"`
		Enabled bool   `json:"enabled"`
	}
	result := []description{}
	for _, source := range sources {
		result = append(result, description{source.URL, source.Name, source.Type == 0 && (source.Enabled == nil || *source.Enabled)})
	}
	respond(w, result, err)
}

func (s *ReaderServer) search(w http.ResponseWriter, r *http.Request) {
	key := strings.TrimSpace(r.URL.Query().Get("key"))
	if key == "" || len(key) > 512 {
		respond(w, nil, errInvalid)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 25*time.Second)
	defer cancel()
	bookSources, err := s.db.sources(ctx)
	if err != nil {
		respond(w, nil, err)
		return
	}
	var (
		mu      sync.Mutex
		found   = map[string]bool{}
		results = []WebBook{}
	)
	add := func(book Book, elapsedMs int) {
		id := book.id()
		mu.Lock()
		if found[id] || len(results) >= 250 {
			mu.Unlock()
			return
		}
		found[id] = true
		mu.Unlock()
		if s.db.rememberBook(ctx, book) != nil {
			return
		}
		entry := toWebBook(book, Progress{})
		entry.RespondTime = &elapsedMs
		mu.Lock()
		if len(results) < 250 {
			results = append(results, entry)
		}
		mu.Unlock()
	}
	if s.cache != nil {
		if entries, err := s.cache.entries(ctx); err == nil {
			for _, entry := range entries {
				if strings.Contains(strings.ToLower(entry.Name+" "+entry.Author), strings.ToLower(key)) {
					add(entry.Book, 0)
				}
			}
		}
	}
	enabled := make([]Source, 0, len(bookSources))
	for _, source := range bookSources {
		if source.Enabled == nil || *source.Enabled {
			enabled = append(enabled, source)
		}
	}
	const searchWorkers = 6
	jobs := make(chan Source)
	var wg sync.WaitGroup
	for range min(searchWorkers, max(1, len(enabled))) {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for source := range jobs {
				if ctx.Err() != nil {
					continue
				}
				mu.Lock()
				full := len(results) >= 250
				mu.Unlock()
				if full {
					continue
				}
				start := time.Now()
				child, stop := context.WithTimeout(ctx, 4*time.Second)
				books, err := s.engine.search(child, source, key)
				stop()
				if err != nil {
					continue
				}
				elapsed := int(time.Since(start).Milliseconds())
				for _, book := range books {
					add(book, elapsed)
				}
			}
		}()
	}
	for _, source := range enabled {
		if ctx.Err() != nil {
			break
		}
		select {
		case jobs <- source:
		case <-ctx.Done():
		}
	}
	close(jobs)
	wg.Wait()
	respond(w, results, nil)
}

func (s *ReaderServer) cover(w http.ResponseWriter, r *http.Request) {
	address := absoluteURL("", r.URL.Query().Get("path"))
	if address == "" {
		http.NotFound(w, r)
		return
	}
	address, _ = splitAddress(address)
	request, err := http.NewRequestWithContext(r.Context(), http.MethodGet, address, nil)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	request.Header.Set("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36")
	if parsed, parseErr := url.Parse(address); parseErr == nil && parsed.Host != "" {
		request.Header.Set("Referer", parsed.Scheme+"://"+parsed.Host+"/")
	}
	client := &http.Client{Transport: s.engine.transport, Timeout: 8 * time.Second}
	response, err := client.Do(request)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer response.Body.Close()
	data, err := readLimit(response.Body, 4<<20)
	if err != nil || response.StatusCode != 200 {
		http.NotFound(w, r)
		return
	}
	kind := http.DetectContentType(data)
	switch kind {
	case "image/jpeg", "image/png", "image/webp", "image/gif":
		w.Header().Set("Content-Type", kind)
		w.Write(data)
	default:
		http.NotFound(w, r)
	}
}
