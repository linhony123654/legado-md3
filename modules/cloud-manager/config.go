package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/url"
	"os"
	"regexp"
	"strings"
	"unicode"
	"unicode/utf8"
)

const trashFolder = ".legado-trash"

type library struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	Kind   string `json:"kind"`
	Prefix string `json:"-"`
}

type config struct {
	Endpoint  string
	Region    string
	Bucket    string
	PathStyle bool
	Libraries []library
}

var libraryID = regexp.MustCompile(`^[a-z0-9][a-z0-9_-]{0,39}$`)
var tokenFormat = regexp.MustCompile(`^[A-Za-z0-9_-]{32,128}$`)

func loadConfig(filename string) (config, error) {
	file, err := os.Open(filename)
	if err != nil {
		return config{}, err
	}
	defer file.Close()
	var raw struct {
		Endpoint  string
		Region    string
		Bucket    string
		PathStyle bool
		Libraries []struct {
			ID, Name, Kind, Prefix string
		}
	}
	decoder := json.NewDecoder(io.LimitReader(file, 64<<10))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&raw); err != nil {
		return config{}, err
	}
	if err := decoder.Decode(new(any)); err != io.EOF {
		return config{}, errors.New("configuration must contain a single JSON object")
	}
	endpoint, err := url.Parse(raw.Endpoint)
	if err != nil || endpoint.Hostname() == "" || endpoint.User != nil || endpoint.RawQuery != "" ||
		endpoint.Fragment != "" || (endpoint.Scheme != "https" && !(endpoint.Scheme == "http" && loopback(endpoint.Hostname()))) {
		return config{}, errors.New("endpoint must be an HTTPS S3 URL (HTTP is allowed on loopback for local testing)")
	}
	if raw.Region == "" || raw.Bucket == "" || len(raw.Libraries) == 0 {
		return config{}, errors.New("region, bucket and at least one library are required")
	}

	result := config{Endpoint: strings.TrimRight(raw.Endpoint, "/"), Region: raw.Region, Bucket: raw.Bucket, PathStyle: raw.PathStyle}
	for _, entry := range raw.Libraries {
		prefix := strings.TrimSuffix(entry.Prefix, "/")
		if !libraryID.MatchString(entry.ID) || strings.TrimSpace(entry.Name) == "" ||
			!validPath(prefix) || len(prefix) > 768 {
			return config{}, fmt.Errorf("invalid library configuration for %q", entry.ID)
		}
		switch entry.Kind {
		case "books", "images", "fonts", "files":
		default:
			return config{}, fmt.Errorf("invalid library kind for %q", entry.ID)
		}
		for _, other := range result.Libraries {
			if entry.ID == other.ID || strings.HasPrefix(prefix+"/", other.Prefix) ||
				strings.HasPrefix(other.Prefix, prefix+"/") {
				return config{}, fmt.Errorf("duplicate ID or overlapping prefix for %q", entry.ID)
			}
		}
		result.Libraries = append(result.Libraries, library{entry.ID, entry.Name, entry.Kind, prefix + "/"})
	}
	return result, nil
}

func validPath(path string) bool {
	if path == "" || !utf8.ValidString(path) || len(path) > 1024 {
		return false
	}
	for _, segment := range strings.Split(path, "/") {
		if strings.TrimSpace(segment) == "" || segment == "." || segment == ".." ||
			segment == trashFolder || strings.ContainsRune(segment, '\\') || strings.ContainsFunc(segment, unicode.IsControl) {
			return false
		}
	}
	return true
}

func loopback(host string) bool {
	return strings.EqualFold(host, "localhost") || net.ParseIP(host).IsLoopback()
}
