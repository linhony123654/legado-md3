package main

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"path"
	"strings"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/credentials"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	smithyhttp "github.com/aws/smithy-go/transport/http"
)

type objectStore interface {
	open(context.Context, string) (io.ReadCloser, string, error)
	put(context.Context, string, []byte, string) error
}

type s3Config struct {
	Endpoint  string `json:"endpoint"`
	Region    string `json:"region"`
	Bucket    string `json:"bucket"`
	Prefix    string `json:"prefix"`
	PathStyle bool   `json:"pathStyle"`
}

type webdavConfig struct {
	URL           string `json:"url"`
	Username      string `json:"username"`
	PasswordEnv   string `json:"passwordEnv"`
	AllowWeakEtag bool   `json:"allowWeakEtag"`
}

type cloudObjects struct {
	client *s3.Client
	bucket *string
	prefix string
}

var errPrecondition = errors.New("cloud object revision changed")

func newObjects(config s3Config, access, secret, session string) objectStore {
	client := s3.New(s3.Options{
		Region: config.Region, Credentials: credentials.NewStaticCredentialsProvider(access, secret, session),
		BaseEndpoint: aws.String(config.Endpoint), UsePathStyle: config.PathStyle,
		RequestChecksumCalculation: aws.RequestChecksumCalculationWhenRequired,
		ResponseChecksumValidation: aws.ResponseChecksumValidationWhenRequired,
		Retryer:                    aws.NopRetryer{},
		HTTPClient: &http.Client{
			Timeout:       2 * time.Minute,
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
	})
	prefix := strings.Trim(config.Prefix, "/")
	if prefix != "" {
		prefix += "/"
	}
	return &cloudObjects{client, aws.String(config.Bucket), prefix}
}

func (c *cloudObjects) open(ctx context.Context, key string) (io.ReadCloser, string, error) {
	found, err := c.client.GetObject(ctx, &s3.GetObjectInput{Bucket: c.bucket, Key: aws.String(c.prefix + key)})
	if err != nil {
		var response *smithyhttp.ResponseError
		if errors.As(err, &response) && response.HTTPStatusCode() == http.StatusNotFound {
			return nil, "", errMissing
		}
		return nil, "", err
	}
	return found.Body, aws.ToString(found.ETag), nil
}

func (c *cloudObjects) put(ctx context.Context, key string, data []byte, tag string) error {
	input := &s3.PutObjectInput{Bucket: c.bucket, Key: aws.String(c.prefix + key),
		Body: bytes.NewReader(data), ContentType: aws.String("application/json")}
	if tag == "" {
		input.IfNoneMatch = aws.String("*")
	} else {
		input.IfMatch = aws.String(tag)
	}
	_, err := c.client.PutObject(ctx, input)
	var response *smithyhttp.ResponseError
	if errors.As(err, &response) && (response.HTTPStatusCode() == 412 || response.HTTPStatusCode() == 409) {
		return errPrecondition
	}
	return err
}

type webdavObjects struct {
	client        *http.Client
	baseURL       string
	username      string
	password      string
	allowWeakEtag bool
}

func newWebDavObjects(config webdavConfig, password string) objectStore {
	return &webdavObjects{
		client: &http.Client{
			Timeout:       2 * time.Minute,
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
		baseURL:       strings.TrimRight(config.URL, "/"),
		username:      config.Username,
		password:      password,
		allowWeakEtag: config.AllowWeakEtag,
	}
}

func (w *webdavObjects) targetURL(key string) string {
	parts := strings.Split(strings.TrimLeft(key, "/"), "/")
	escaped := make([]string, len(parts))
	for i, part := range parts {
		escaped[i] = url.PathEscape(part)
	}
	return w.baseURL + "/" + strings.Join(escaped, "/")
}

func (w *webdavObjects) open(ctx context.Context, key string) (io.ReadCloser, string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, w.targetURL(key), nil)
	if err != nil {
		return nil, "", err
	}
	if w.username != "" || w.password != "" {
		req.SetBasicAuth(w.username, w.password)
	}
	resp, err := w.client.Do(req)
	if err != nil {
		return nil, "", err
	}
	if resp.StatusCode == http.StatusNotFound {
		resp.Body.Close()
		return nil, "", errMissing
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		resp.Body.Close()
		return nil, "", fmt.Errorf("webdav GET %d", resp.StatusCode)
	}
	etag := strings.TrimSpace(resp.Header.Get("ETag"))
	if w.allowWeakEtag && (strings.HasPrefix(etag, "W/") || etag == "") {
		// Provide a quoted sentinel tag so callers checking strong ETag format can proceed in compatibility mode.
		etag = `"weak-compat"`
	}
	return resp.Body, etag, nil
}

func (w *webdavObjects) ensureParentDirs(ctx context.Context, key string) error {
	dir := path.Dir(strings.TrimLeft(key, "/"))
	if dir == "." || dir == "/" || dir == "" {
		return nil
	}
	segments := strings.Split(dir, "/")
	current := ""
	for _, seg := range segments {
		if seg == "" {
			continue
		}
		if current == "" {
			current = seg
		} else {
			current += "/" + seg
		}
		req, err := http.NewRequestWithContext(ctx, "MKCOL", w.targetURL(current)+"/", nil)
		if err != nil {
			return err
		}
		if w.username != "" || w.password != "" {
			req.SetBasicAuth(w.username, w.password)
		}
		resp, err := w.client.Do(req)
		if err != nil {
			return err
		}
		resp.Body.Close()
		switch resp.StatusCode {
		case http.StatusCreated, http.StatusOK, http.StatusNoContent,
			http.StatusMovedPermanently, http.StatusForbidden,
			http.StatusMethodNotAllowed, http.StatusConflict:
			continue
		default:
			return fmt.Errorf("webdav MKCOL %d", resp.StatusCode)
		}
	}
	return nil
}

func (w *webdavObjects) put(ctx context.Context, key string, data []byte, tag string) error {
	if err := w.ensureParentDirs(ctx, key); err != nil {
		return err
	}
	send := func(withCondition bool) (int, error) {
		req, err := http.NewRequestWithContext(ctx, http.MethodPut, w.targetURL(key), bytes.NewReader(data))
		if err != nil {
			return 0, err
		}
		req.Header.Set("Content-Type", "application/json")
		if w.username != "" || w.password != "" {
			req.SetBasicAuth(w.username, w.password)
		}
		if withCondition {
			if tag == "" {
				req.Header.Set("If-None-Match", "*")
			} else if tag != `"weak-compat"` {
				req.Header.Set("If-Match", tag)
			}
		}
		resp, err := w.client.Do(req)
		if err != nil {
			return 0, err
		}
		resp.Body.Close()
		return resp.StatusCode, nil
	}
	code, err := send(true)
	if err != nil {
		return err
	}
	if w.allowWeakEtag && (code == http.StatusMethodNotAllowed || code == http.StatusPreconditionRequired || code == http.StatusNotImplemented) {
		code, err = send(false)
		if err != nil {
			return err
		}
	}
	if code == http.StatusPreconditionFailed || code == http.StatusConflict {
		return errPrecondition
	}
	if code < 200 || code >= 300 {
		return fmt.Errorf("webdav PUT %d", code)
	}
	return nil
}

func readObject(ctx context.Context, store objectStore, key string, limit int64) ([]byte, string, error) {
	body, tag, err := store.open(ctx, key)
	if err != nil {
		return nil, "", err
	}
	defer body.Close()
	data, err := readLimit(body, limit)
	return data, tag, err
}
