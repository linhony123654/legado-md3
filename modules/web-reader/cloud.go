package main

import (
	"bytes"
	"context"
	"errors"
	"io"
	"net/http"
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

func readObject(ctx context.Context, store objectStore, key string, limit int64) ([]byte, string, error) {
	body, tag, err := store.open(ctx, key)
	if err != nil {
		return nil, "", err
	}
	defer body.Close()
	data, err := readLimit(body, limit)
	return data, tag, err
}
