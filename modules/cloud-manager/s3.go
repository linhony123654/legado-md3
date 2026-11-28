package main

import (
	"context"
	"errors"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/aws/aws-sdk-go-v2/aws"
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
	put(context.Context, string, io.ReadSeeker, int64, string) error
	copy(context.Context, string, string, string) (string, error)
	remove(context.Context, string, string) error
}

type s3Store struct {
	client *s3.Client
	bucket *string
}

func newS3Store(cfg config, access, secret, session string) *s3Store {
	client := s3.New(s3.Options{
		Region:                     cfg.Region,
		Credentials:                credentials.NewStaticCredentialsProvider(access, secret, session),
		BaseEndpoint:               aws.String(cfg.Endpoint),
		UsePathStyle:               cfg.PathStyle,
		RequestChecksumCalculation: aws.RequestChecksumCalculationWhenRequired,
		ResponseChecksumValidation: aws.ResponseChecksumValidationWhenRequired,
		// Retrying an ambiguous response could reapply a mutation with a different outcome.
		Retryer: aws.NopRetryer{},
		HTTPClient: &http.Client{
			Timeout:       10 * time.Minute,
			CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
		},
	})
	return &s3Store{client, aws.String(cfg.Bucket)}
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
	list, err := s.client.ListObjectsV2(ctx, input)
	if err != nil {
		return page{}, err
	}
	decode := func(value string) (string, error) {
		if list.EncodingType == "url" {
			return url.PathUnescape(value)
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
	result, err := s.client.HeadObject(ctx, &s3.HeadObjectInput{Bucket: s.bucket, Key: aws.String(key)})
	if err != nil {
		return object{}, err
	}
	return object{Path: key, Size: aws.ToInt64(result.ContentLength), ETag: aws.ToString(result.ETag), Modified: millis(result.LastModified)}, nil
}

func (s *s3Store) get(ctx context.Context, key string) (io.ReadCloser, int64, error) {
	result, err := s.client.GetObject(ctx, &s3.GetObjectInput{Bucket: s.bucket, Key: aws.String(key)})
	if err != nil {
		return nil, -1, err
	}
	size := int64(-1)
	if result.ContentLength != nil {
		size = *result.ContentLength
	}
	return result.Body, size, nil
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
	_, err := s.client.PutObject(ctx, request)
	return err
}

func (s *s3Store) copy(ctx context.Context, source, destination, etag string) (string, error) {
	// CopySource is an encoded bucket/object path, including reserved characters in the object name.
	segments := strings.Split(*s.bucket+"/"+source, "/")
	for index, segment := range segments {
		segments[index] = strings.ReplaceAll(url.QueryEscape(segment), "+", "%20")
	}
	result, err := s.client.CopyObject(ctx, &s3.CopyObjectInput{
		Bucket: s.bucket, Key: aws.String(destination), CopySource: aws.String(strings.Join(segments, "/")),
		CopySourceIfMatch: aws.String(etag), IfNoneMatch: aws.String("*"),
	})
	if err != nil {
		return "", err
	}
	if result.CopyObjectResult == nil || aws.ToString(result.CopyObjectResult.ETag) == "" {
		return "", errors.New("S3 did not confirm the copy")
	}
	return *result.CopyObjectResult.ETag, nil
}

func (s *s3Store) remove(ctx context.Context, key, etag string) error {
	_, err := s.client.DeleteObject(ctx, &s3.DeleteObjectInput{Bucket: s.bucket, Key: aws.String(key), IfMatch: aws.String(etag)})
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
