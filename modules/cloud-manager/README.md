# Legado Cloud Manager

`cloud-manager` is a self-hosted S3 proxy and web file manager for Legado-MD3 cloud libraries (books, images, fonts, and general files). It keeps S3 credentials on the server, isolates every library to a dedicated prefix, enforces optimistic concurrency (`If-Match` / `If-None-Match`), and provides a per-library trash bin before permanent deletion.

## Features

- **Prefix-isolated libraries**: Configure independent `books`, `images`, `fonts`, and `files` libraries within a single S3-compatible bucket without exposing raw prefixes to clients.
- **Safe concurrency & atomic workflows**: Per-key locking prevents large uploads from blocking unrelated mutations. Replaces and deletions archive previous versions into `.legado-trash/` before removal.
- **Power-user file operations**: Multi-select batch actions (`move`, `trash`, `restore`, `purge`), folder creation (`mkdir`), recursive folder move/trash, one-click empty trash, server-side recursive search (`?q=`), HTTP `Range` resumable downloads, image thumbnail grid view, and live font specimen preview.
- **Security & reliability**: Constant-time bearer token / HttpOnly `SameSite=Strict` session cookies, per-IP login rate limiting, graceful `SIGINT`/`SIGTERM` shutdown, and unauthenticated `GET /healthz` for container probes.

## Configuration

Copy `cloud-manager.example.json` and adjust your S3 endpoint, bucket, region, and library prefixes:

```json
{
  "endpoint": "https://s3.example.com",
  "region": "us-east-1",
  "bucket": "my-legado-bucket",
  "pathStyle": true,
  "libraries": [
    { "id": "books", "name": "Cloud Books", "kind": "books", "prefix": "legado/books" },
    { "id": "images", "name": "Gallery", "kind": "images", "prefix": "legado/images" },
    { "id": "fonts", "name": "Fonts", "kind": "fonts", "prefix": "legado/fonts" }
  ]
}
```

## Environment Variables

| Variable | Required | Description |
|---|---|---|
| `LEGADO_CLOUD_TOKEN` | Yes | Random URL-safe token (`[A-Za-z0-9_-]{32,128}`) used by browsers and Android clients. |
| `AWS_ACCESS_KEY_ID` | Yes | S3 access key ID. |
| `AWS_SECRET_ACCESS_KEY` | Yes | S3 secret access key. |
| `AWS_SESSION_TOKEN` | No | Optional STS session token. |

## Running Locally

```bash
export LEGADO_CLOUD_TOKEN="$(openssl rand -base64 32 | tr -d '=+/' | cut -c1-40)"
export AWS_ACCESS_KEY_ID="..."
export AWS_SECRET_ACCESS_KEY="..."

go run . -config ./cloud-manager.json -listen 127.0.0.1:8787
```

When binding to a non-loopback address without a TLS-terminating reverse proxy, pass `-tls-cert` and `-tls-key`.

## Container Deployment

See [deploy/compose.yaml](../../deploy/compose.yaml) and [deploy/Dockerfile.cloud-manager](../../deploy/Dockerfile.cloud-manager) for running `cloud-manager` alongside `web-reader` with Docker Compose.

_Updated: 2026-11-28 12:48 +08:00 · Gemini 4 Neon_
