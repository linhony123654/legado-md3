package main

import (
	"archive/zip"
	"context"
	"crypto/md5"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path"
	"slices"
	"strings"
	"sync"
	"time"
	"unicode"
)

type cacheEntry struct {
	Book
	Mode             string `json:"mode"`
	ZIPFileName      string `json:"zipFileName"`
	ManifestFileName string `json:"manifestFileName"`
	UpdatedAt        int64  `json:"updatedAt"`
}

type cacheIndex struct {
	Version int          `json:"version"`
	Items   []cacheEntry `json:"items"`
}

type cacheManifest struct {
	Book
	Version  int       `json:"version"`
	Chapters []Chapter `json:"chapters"`
}

const maxCachedArchives = 4

type cachedArchive struct {
	key        string
	file       string
	entry      cacheEntry
	manifest   cacheManifest
	prefix     string
	hasMeta    bool
	chapterMap map[string]Chapter
}

type archiveInflight struct {
	done  chan struct{}
	entry *cachedArchive
	err   error
}

type chapterCache struct {
	store    objectStore
	folder   string
	mu       sync.Mutex
	index    cacheIndex
	loaded   time.Time
	archives []*cachedArchive // LRU order: least recently used first
	inflight map[string]*archiveInflight
}

func (c *chapterCache) close() {
	if c == nil {
		return
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	for _, item := range c.archives {
		_ = os.Remove(item.file)
	}
	c.archives = nil
}

func validObjectName(name string) bool {
	return name != "" && name != "." && name != ".." && !strings.ContainsAny(name, "/\\") &&
		strings.IndexFunc(name, unicode.IsControl) == -1
}

func (c *chapterCache) entries(ctx context.Context) ([]cacheEntry, error) {
	if c == nil || c.store == nil {
		return nil, nil
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if time.Since(c.loaded) < 20*time.Second {
		return c.index.Items, nil
	}
	raw, _, err := readObject(ctx, c.store, "books/cache_index.json", 16<<20)
	if errors.Is(err, errMissing) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var index cacheIndex
	if err = json.Unmarshal(raw, &index); err != nil || index.Version != 1 {
		return nil, errors.New("invalid Legado cloud cache index")
	}
	var entries []cacheEntry
	for _, item := range index.Items {
		if (item.Mode == "" || item.Mode == "BOOK") && item.Origin != "" &&
			httpURL(item.BookURL) && validObjectName(item.ZIPFileName) {
			entries = append(entries, item)
		}
	}
	c.index = cacheIndex{Version: 1, Items: entries}
	c.loaded = time.Now()
	return entries, nil
}

func (c *chapterCache) find(ctx context.Context, book Book) (cacheEntry, error) {
	entries, err := c.entries(ctx)
	if err != nil {
		return cacheEntry{}, err
	}
	var best cacheEntry
	for _, item := range entries {
		if item.BookURL == book.BookURL && item.Origin == book.Origin &&
			(best.ZIPFileName == "" || item.UpdatedAt > best.UpdatedAt) {
			best = item
		}
	}
	if best.ZIPFileName == "" {
		return best, errMissing
	}
	return best, nil
}

func archiveCacheKey(entry cacheEntry) string {
	return fmt.Sprintf("%s#%d", entry.ZIPFileName, entry.UpdatedAt)
}

func (c *chapterCache) ensureArchive(ctx context.Context, entry cacheEntry) (*cachedArchive, error) {
	if !validObjectName(entry.ZIPFileName) {
		return nil, errInvalid
	}
	key := archiveCacheKey(entry)

	c.mu.Lock()
	for i, item := range c.archives {
		if item.key == key {
			if _, statErr := os.Stat(item.file); statErr == nil {
				if i < len(c.archives)-1 {
					c.archives = append(append(c.archives[:i], c.archives[i+1:]...), item)
				}
				c.mu.Unlock()
				return item, nil
			}
			c.archives = append(c.archives[:i], c.archives[i+1:]...)
			break
		}
	}
	if c.inflight == nil {
		c.inflight = make(map[string]*archiveInflight)
	}
	if call, ok := c.inflight[key]; ok {
		c.mu.Unlock()
		select {
		case <-call.done:
			return call.entry, call.err
		case <-ctx.Done():
			return nil, ctx.Err()
		}
	}
	call := &archiveInflight{done: make(chan struct{})}
	c.inflight[key] = call
	c.mu.Unlock()

	item, err := c.downloadArchive(ctx, entry, key)

	c.mu.Lock()
	delete(c.inflight, key)
	if err == nil {
		c.archives = append(c.archives, item)
		for len(c.archives) > maxCachedArchives {
			evicted := c.archives[0]
			c.archives = c.archives[1:]
			_ = os.Remove(evicted.file)
		}
	}
	call.entry, call.err = item, err
	c.mu.Unlock()
	close(call.done)
	return item, err
}

func (c *chapterCache) downloadArchive(ctx context.Context, entry cacheEntry, key string) (*cachedArchive, error) {
	name := entry.ZIPFileName
	if !strings.HasSuffix(strings.ToLower(name), ".zip") {
		name += ".zip"
	}
	body, _, err := c.store.open(ctx, "books/"+name)
	if errors.Is(err, errMissing) && name != entry.ZIPFileName {
		body, _, err = c.store.open(ctx, "books/"+entry.ZIPFileName)
	}
	if err != nil {
		return nil, err
	}
	defer body.Close()
	file, err := os.CreateTemp(c.folder, "legado-cache-*.zip")
	if err != nil {
		return nil, err
	}
	keep := false
	defer func() {
		if !keep {
			_ = os.Remove(file.Name())
		}
	}()
	const maxArchive = 2 << 30
	count, err := io.Copy(file, io.LimitReader(body, maxArchive+1))
	if closeErr := file.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return nil, err
	}
	if count > maxArchive {
		return nil, errors.New("cloud cache archive exceeds size limit")
	}
	archive, err := zip.OpenReader(file.Name())
	if err != nil {
		return nil, err
	}
	defer archive.Close()
	manifest, prefix, metaErr := manifestFromZIP(archive, entry)
	item := &cachedArchive{
		key:   key,
		file:  file.Name(),
		entry: entry,
	}
	if metaErr == nil {
		item.manifest = manifest
		item.prefix = prefix
		item.hasMeta = true
		item.chapterMap = make(map[string]Chapter, len(manifest.Chapters))
		for _, ch := range manifest.Chapters {
			if !ch.Cached || ch.IsVolume {
				continue
			}
			abs := absoluteURL(ch.BaseURL, ch.URL)
			item.chapterMap[abs+"\x00"+strings.TrimSpace(ch.Title)] = ch
		}
	}
	keep = true
	return item, nil
}

func (c *chapterCache) archive(ctx context.Context, entry cacheEntry) (*zip.ReadCloser, error) {
	item, err := c.ensureArchive(ctx, entry)
	if err != nil {
		return nil, err
	}
	return zip.OpenReader(item.file)
}

func (c *chapterCache) manifest(ctx context.Context, entry cacheEntry) (cacheManifest, error) {
	if validObjectName(entry.ManifestFileName) {
		data, _, err := readObject(ctx, c.store, "books/"+entry.ManifestFileName, 16<<20)
		if err == nil {
			if m, err := decodeManifest(data, entry); err == nil {
				return m, nil
			}
		}
	}
	archive, err := c.archive(ctx, entry)
	if err != nil {
		return cacheManifest{}, err
	}
	defer archive.Close()
	manifest, _, err := manifestFromZIP(archive, entry)
	return manifest, err
}

func decodeManifest(data []byte, entry cacheEntry) (cacheManifest, error) {
	var manifest cacheManifest
	if err := json.Unmarshal(data, &manifest); err != nil {
		return manifest, err
	}
	if manifest.Version != 1 || manifest.Origin != entry.Origin || manifest.BookURL != entry.BookURL ||
		len(manifest.Chapters) == 0 || len(manifest.Chapters) > 30000 {
		return manifest, errCatalogue
	}
	slices.SortFunc(manifest.Chapters, func(a, b Chapter) int { return a.Index - b.Index })
	seen := make(map[int]struct{}, len(manifest.Chapters))
	for _, chapter := range manifest.Chapters {
		if chapter.Index < 0 || strings.TrimSpace(chapter.Title) == "" {
			return manifest, errCatalogue
		}
		if _, dup := seen[chapter.Index]; dup {
			return manifest, errCatalogue
		}
		seen[chapter.Index] = struct{}{}
	}
	return manifest, nil
}

func manifestFromZIP(archive *zip.ReadCloser, entry cacheEntry) (cacheManifest, string, error) {
	for _, file := range archive.File {
		if path.Base(file.Name) != "cache_manifest.json" || strings.Count(file.Name, "/") > 1 {
			continue
		}
		data, err := readZipped(file, 16<<20)
		if err != nil {
			return cacheManifest{}, "", err
		}
		manifest, err := decodeManifest(data, entry)
		return manifest, strings.TrimSuffix(file.Name, "cache_manifest.json"), err
	}
	return cacheManifest{}, "", errMissing
}

func readZipped(file *zip.File, limit int64) ([]byte, error) {
	if file.UncompressedSize64 > uint64(limit) || !file.Mode().IsRegular() {
		return nil, errInvalid
	}
	body, err := file.Open()
	if err != nil {
		return nil, err
	}
	defer body.Close()
	return readLimit(body, limit)
}

func md5Middle(value string) string {
	sum := md5.Sum([]byte(value))
	return hex.EncodeToString(sum[4:12])
}

func (c *chapterCache) body(ctx context.Context, entry cacheEntry, chapter Chapter) (string, error) {
	item, err := c.ensureArchive(ctx, entry)
	if err != nil {
		return "", err
	}
	archive, err := zip.OpenReader(item.file)
	if err != nil {
		return "", err
	}
	defer archive.Close()
	prefix := item.prefix
	var matched Chapter
	var ok bool
	if item.hasMeta {
		lookupKey := absoluteURL(chapter.BaseURL, chapter.URL) + "\x00" + strings.TrimSpace(chapter.Title)
		matched, ok = item.chapterMap[lookupKey]
	} else {
		manifest, foundPrefix, metaErr := manifestFromZIP(archive, entry)
		if metaErr != nil {
			return "", metaErr
		}
		prefix = foundPrefix
		targetURL := absoluteURL(chapter.BaseURL, chapter.URL)
		targetTitle := strings.TrimSpace(chapter.Title)
		for _, candidate := range manifest.Chapters {
			if candidate.Cached && !candidate.IsVolume &&
				absoluteURL(candidate.BaseURL, candidate.URL) == targetURL &&
				strings.TrimSpace(candidate.Title) == targetTitle {
				matched, ok = candidate, true
				break
			}
		}
	}
	if !ok {
		return "", errMissing
	}
	absolute := absoluteURL(matched.BaseURL, matched.URL)
	byURL := prefix + "c-" + md5Middle("url|"+absolute) + ".nb"
	byTitle := prefix + fmt.Sprintf("%05d-%s.nb", matched.Index, md5Middle(matched.Title))
	for _, key := range []string{byURL, byTitle} {
		for _, file := range archive.File {
			if file.Name != key {
				continue
			}
			data, err := readZipped(file, 8<<20)
			if err != nil {
				return "", err
			}
			if len(data) != 0 {
				return string(data), nil
			}
		}
	}
	return "", errMissing
}
