package main

import (
	"context"
	"errors"
	"io"
	"log"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
	"github.com/aws/aws-sdk-go-v2/aws/retry"
	"github.com/aws/aws-sdk-go-v2/credentials"
	"github.com/aws/aws-sdk-go-v2/service/s3"
	"github.com/aws/smithy-go"
	smithyhttp "github.com/aws/smithy-go/transport/http"
)

type object struct {
	Path      string `json:"path"`
	Size      int64  `json:"size"`
	Modified  int64  `json:"modified"`
	ETag      string `json:"etag,omitempty"`
	Directory bool   `json:"directory"`
	TrashID   string `json:"trashId,omitempty"`
}

type page struct {
	Entries []object `json:"entries"`
	Cursor  string   `json:"cursor,omitempty"`
}

type objectStore interface {
	list(context.Context, string, string, string) (page, error)
	head(context.Context, string) (object, error)
	get(context.Context, string) (io.ReadCloser, int64, error)
	getRange(context.Context, string, string) (io.ReadCloser, int64, string, int, error)
	put(context.Context, string, io.ReadSeeker, int64, string) error
	copy(context.Context, string, string, string) (string, error)
	remove(context.Context, string, string) error
}

type s3Store struct {
	readClient  *s3.Client
	writeClient *s3.Client
	bucket      *string
}

func newS3Store(cfg config, access, secret, session string) *s3Store {
	baseOpts := func(r aws.Retryer) s3.Options {
		return s3.Options{
			Region:                     cfg.Region,
			Credentials:                credentials.NewStaticCredentialsProvider(access, secret, session),
			BaseEndpoint:               aws.String(cfg.Endpoint),
			UsePathStyle:               cfg.PathStyle,
			RequestChecksumCalculation: aws.RequestChecksumCalculationWhenRequired,
			ResponseChecksumValidation: aws.ResponseChecksumValidationWhenRequired,
			Retryer:                    r,
			HTTPClient: &http.Client{
				Timeout:       10 * time.Minute,
				CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
			},
		}
	}
	readClient := s3.New(baseOpts(retry.NewStandard(func(o *retry.StandardOptions) { o.MaxAttempts = 3 })))
	// Retrying an ambiguous write response could reapply a mutation with a different outcome.
	writeClient := s3.New(baseOpts(aws.NopRetryer{}))
	return &s3Store{readClient: readClient, writeClient: writeClient, bucket: aws.String(cfg.Bucket)}
}

func (s *s3Store) list(ctx context.Context, prefix, delimiter, cursor string) (page, error) {
	input := &s3.ListObjectsV2Input{
		Bucket: s.bucket, Prefix: aws.String(prefix), MaxKeys: aws.Int32(200),
		EncodingType: "url",
	}
	if delimiter != "" {
		input.Delimiter = aws.String(delimiter)
	}
	if cursor != "" {
		input.ContinuationToken = aws.String(cursor)
	}
	list, err := s.readClient.ListObjectsV2(ctx, input)
	if err != nil {
		return page{}, err
	}
	decode := func(value string) (string, error) {
		if list.EncodingType == "url" {
			return url.QueryUnescape(value)
		}
		return value, nil
	}

	result := page{Entries: make([]object, 0, len(list.Contents)+len(list.CommonPrefixes))}
	for _, folder := range list.CommonPrefixes {
		key, err := decode(aws.ToString(folder.Prefix))
		if err != nil {
			return page{}, err
		}
		result.Entries = append(result.Entries, object{Path: key, Directory: true})
	}
	for _, entry := range list.Contents {
		key, err := decode(aws.ToString(entry.Key))
		if err != nil {
			return page{}, err
		}
		result.Entries = append(result.Entries, object{
			Path: key, Size: aws.ToInt64(entry.Size), ETag: aws.ToString(entry.ETag), Modified: millis(entry.LastModified),
		})
	}
	if aws.ToBool(list.IsTruncated) {
		result.Cursor = aws.ToString(list.NextContinuationToken)
		if result.Cursor == "" || result.Cursor == cursor {
			return page{}, errors.New("S3 returned an invalid continuation token")
		}
	}
	return result, nil
}

func (s *s3Store) head(ctx context.Context, key string) (object, error) {
	result, err := s.readClient.HeadObject(ctx, &s3.HeadObjectInput{Bucket: s.bucket, Key: aws.String(key)})
	if err != nil {
		return object{}, err
	}
	return object{Path: key, Size: aws.ToInt64(result.ContentLength), ETag: aws.ToString(result.ETag), Modified: millis(result.LastModified)}, nil
}

func (s *s3Store) get(ctx context.Context, key string) (io.ReadCloser, int64, error) {
	body, size, _, _, err := s.getRange(ctx, key, "")
	return body, size, err
}

func (s *s3Store) getRange(ctx context.Context, key, byteRange string) (io.ReadCloser, int64, string, int, error) {
	input := &s3.GetObjectInput{Bucket: s.bucket, Key: aws.String(key)}
	if strings.TrimSpace(byteRange) != "" {
		input.Range = aws.String(strings.TrimSpace(byteRange))
	}
	result, err := s.readClient.GetObject(ctx, input)
	if err != nil {
		return nil, -1, "", 0, err
	}
	size := int64(-1)
	if result.ContentLength != nil {
		size = *result.ContentLength
	}
	contentRange := aws.ToString(result.ContentRange)
	status := http.StatusOK
	if contentRange != "" {
		status = http.StatusPartialContent
	}
	return result.Body, size, contentRange, status, nil
}

func (s *s3Store) put(ctx context.Context, key string, input io.ReadSeeker, length int64, etag string) error {
	request := &s3.PutObjectInput{
		Bucket: s.bucket, Key: aws.String(key), Body: input, ContentLength: aws.Int64(length),
		ContentType: aws.String("application/octet-stream"),
	}
	if etag == "" {
		request.IfNoneMatch = aws.String("*")
	} else {
		request.IfMatch = aws.String(etag)
	}
	_, err := s.writeClient.PutObject(ctx, request)
	return err
}

func isUnsupportedConditional(err error) bool {
	code := storageErrorCode(err)
	return storageStatus(err) == http.StatusNotImplemented || strings.EqualFold(code, "NotImplemented")
}

func (s *s3Store) copy(ctx context.Context, source, destination, etag string) (string, error) {
	// CopySource is an encoded bucket/object path, including reserved characters in the object name.
	segments := strings.Split(*s.bucket+"/"+source, "/")
	for index, segment := range segments {
		segments[index] = strings.ReplaceAll(url.QueryEscape(segment), "+", "%20")
	}
	copySource := strings.Join(segments, "/")
	result, err := s.writeClient.CopyObject(ctx, &s3.CopyObjectInput{
		Bucket: s.bucket, Key: aws.String(destination), CopySource: aws.String(copySource),
		CopySourceIfMatch: aws.String(etag), IfNoneMatch: aws.String("*"),
	})
	if err != nil && isUnsupportedConditional(err) {
		log.Printf("Cloud copy: provider does not implement conditional IfNoneMatch, falling back (%s)", storageErrorCode(err))
		result, err = s.writeClient.CopyObject(ctx, &s3.CopyObjectInput{
			Bucket: s.bucket, Key: aws.String(destination), CopySource: aws.String(copySource),
			CopySourceIfMatch: aws.String(etag),
		})
	}
	if err != nil {
		return "", err
	}
	if result.CopyObjectResult == nil || aws.ToString(result.CopyObjectResult.ETag) == "" {
		return "", errors.New("S3 did not confirm the copy")
	}
	return *result.CopyObjectResult.ETag, nil
}

func (s *s3Store) remove(ctx context.Context, key, etag string) error {
	_, err := s.writeClient.DeleteObject(ctx, &s3.DeleteObjectInput{Bucket: s.bucket, Key: aws.String(key), IfMatch: aws.String(etag)})
	if err != nil && isUnsupportedConditional(err) {
		log.Printf("Cloud delete: provider does not implement conditional IfMatch, falling back (%s)", storageErrorCode(err))
		_, err = s.writeClient.DeleteObject(ctx, &s3.DeleteObjectInput{Bucket: s.bucket, Key: aws.String(key)})
	}
	return err
}

func millis(when *time.Time) int64 {
	if when == nil {
		return 0
	}
	return when.UnixMilli()
}

func storageStatus(err error) int {
	var response *smithyhttp.ResponseError
	if errors.As(err, &response) {
		return response.HTTPStatusCode()
	}
	return 0
}

func storageErrorCode(err error) string {
	var api smithy.APIError
	if errors.As(err, &api) {
		return api.ErrorCode()
	}
	return strconv.Itoa(storageStatus(err))
}
