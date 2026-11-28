package main

import (
	"bytes"
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/html/charset"
)

type Source struct {
	URL        string       `json:"bookSourceUrl"`
	Name       string       `json:"bookSourceName"`
	Type       int          `json:"bookSourceType"`
	Enabled    *bool        `json:"enabled"`
	Header     string       `json:"header"`
	JSLib      string       `json:"jsLib"`
	SearchURL  string       `json:"searchUrl"`
	ExploreURL string       `json:"exploreUrl"`
	Search     SearchRules  `json:"ruleSearch"`
	Explore    SearchRules  `json:"ruleExplore"`
	Info       InfoRules    `json:"ruleBookInfo"`
	TOC        TOCRules     `json:"ruleToc"`
	Content    ContentRules `json:"ruleContent"`
}

type SearchRules struct {
	BookList, Name, Author, BookURL, CoverURL, Intro, Kind string
}

type InfoRules struct {
	Init, Name, Author, CoverURL, Intro, Kind, TocURL string
}

type TOCRules struct {
	ChapterList, ChapterName, ChapterURL, IsVolume, NextTocURL string
}

type ContentRules struct {
	Content, NextContentURL, ReplaceRegex string
}

type Chapter struct {
	Index    int    `json:"index"`
	Title    string `json:"title"`
	URL      string `json:"url"`
	BaseURL  string `json:"baseUrl,omitempty"`
	IsVolume bool   `json:"isVolume"`
	Cached   bool   `json:"cached,omitempty"`
}

type SourceImportReport struct {
	Imported int      `json:"imported"`
	Skipped  int      `json:"skipped"`
	Errors   []string `json:"errors,omitempty"`
}

type ExploreKind struct {
	Title string `json:"title"`
	URL   string `json:"url"`
}

type Engine struct {
	transport http.RoundTripper
	clients   sync.Map
}

func newEngine(transport http.RoundTripper) *Engine { return &Engine{transport: transport} }

func (e *Engine) client(source Source) *http.Client {
	jar, _ := cookiejar.New(nil)
	client, _ := e.clients.LoadOrStore(source.URL, &http.Client{
		Transport: e.transport, Jar: jar, Timeout: 12 * time.Second,
	})
	return client.(*http.Client)
}

func (e *Engine) evictClient(sourceURL string) {
	e.clients.Delete(sourceURL)
}

func parseSourcesDetailed(ctx context.Context, store *Store, input json.RawMessage) (SourceImportReport, error) {
	var entries []json.RawMessage
	raw := bytes.TrimSpace(input)
	if len(raw) == 0 {
		return SourceImportReport{}, errInvalid
	}
	if raw[0] == '[' {
		if err := json.Unmarshal(raw, &entries); err != nil {
			return SourceImportReport{}, errInvalid
		}
	} else {
		entries = []json.RawMessage{raw}
	}
	if len(entries) == 0 || len(entries) > 1024 {
		return SourceImportReport{}, errInvalid
	}
	tx, err := store.BeginTx(ctx, nil)
	if err != nil {
		return SourceImportReport{}, err
	}
	defer tx.Rollback()
	report := SourceImportReport{}
	for idx, entry := range entries {
		var source Source
		if err := json.Unmarshal(entry, &source); err != nil ||
			!httpURL(source.URL) || strings.TrimSpace(source.Name) == "" || len(source.URL) > 8192 {
			report.Skipped++
			if len(report.Errors) < 20 {
				label := strings.TrimSpace(source.Name)
				if label == "" {
					label = fmt.Sprintf("#%d", idx+1)
				}
				report.Errors = append(report.Errors, fmt.Sprintf("%s: 无效的书源格式或地址", label))
			}
			continue
		}
		if _, err := tx.ExecContext(ctx, `INSERT INTO sources(id,source) VALUES(?,?)
			ON CONFLICT(id) DO UPDATE SET source=excluded.source`, source.URL, []byte(entry)); err != nil {
			return SourceImportReport{}, err
		}
		report.Imported++
	}
	if report.Imported == 0 {
		return report, errInvalid
	}
	return report, tx.Commit()
}

func parseSources(ctx context.Context, store *Store, input json.RawMessage) (int, error) {
	report, err := parseSourcesDetailed(ctx, store, input)
	return report.Imported, err
}

func (db *Store) deleteSource(ctx context.Context, id string) error {
	if strings.TrimSpace(id) == "" {
		return errInvalid
	}
	res, err := db.ExecContext(ctx, "DELETE FROM sources WHERE id=?", id)
	if err != nil {
		return err
	}
	if rows, _ := res.RowsAffected(); rows == 0 {
		return errMissing
	}
	return nil
}

func (db *Store) toggleSource(ctx context.Context, id string, enabled bool) error {
	if strings.TrimSpace(id) == "" {
		return errInvalid
	}
	var raw []byte
	err := db.QueryRowContext(ctx, "SELECT source FROM sources WHERE id=?", id).Scan(&raw)
	if errors.Is(err, sql.ErrNoRows) {
		return errMissing
	}
	if err != nil {
		return err
	}
	var obj map[string]any
	if err := json.Unmarshal(raw, &obj); err != nil {
		return err
	}
	obj["enabled"] = enabled
	updated, err := json.Marshal(obj)
	if err != nil {
		return err
	}
	_, err = db.ExecContext(ctx, "UPDATE sources SET source=? WHERE id=?", updated, id)
	return err
}

func (db *Store) rawSources(ctx context.Context) ([]json.RawMessage, error) {
	rows, err := db.QueryContext(ctx, "SELECT source FROM sources ORDER BY id")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	result := []json.RawMessage{}
	for rows.Next() {
		var raw []byte
		if err := rows.Scan(&raw); err != nil {
			return nil, err
		}
		result = append(result, json.RawMessage(bytes.Clone(raw)))
	}
	return result, rows.Err()
}

func (db *Store) source(ctx context.Context, id string) (Source, error) {
	var raw []byte
	err := db.QueryRowContext(ctx, "SELECT source FROM sources WHERE id=?", id).Scan(&raw)
	if errors.Is(err, sql.ErrNoRows) {
		return Source{}, errMissing
	}
	if err != nil {
		return Source{}, err
	}
	var source Source
	err = json.Unmarshal(raw, &source)
	return source, err
}

func (db *Store) sources(ctx context.Context) ([]Source, error) {
	rows, err := db.QueryContext(ctx, "SELECT source FROM sources ORDER BY id")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	sources := []Source{}
	for rows.Next() {
		var raw []byte
		if err := rows.Scan(&raw); err != nil {
			return nil, err
		}
		var source Source
		if err := json.Unmarshal(raw, &source); err != nil {
			return nil, err
		}
		sources = append(sources, source)
	}
	return sources, rows.Err()
}

type requestOptions struct {
	Method, Body, Charset string
	Headers               map[string]string
	WebView               bool
}

func splitAddress(address string) (string, string) {
	for index := 0; index < len(address); index++ {
		if address[index] == ',' && strings.HasPrefix(strings.TrimSpace(address[index+1:]), "{") {
			return address[:index], strings.TrimSpace(address[index+1:])
		}
	}
	return address, ""
}

func absoluteURL(base, target string) string {
	bare, options := splitAddress(strings.TrimSpace(target))
	uri, err := url.Parse(bare)
	if err != nil || bare == "" {
		return ""
	}
	bareBase, _ := splitAddress(base)
	origin, err := url.Parse(bareBase)
	if err != nil {
		return ""
	}
	resolved := origin.ResolveReference(uri)
	if resolved.User != nil || resolved.Hostname() == "" || resolved.Scheme != "http" && resolved.Scheme != "https" {
		return ""
	}
	if options != "" {
		return resolved.String() + "," + options
	}
	return resolved.String()
}

func (e *Engine) resolveSourceHeaders(ctx context.Context, source Source) (map[string]string, error) {
	rawHeader := strings.TrimSpace(source.Header)
	if rawHeader == "" {
		return nil, nil
	}
	lower := strings.ToLower(rawHeader)
	if strings.HasPrefix(lower, "@js:") || strings.HasPrefix(lower, "<js>") {
		scope := &ruleScope{ctx: ctx, engine: e, source: source, base: source.URL}
		evaluated, err := scope.string(nil, rawHeader)
		if err != nil {
			return nil, err
		}
		rawHeader = strings.TrimSpace(evaluated)
		if rawHeader == "" {
			return nil, nil
		}
	}
	var headers map[string]string
	if err := json.Unmarshal([]byte(rawHeader), &headers); err != nil {
		return nil, errUnsupported
	}
	return headers, nil
}

func (e *Engine) fetch(ctx context.Context, source Source, base, address string) (string, string, error) {
	target, raw := splitAddress(absoluteURL(base, address))
	if target == "" {
		return "", "", errInvalid
	}
	var options requestOptions
	if raw != "" && json.Unmarshal([]byte(raw), &options) != nil {
		return "", "", errInvalid
	}
	if options.WebView {
		return "", "", errUnsupported
	}
	method := strings.ToUpper(options.Method)
	if method == "" {
		method = http.MethodGet
	}
	if method != http.MethodGet && method != http.MethodPost {
		return "", "", errUnsupported
	}
	request, err := http.NewRequestWithContext(ctx, method, target, strings.NewReader(options.Body))
	if err != nil {
		return "", "", err
	}
	request.Header.Set("User-Agent", "Legado-Web/1.0")
	if headers, err := e.resolveSourceHeaders(ctx, source); err != nil {
		return "", "", err
	} else {
		for name, value := range headers {
			request.Header.Set(name, value)
		}
	}
	for name, value := range options.Headers {
		request.Header.Set(name, value)
	}
	response, err := e.client(source).Do(request)
	if err != nil {
		return "", "", err
	}
	defer response.Body.Close()
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return "", "", fmt.Errorf("source HTTP %d", response.StatusCode)
	}
	contentType := response.Header.Get("Content-Type")
	if options.Charset != "" {
		contentType = "text/html; charset=" + options.Charset
	}
	body, err := charset.NewReader(response.Body, contentType)
	if err != nil {
		return "", "", err
	}
	data, err := readLimit(body, 8<<20)
	return string(data), response.Request.URL.String(), err
}

func readLimit(reader io.Reader, limit int64) ([]byte, error) {
	data, err := io.ReadAll(io.LimitReader(reader, limit+1))
	if int64(len(data)) > limit {
		return nil, errors.New("content exceeds size limit")
	}
	return data, err
}

func (s *ruleScope) load(engine *Engine, target string) (string, error) {
	text, base, err := engine.fetch(s.ctx, s.source, s.base, target)
	if err == nil {
		s.base = base
	}
	return text, err
}

func (s *ruleScope) copyRules(input any, targets ...ruleTarget) error {
	for _, target := range targets {
		value, err := s.string(input, target.rule)
		if err != nil {
			return err
		}
		if value != "" {
			*target.field = value
		}
	}
	return nil
}

type ruleTarget struct {
	field *string
	rule  string
}

func extractRequestCharset(address string) string {
	_, raw := splitAddress(address)
	if raw == "" {
		return ""
	}
	var opts struct {
		Charset string `json:"charset"`
	}
	if json.Unmarshal([]byte(raw), &opts) == nil {
		return strings.TrimSpace(opts.Charset)
	}
	return ""
}

func (e *Engine) search(ctx context.Context, source Source, key string) ([]Book, error) {
	return e.searchPage(ctx, source, key, 1)
}

func (e *Engine) searchPage(ctx context.Context, source Source, key string, page int) ([]Book, error) {
	if source.SearchURL == "" || source.Search.BookList == "" || source.Type != 0 {
		return nil, errUnsupported
	}
	if page < 1 {
		page = 1
	}
	pageStr := strconv.Itoa(page)
	scope := &ruleScope{ctx: ctx, engine: e, source: source, base: source.URL, key: key, page: page}
	address := source.SearchURL
	encodedKey := encodeURICharset(key, extractRequestCharset(address))
	var err error
	if strings.HasPrefix(strings.ToLower(address), "@js:") || strings.HasPrefix(strings.ToLower(address), "<js>") {
		address, err = scope.string(nil, address)
	} else {
		address = strings.ReplaceAll(address, "{{key}}", encodedKey)
		address = strings.ReplaceAll(address, "{{page}}", pageStr)
		address, err = scope.expand(address, nil)
	}
	if err != nil {
		return nil, err
	}
	address = strings.ReplaceAll(address, "searchKey", encodedKey)
	address = strings.ReplaceAll(address, "searchPage", pageStr)
	return e.runBookList(scope, address, source.Search)
}

func (e *Engine) runBookList(scope *ruleScope, address string, rules SearchRules) ([]Book, error) {
	text, err := scope.load(e, address)
	if err != nil {
		return nil, err
	}
	rows, err := scope.selectValues(text, strings.TrimPrefix(rules.BookList, "-"))
	if err != nil {
		return nil, err
	}
	results := []Book{}
	for _, row := range rows {
		if len(results) >= 100 {
			break
		}
		book := Book{Origin: scope.source.URL, OriginName: scope.source.Name}
		if err := scope.copyRules(row, ruleTarget{&book.Name, rules.Name}, ruleTarget{&book.Author, rules.Author},
			ruleTarget{&book.BookURL, rules.BookURL}, ruleTarget{&book.CoverURL, rules.CoverURL},
			ruleTarget{&book.Intro, rules.Intro}, ruleTarget{&book.Kind, rules.Kind}); err != nil {
			return nil, err
		}
		book.BookURL = absoluteURL(scope.base, book.BookURL)
		book.CoverURL = absoluteURL(scope.base, book.CoverURL)
		if book.BookURL != "" && book.Name != "" {
			results = append(results, book)
		}
	}
	return results, nil
}

func (e *Engine) exploreKinds(ctx context.Context, source Source) ([]ExploreKind, error) {
	raw := strings.TrimSpace(source.ExploreURL)
	if raw == "" {
		return nil, nil
	}
	lower := strings.ToLower(raw)
	if strings.HasPrefix(lower, "@js:") || strings.HasPrefix(lower, "<js>") {
		scope := &ruleScope{ctx: ctx, engine: e, source: source, base: source.URL}
		evaluated, err := scope.string(nil, raw)
		if err != nil {
			return nil, err
		}
		raw = strings.TrimSpace(evaluated)
	}
	if strings.HasPrefix(raw, "[") {
		var kinds []ExploreKind
		if err := json.Unmarshal([]byte(raw), &kinds); err == nil {
			filtered := make([]ExploreKind, 0, len(kinds))
			for _, k := range kinds {
				if strings.TrimSpace(k.Title) != "" && strings.TrimSpace(k.URL) != "" {
					filtered = append(filtered, k)
				}
			}
			return filtered, nil
		}
	}
	var kinds []ExploreKind
	for _, entry := range strings.FieldsFunc(raw, func(r rune) bool { return r == '\n' || r == '&' && strings.Contains(raw, "::") && !strings.Contains(raw, "?") }) {
		entry = strings.TrimSpace(entry)
		if entry == "" {
			continue
		}
		title, target, ok := strings.Cut(entry, "::")
		title, target = strings.TrimSpace(title), strings.TrimSpace(target)
		if ok && title != "" && target != "" {
			kinds = append(kinds, ExploreKind{Title: title, URL: target})
		}
	}
	return kinds, nil
}

func mergeExploreRules(explore, search SearchRules) SearchRules {
	pick := func(a, b string) string {
		if strings.TrimSpace(a) != "" {
			return a
		}
		return b
	}
	return SearchRules{
		BookList: pick(explore.BookList, search.BookList),
		Name:     pick(explore.Name, search.Name),
		Author:   pick(explore.Author, search.Author),
		BookURL:  pick(explore.BookURL, search.BookURL),
		CoverURL: pick(explore.CoverURL, search.CoverURL),
		Intro:    pick(explore.Intro, search.Intro),
		Kind:     pick(explore.Kind, search.Kind),
	}
}

func (e *Engine) explore(ctx context.Context, source Source, exploreURL string, page int) ([]Book, error) {
	rules := mergeExploreRules(source.Explore, source.Search)
	if rules.BookList == "" || source.Type != 0 {
		return nil, errUnsupported
	}
	if page < 1 {
		page = 1
	}
	pageStr := strconv.Itoa(page)
	scope := &ruleScope{ctx: ctx, engine: e, source: source, base: source.URL, page: page}
	address := strings.ReplaceAll(strings.TrimSpace(exploreURL), "{{page}}", pageStr)
	var err error
	if strings.HasPrefix(strings.ToLower(address), "@js:") || strings.HasPrefix(strings.ToLower(address), "<js>") {
		address, err = scope.string(nil, address)
	} else {
		address, err = scope.expand(address, nil)
	}
	if err != nil {
		return nil, err
	}
	return e.runBookList(scope, address, rules)
}

func (e *Engine) details(ctx context.Context, source Source, book Book) (Book, error) {
	scope := &ruleScope{ctx: ctx, engine: e, source: source, base: source.URL}
	text, err := scope.load(e, book.BookURL)
	if err != nil {
		return book, err
	}
	var input any = text
	rules := source.Info
	if rules.Init != "" {
		nodes, err := scope.selectValues(input, rules.Init)
		if err != nil {
			return book, err
		}
		if len(nodes) > 0 {
			input = nodes[0]
		}
	}
	if err = scope.copyRules(input, ruleTarget{&book.Name, rules.Name}, ruleTarget{&book.Author, rules.Author},
		ruleTarget{&book.CoverURL, rules.CoverURL}, ruleTarget{&book.Intro, rules.Intro},
		ruleTarget{&book.Kind, rules.Kind}, ruleTarget{&book.TocURL, rules.TocURL}); err != nil {
		return book, err
	}
	book.CoverURL = absoluteURL(scope.base, book.CoverURL)
	book.TocURL = absoluteURL(scope.base, book.TocURL)
	if book.TocURL == "" {
		book.TocURL = book.BookURL
	}
	return book, nil
}

func (e *Engine) chapters(ctx context.Context, source Source, book Book) ([]Chapter, error) {
	if source.TOC.ChapterList == "" {
		return nil, errUnsupported
	}
	scope := &ruleScope{ctx: ctx, engine: e, source: source, base: book.BookURL}
	var err error
	if book.TocURL == "" {
		book, err = e.details(ctx, source, book)
		if err != nil {
			return nil, err
		}
	}
	address := book.TocURL
	rules := source.TOC
	chapters := []Chapter{}
	seen := make(map[string]bool)
	for count := 0; address != "" && !seen[address]; count++ {
		if count >= 50 || len(chapters) > 30000 {
			return nil, errors.New("chapter list exceeds size limit")
		}
		seen[address] = true
		scope.page = count + 1
		text, err := scope.load(e, address)
		if err != nil {
			return nil, err
		}
		nodes, err := scope.selectValues(text, strings.TrimPrefix(rules.ChapterList, "-"))
		if err != nil {
			return nil, err
		}
		for _, row := range nodes {
			var chapter Chapter
			var volume string
			if err := scope.copyRules(row, ruleTarget{&chapter.Title, rules.ChapterName},
				ruleTarget{&chapter.URL, rules.ChapterURL}, ruleTarget{&volume, rules.IsVolume}); err != nil {
				return nil, err
			}
			chapter.URL = absoluteURL(scope.base, chapter.URL)
			chapter.BaseURL = scope.base
			chapter.IsVolume = volume == "true" || volume == "1"
			if chapter.Title != "" && (chapter.URL != "" || chapter.IsVolume) {
				chapters = append(chapters, chapter)
			}
		}
		next, err := scope.string(text, rules.NextTocURL)
		if err != nil {
			return nil, err
		}
		address = absoluteURL(scope.base, next)
	}
	if strings.HasPrefix(rules.ChapterList, "-") {
		for i, j := 0, len(chapters)-1; i < j; i, j = i+1, j-1 {
			chapters[i], chapters[j] = chapters[j], chapters[i]
		}
	}
	for i := range chapters {
		chapters[i].Index = i
	}
	if len(chapters) == 0 {
		return nil, errors.New("source returned an empty chapter list")
	}
	return chapters, nil
}

func (e *Engine) content(ctx context.Context, source Source, chapter Chapter, nextChapter string) (string, error) {
	if chapter.IsVolume {
		return "", nil
	}
	if source.Content.Content == "" {
		return "", errUnsupported
	}
	scope := &ruleScope{ctx: ctx, engine: e, source: source, base: chapter.BaseURL}
	address := chapter.URL
	rules := source.Content
	var sections []string
	total := 0
	seen := make(map[string]bool)
	for count := 0; address != "" && address != nextChapter && !seen[address]; count++ {
		if count >= 20 {
			return "", errors.New("chapter exceeds page limit")
		}
		seen[address] = true
		scope.page = count + 1
		text, err := scope.load(e, address)
		if err != nil {
			return "", err
		}
		values, err := scope.selectValues(text, rules.Content)
		if err != nil {
			return "", err
		}
		for _, value := range values {
			section := ruleString(value)
			total += len(section)
			if total > 4<<20 {
				return "", errors.New("chapter exceeds size limit")
			}
			sections = append(sections, section)
		}
		next, err := scope.string(text, rules.NextContentURL)
		if err != nil {
			return "", err
		}
		address = absoluteURL(scope.base, next)
	}
	body := strings.Join(sections, "\n")
	if rules.ReplaceRegex != "" {
		for _, line := range strings.Split(strings.ReplaceAll(rules.ReplaceRegex, "\r\n", "\n"), "\n") {
			line = strings.TrimSpace(line)
			if line == "" {
				continue
			}
			ruleExpr := line
			if !strings.HasPrefix(strings.ToLower(ruleExpr), "@js:") && !strings.HasPrefix(strings.ToLower(ruleExpr), "<js>") {
				ruleExpr = "##" + strings.TrimPrefix(ruleExpr, "##")
			}
			var err error
			body, err = scope.string(body, ruleExpr)
			if err != nil {
				return "", err
			}
		}
	}
	if strings.TrimSpace(body) == "" {
		return "", errors.New("source returned empty chapter text")
	}
	return body, nil
}
