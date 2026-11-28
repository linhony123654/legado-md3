package main

import (
	"bufio"
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"mime"
	"net"
	"net/http"
	"net/url"
	"os"
	"path"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	api             = "/api/v1"
	sessionCookie   = "legado_cloud_session"
	sessionDuration = 12 * time.Hour
	maxUploadBytes  = 256 << 20
	maxPreviewBytes = 24 << 20
	maxCopyBytes    = 5 << 30
)

type keyLockEntry struct {
	mu   sync.Mutex
	refs int
}

type keyLocker struct {
	mu    sync.Mutex
	locks map[string]*keyLockEntry
}

func (k *keyLocker) lock(keys ...string) func() {
	unique := make([]string, 0, len(keys))
	for _, key := range keys {
		if key != "" {
			unique = append(unique, key)
		}
	}
	slices.Sort(unique)
	unique = slices.Compact(unique)

	entries := make([]*keyLockEntry, len(unique))
	k.mu.Lock()
	if k.locks == nil {
		k.locks = make(map[string]*keyLockEntry)
	}
	for i, key := range unique {
		entry := k.locks[key]
		if entry == nil {
			entry = &keyLockEntry{}
			k.locks[key] = entry
		}
		entry.refs++
		entries[i] = entry
	}
	k.mu.Unlock()

	for _, entry := range entries {
		entry.mu.Lock()
	}

	return func() {
		for i := len(entries) - 1; i >= 0; i-- {
			entries[i].mu.Unlock()
		}
		k.mu.Lock()
		for i, key := range unique {
			entries[i].refs--
			if entries[i].refs == 0 {
				delete(k.locks, key)
			}
		}
		k.mu.Unlock()
	}
}

type cloudLoginLimiter struct {
	mu       sync.Mutex
	attempts map[string][]time.Time
}

func (l *cloudLoginLimiter) allow(ip string) bool {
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

func (l *cloudLoginLimiter) recordFailure(ip string) {
	l.mu.Lock()
	defer l.mu.Unlock()
	if l.attempts == nil {
		l.attempts = make(map[string][]time.Time)
	}
	l.attempts[ip] = append(l.attempts[ip], time.Now())
}

type manager struct {
	store       objectStore
	libraries   []library
	tokenHash   [32]byte
	uploadSlots chan struct{}
	keyLocks    keyLocker
	limiter     cloudLoginLimiter
}

func newManager(store objectStore, libraries []library, token string) *manager {
	return &manager{
		store:       store,
		libraries:   libraries,
		tokenHash:   sha256.Sum256([]byte(token)),
		uploadSlots: make(chan struct{}, 2), // At most two 256 MiB staging files on disk.
	}
}

func (m *manager) handler(assets fs.FS) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
	})
	if assets != nil {
		static := http.FileServerFS(assets)
		mux.Handle("GET /{$}", static)
		mux.Handle("GET /app.js", static)
		mux.Handle("GET /style.css", static)
	}
	mux.HandleFunc("POST "+api+"/session", m.login)
	mux.HandleFunc("DELETE "+api+"/session", m.logout)
	mux.HandleFunc("GET "+api+"/session", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]bool{"authenticated": m.authorized(r)})
	})
	mux.HandleFunc("GET "+api+"/libraries", func(w http.ResponseWriter, _ *http.Request) {
		writeJSON(w, http.StatusOK, m.libraries)
	})
	root := api + "/libraries/{library}"
	mux.HandleFunc("GET "+root+"/objects", m.inLibrary(m.listObjects))
	mux.HandleFunc("GET "+root+"/trash", m.inLibrary(m.listTrash))
	mux.HandleFunc("GET "+root+"/file", m.inLibrary(m.getFile))
	mux.HandleFunc("PUT "+root+"/file", m.inLibrary(m.putFile))
	mux.HandleFunc("POST "+root+"/move", m.inLibrary(m.mutate("move")))
	mux.HandleFunc("POST "+root+"/trash", m.inLibrary(m.mutate("trash")))
	mux.HandleFunc("POST "+root+"/restore", m.inLibrary(m.mutate("restore")))
	mux.HandleFunc("POST "+root+"/purge", m.inLibrary(m.mutate("purge")))

	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/app.js" || r.URL.Path == "/style.css" {
			w.Header().Set("Cache-Control", "no-cache")
		} else {
			w.Header().Set("Cache-Control", "no-store")
		}
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'; img-src 'self' data:")
		if strings.HasPrefix(r.URL.Path, api+"/") {
			if !sameOrigin(r) {
				writeProblem(w, http.StatusForbidden, "forbidden")
				return
			}
			if r.URL.Path != api+"/session" && !m.authorized(r) {
				writeProblem(w, http.StatusUnauthorized, "unauthorized")
				return
			}
		}
		mux.ServeHTTP(w, r)
	})
}

func sameOrigin(r *http.Request) bool {
	switch r.Header.Get("Sec-Fetch-Site") {
	case "cross-site", "same-site":
		return false
	}
	origin := r.Header.Get("Origin")
	if origin == "" {
		return true
	}
	parsed, err := url.Parse(origin)
	return err == nil && (parsed.Scheme == "https" || parsed.Scheme == "http") && strings.EqualFold(parsed.Host, r.Host)
}

func (m *manager) tokenMatches(token string) bool {
	sum := sha256.Sum256([]byte(token))
	return hmac.Equal(sum[:], m.tokenHash[:])
}

func (m *manager) signSession(expiry string) string {
	mac := hmac.New(sha256.New, m.tokenHash[:])
	_, _ = io.WriteString(mac, "cloud-manager-session:"+expiry)
	return base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
}

func (m *manager) authorized(r *http.Request) bool {
	if authorization := r.Header.Get("Authorization"); authorization != "" {
		token, ok := strings.CutPrefix(authorization, "Bearer ")
		return ok && m.tokenMatches(token)
	}
	cookie, err := r.Cookie(sessionCookie)
	if err != nil {
		return false
	}
	expiry, signature, ok := strings.Cut(cookie.Value, ".")
	seconds, err := strconv.ParseInt(expiry, 10, 64)
	return ok && err == nil && time.Now().Unix() < seconds &&
		hmac.Equal([]byte(signature), []byte(m.signSession(expiry)))
}

func browserCookie(r *http.Request, value string, age int) *http.Cookie {
	hostname := (&url.URL{Host: r.Host}).Hostname()
	return &http.Cookie{
		Name: sessionCookie, Value: value, Path: api,
		HttpOnly: true, Secure: r.TLS != nil || !loopback(hostname),
		SameSite: http.SameSiteStrictMode, MaxAge: age,
	}
}

func (m *manager) login(w http.ResponseWriter, r *http.Request) {
	ip, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		ip = r.RemoteAddr
	}
	if !m.limiter.allow(ip) {
		w.Header().Set("Retry-After", "60")
		writeProblem(w, http.StatusTooManyRequests, "too_many_requests")
		return
	}
	var credentials struct{ Token string }
	if !decodeBody(w, r, &credentials) {
		return
	}
	if !m.tokenMatches(credentials.Token) {
		m.limiter.recordFailure(ip)
		writeProblem(w, http.StatusUnauthorized, "unauthorized")
		return
	}
	expiry := strconv.FormatInt(time.Now().Add(sessionDuration).Unix(), 10)
	http.SetCookie(w, browserCookie(r, expiry+"."+m.signSession(expiry), int(sessionDuration.Seconds())))
	w.WriteHeader(http.StatusNoContent)
}

func (m *manager) logout(w http.ResponseWriter, r *http.Request) {
	http.SetCookie(w, browserCookie(r, "", -1))
	w.WriteHeader(http.StatusNoContent)
}

func (m *manager) inLibrary(fn func(http.ResponseWriter, *http.Request, library)) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		for _, lib := range m.libraries {
			if lib.ID == r.PathValue("library") {
				fn(w, r, lib)
				return
			}
		}
		writeProblem(w, http.StatusNotFound, "not_found")
	}
}

func (m *manager) listObjects(w http.ResponseWriter, r *http.Request, lib library) {
	folder := r.URL.Query().Get("prefix")
	prefix := lib.Prefix
	if folder != "" {
		key, ok := fullKey(lib, folder)
		if !ok {
			writeProblem(w, http.StatusBadRequest, "invalid_path")
			return
		}
		prefix = key + "/"
	}
	list, err := m.store.list(r.Context(), prefix, "/", r.URL.Query().Get("cursor"))
	if err != nil {
		writeStorageError(w, "list", err)
		return
	}
	entries := list.Entries[:0]
	for _, entry := range list.Entries {
		child, inside := strings.CutPrefix(entry.Path, prefix)
		if entry.Directory {
			child = strings.TrimSuffix(child, "/")
			entry.Path = strings.TrimSuffix(entry.Path, "/")
		}
		if !inside || !validPath(child) || strings.Contains(child, "/") {
			continue
		}
		entry.Path = strings.TrimPrefix(entry.Path, lib.Prefix)
		entries = append(entries, entry)
	}
	list.Entries = entries
	writeJSON(w, http.StatusOK, list)
}

func (m *manager) listTrash(w http.ResponseWriter, r *http.Request, lib library) {
	prefix := lib.Prefix + trashFolder + "/"
	list, err := m.store.list(r.Context(), prefix, "", r.URL.Query().Get("cursor"))
	if err != nil {
		writeStorageError(w, "list trash", err)
		return
	}
	entries := list.Entries[:0]
	for _, entry := range list.Entries {
		id, inside := strings.CutPrefix(entry.Path, prefix)
		if original, ok := originalPath(id); inside && ok {
			entry.TrashID, entry.Path = id, original
			entries = append(entries, entry)
		}
	}
	list.Entries = entries
	writeJSON(w, http.StatusOK, list)
}

func fullKey(lib library, relative string) (string, bool) {
	key := lib.Prefix + relative
	return key, validPath(relative) && len(key) <= 1024
}

func originalPath(trashID string) (string, bool) {
	id, original, ok := strings.Cut(trashID, "/")
	_, err := hex.DecodeString(id)
	return original, ok && len(id) == 32 && err == nil && validPath(original)
}

func (m *manager) getFile(w http.ResponseWriter, r *http.Request, lib library) {
	relative := r.URL.Query().Get("path")
	key, ok := fullKey(lib, relative)
	if !ok {
		writeProblem(w, http.StatusBadRequest, "invalid_path")
		return
	}
	body, size, err := m.store.get(r.Context(), key)
	if err != nil {
		writeStorageError(w, "download", err)
		return
	}
	defer body.Close()
	var reader io.Reader = body
	if r.URL.Query().Get("preview") == "1" {
		if size < 0 || size > maxPreviewBytes {
			writeProblem(w, http.StatusUnsupportedMediaType, "preview_unavailable")
			return
		}
		buffer := bufio.NewReader(body)
		header, _ := buffer.Peek(512)
		contentType := http.DetectContentType(header)
		switch contentType {
		case "image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp":
			w.Header().Set("Content-Type", contentType)
		default:
			writeProblem(w, http.StatusUnsupportedMediaType, "preview_unavailable")
			return
		}
		reader = buffer
	} else {
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Header().Set("Content-Disposition", mime.FormatMediaType("attachment", map[string]string{"filename": path.Base(relative)}))
	}
	if size >= 0 {
		w.Header().Set("Content-Length", strconv.FormatInt(size, 10))
	}
	if _, err := io.Copy(w, reader); err != nil {
		log.Print("Cloud download interrupted")
		panic(http.ErrAbortHandler)
	}
}

func (m *manager) putFile(w http.ResponseWriter, r *http.Request, lib library) {
	relative := r.URL.Query().Get("path")
	key, ok := fullKey(lib, relative)
	if !ok {
		writeProblem(w, http.StatusBadRequest, "invalid_path")
		return
	}
	etag, absent := r.Header.Get("If-Match"), r.Header.Get("If-None-Match")
	if !(etag == "" && absent == "*" || validETag(etag) && absent == "") {
		writeProblem(w, http.StatusPreconditionRequired, "condition_required")
		return
	}
	if r.ContentLength > maxUploadBytes {
		writeProblem(w, http.StatusRequestEntityTooLarge, "file_too_large")
		return
	}

	ctx := r.Context()
	select {
	case m.uploadSlots <- struct{}{}:
		defer func() { <-m.uploadSlots }()
	case <-ctx.Done():
		return
	}

	file, err := os.CreateTemp("", "legado-cloud-upload-*")
	if err != nil {
		writeProblem(w, http.StatusInternalServerError, "staging_failed")
		return
	}
	defer os.Remove(file.Name())
	defer file.Close()
	size, err := io.Copy(file, http.MaxBytesReader(w, r.Body, maxUploadBytes))
	if err != nil {
		var limit *http.MaxBytesError
		if errors.As(err, &limit) {
			writeProblem(w, http.StatusRequestEntityTooLarge, "file_too_large")
		} else {
			writeProblem(w, http.StatusBadRequest, "upload_incomplete")
		}
		return
	}
	if _, err := file.Seek(0, io.SeekStart); err != nil {
		writeProblem(w, http.StatusInternalServerError, "staging_failed")
		return
	}

	unlock := m.keyLocks.lock(key)
	defer unlock()
	if ctx.Err() != nil {
		return
	}
	if etag == "" {
		if err := m.requireVacant(ctx, key); err != nil {
			writeStorageError(w, "upload", err)
			return
		}
	} else {
		source, err := m.requireVersion(ctx, key, etag)
		if err == nil {
			var archive string
			archive, err = trashKey(lib, relative)
			if err == nil {
				err = m.copyVerified(ctx, source, archive)
			}
		}
		if err != nil {
			writeStorageError(w, "archive for replacement", err)
			return
		}
	}
	if err := m.store.put(ctx, key, file, size, etag); err != nil {
		writeStorageError(w, "upload", err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

type mutation struct {
	Path        string
	Destination string
	ETag        string
	TrashID     string
}

func (m *manager) mutate(action string) func(http.ResponseWriter, *http.Request, library) {
	return func(w http.ResponseWriter, r *http.Request, lib library) {
		var request mutation
		if !decodeBody(w, r, &request) {
			return
		}
		if !validETag(request.ETag) {
			writeProblem(w, http.StatusPreconditionRequired, "condition_required")
			return
		}
		var source, destination string
		var valid bool
		switch action {
		case "move", "trash":
			source, valid = fullKey(lib, request.Path)
			if valid && action == "move" {
				destination, valid = fullKey(lib, request.Destination)
				valid = valid && source != destination
			} else if valid {
				var err error
				destination, err = trashKey(lib, request.Path)
				if err != nil {
					writeStorageError(w, action, err)
					return
				}
			}
		case "restore", "purge":
			var original string
			original, valid = originalPath(request.TrashID)
			source = lib.Prefix + trashFolder + "/" + request.TrashID
			destination = lib.Prefix + original
			valid = valid && len(source) <= 1024
		}
		if !valid {
			writeProblem(w, http.StatusBadRequest, "invalid_path")
			return
		}
		unlock := m.keyLocks.lock(source, destination)
		defer unlock()
		ctx := r.Context()
		item, err := m.requireVersion(ctx, source, request.ETag)
		if err != nil {
			writeStorageError(w, action, err)
			return
		}
		if action == "purge" {
			if err := m.store.remove(ctx, source, item.ETag); err != nil {
				writeStorageError(w, action, err)
				return
			}
		} else {
			if err := m.copyVerified(ctx, item, destination); err != nil {
				writeStorageError(w, action, err)
				return
			}
			if _, err := m.requireVersion(ctx, source, item.ETag); err != nil {
				writeProblem(w, http.StatusConflict, "copy_kept")
				return
			}
			if err := m.store.remove(ctx, source, item.ETag); err != nil {
				log.Printf("Cloud %s: copy verified, source deletion unconfirmed (%s)", action, storageErrorCode(err))
				writeProblem(w, http.StatusConflict, "copy_kept")
				return
			}
		}
		w.WriteHeader(http.StatusNoContent)
	}
}

var (
	errChanged = errors.New("object changed")
	errExists  = errors.New("destination exists")
	errPath    = errors.New("object key is too long")
	errTooBig  = errors.New("object exceeds CopyObject size limit")
)

func (m *manager) requireVersion(ctx context.Context, key, etag string) (object, error) {
	info, err := m.store.head(ctx, key)
	if err == nil && info.ETag != etag {
		err = errChanged
	}
	return info, err
}

func (m *manager) requireVacant(ctx context.Context, key string) error {
	_, err := m.store.head(ctx, key)
	if err == nil {
		return errExists
	}
	if storageStatus(err) == http.StatusNotFound {
		return nil
	}
	return err
}

func (m *manager) copyVerified(ctx context.Context, source object, destination string) error {
	if source.Size > maxCopyBytes {
		return errTooBig
	}
	if err := m.requireVacant(ctx, destination); err != nil {
		return err
	}
	etag, err := m.store.copy(ctx, source.Path, destination, source.ETag)
	if err != nil {
		return err
	}
	copied, err := m.store.head(ctx, destination)
	if err != nil || copied.ETag != etag || copied.Size != source.Size {
		return errors.New("S3 copy could not be verified")
	}
	return nil
}

func trashKey(lib library, relative string) (string, error) {
	var id [16]byte
	if _, err := rand.Read(id[:]); err != nil {
		return "", err
	}
	key := fmt.Sprintf("%s%s/%x/%s", lib.Prefix, trashFolder, id, relative)
	if len(key) > 1024 {
		return "", errPath
	}
	return key, nil
}

func validETag(value string) bool {
	if value == "" || len(value) > 255 || value == "*" {
		return false
	}
	for _, r := range value {
		if r < '!' || r > '~' || r == ',' || r == '*' {
			return false
		}
	}
	return true
}

func decodeBody(w http.ResponseWriter, r *http.Request, value any) bool {
	media, _, _ := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if media != "application/json" {
		writeProblem(w, http.StatusUnsupportedMediaType, "invalid_request")
		return false
	}
	reader := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16<<10))
	reader.DisallowUnknownFields()
	if reader.Decode(value) != nil || reader.Decode(new(any)) != io.EOF {
		writeProblem(w, http.StatusBadRequest, "invalid_request")
		return false
	}
	return true
}

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(value)
}

func writeProblem(w http.ResponseWriter, status int, code string) {
	writeJSON(w, status, map[string]string{"error": code})
}

func writeStorageError(w http.ResponseWriter, operation string, err error) {
	status := storageStatus(err)
	switch {
	case errors.Is(err, errPath):
		writeProblem(w, http.StatusBadRequest, "invalid_path")
	case errors.Is(err, errTooBig):
		writeProblem(w, http.StatusRequestEntityTooLarge, "copy_too_large")
	case errors.Is(err, errExists):
		writeProblem(w, http.StatusConflict, "destination_exists")
	case errors.Is(err, errChanged) || status == http.StatusPreconditionFailed || status == http.StatusConflict:
		writeProblem(w, http.StatusConflict, "object_changed")
	case status == http.StatusNotFound:
		writeProblem(w, http.StatusNotFound, "not_found")
	default:
		log.Printf("Cloud %s failed (%s)", operation, storageErrorCode(err))
		writeProblem(w, http.StatusBadGateway, "storage_error")
	}
}
