package main

import (
	"slices"
	"strings"
	"sync"
	"time"
)

const (
	maxCachedTOCs = 32
	maxTOCBytes   = 32 << 20
)

type recentTOC struct {
	chapters []Chapter
	at       time.Time // start of the fetch, used to order concurrent refreshes
}

type cachedTOC struct {
	recentTOC
	id      string
	expires time.Time
	size    int64
}

type tocCache struct {
	mu      sync.Mutex
	entries []cachedTOC // oldest insertion first
	bytes   int64
}

func (c *tocCache) load(id string, now time.Time) (recentTOC, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	for _, entry := range c.entries {
		if entry.id == id && len(entry.chapters) > 0 && now.Before(entry.expires) {
			return entry.recentTOC, true
		}
	}
	return recentTOC{}, false
}

func (c *tocCache) store(id string, result recentTOC, now time.Time) {
	// 64 bytes covers the Chapter struct on supported architectures. Copy its
	// strings so a short extracted title cannot retain an entire source response.
	size := 64 * int64(len(result.chapters))
	for _, chapter := range result.chapters {
		size += int64(len(chapter.Title)) + int64(len(chapter.URL)) + int64(len(chapter.BaseURL))
		if size > maxTOCBytes {
			break
		}
	}
	if size > maxTOCBytes {
		// Remember the refresh timestamp without retaining the oversized catalogue.
		// An older overlapping fetch cannot put stale chapters back in its place.
		result.chapters = nil
		size = 0
	} else {
		chapters := make([]Chapter, len(result.chapters))
		for index, chapter := range result.chapters {
			chapter.Title = strings.Clone(chapter.Title)
			chapter.URL = strings.Clone(chapter.URL)
			if index > 0 && chapter.BaseURL == chapters[index-1].BaseURL {
				chapter.BaseURL = chapters[index-1].BaseURL
			} else {
				chapter.BaseURL = strings.Clone(chapter.BaseURL)
			}
			chapters[index] = chapter
		}
		result.chapters = chapters
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	for _, entry := range c.entries {
		if entry.id == id && entry.at.After(result.at) {
			return
		}
	}
	c.entries = slices.DeleteFunc(c.entries, func(entry cachedTOC) bool {
		drop := entry.id == id || !now.Before(entry.expires)
		if drop {
			c.bytes -= entry.size
		}
		return drop
	})
	for len(c.entries) >= maxCachedTOCs || c.bytes+size > maxTOCBytes {
		c.bytes -= c.entries[0].size
		c.entries = slices.Delete(c.entries, 0, 1)
	}

	c.entries = append(c.entries, cachedTOC{result, id, now.Add(time.Minute), size})
	c.bytes += size
}
