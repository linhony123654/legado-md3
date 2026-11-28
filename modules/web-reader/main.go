package main

import (
	"context"
	"embed"
	"encoding/json"
	"errors"
	"flag"
	"io/fs"
	"log"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

//go:embed all:web
var embeddedWeb embed.FS

type readerConfig struct {
	Progress     *s3Config `json:"progress"`
	Cache        *s3Config `json:"cache"`
	SourceOrigin string    `json:"sourceOrigin"`
}

func main() {
	listen := flag.String("listen", "127.0.0.1:8788", "HTTP(S) listen address")
	data := flag.String("data", "reader-data", "private directory for the SQLite database")
	configFile := flag.String("config", "", "optional JSON configuration for S3")
	webDir := flag.String("web", "", "optional directory of standalone Vue build assets")
	cert := flag.String("tls-cert", "", "TLS certificate path")
	key := flag.String("tls-key", "", "TLS key path")
	flag.Parse()

	token := os.Getenv("LEGADO_READER_TOKEN")
	if !validToken(token) {
		log.Fatal("set LEGADO_READER_TOKEN to a random URL-safe token of 32–128 characters")
	}
	host, _, err := net.SplitHostPort(*listen)
	if err != nil || (*cert == "") != (*key == "") || *cert == "" && !isLoopback(host) {
		log.Fatal("bind HTTP to loopback or configure a TLS certificate and key")
	}
	var config readerConfig
	if *configFile != "" {
		file, err := os.Open(*configFile)
		if err != nil {
			log.Fatal(err)
		}
		raw, err := readLimit(file, 64<<10)
		file.Close()
		if err != nil {
			log.Fatal(err)
		}
		if err = json.Unmarshal(raw, &config); err != nil {
			log.Fatal("invalid reader configuration")
		}
	}
	if err := os.MkdirAll(*data, 0700); err != nil {
		log.Fatal(err)
	}
	db, err := openStore(filepath.Join(*data, "reader.db"))
	if err != nil {
		log.Fatal(err)
	}
	defer db.Close()

	var web fs.FS
	if *webDir == "" {
		web, err = fs.Sub(embeddedWeb, "web/public")
	} else {
		web = os.DirFS(*webDir)
	}
	if err != nil {
		log.Fatal(err)
	}
	if _, err = fs.Stat(web, "index.html"); err != nil {
		log.Fatal("build the standalone Vue site with pnpm --dir modules/web build:standalone, then build Go again")
	}
	loadStorage := func(config *s3Config) objectStore {
		if config == nil {
			return nil
		}
		endpoint, err := url.Parse(config.Endpoint)
		if err != nil || endpoint.User != nil || endpoint.Hostname() == "" || endpoint.RawQuery != "" || endpoint.Fragment != "" ||
			endpoint.Scheme != "https" && !(endpoint.Scheme == "http" && isLoopback(endpoint.Hostname())) ||
			config.Bucket == "" || config.Region == "" {
			log.Fatal("invalid S3 endpoint, bucket or region")
		}
		access, secret := os.Getenv("AWS_ACCESS_KEY_ID"), os.Getenv("AWS_SECRET_ACCESS_KEY")
		if access == "" || secret == "" {
			log.Fatal("set AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY to use S3")
		}
		return newObjects(*config, access, secret, os.Getenv("AWS_SESSION_TOKEN"))
	}
	reader := newReaderServer(db, newEngine(bookTransport(config.SourceOrigin)), token)
	reader.progress = loadStorage(config.Progress)
	if storage := loadStorage(config.Cache); storage != nil {
		folder, err := os.MkdirTemp("", "legado-web-cache-")
		if err != nil {
			log.Fatal(err)
		}
		defer os.RemoveAll(folder)
		reader.cache = &chapterCache{store: storage, folder: folder}
		defer reader.cache.close()
	}
	lifecycle, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	if reader.progress != nil {
		go reader.retryProgress(lifecycle)
	}
	server := &http.Server{
		Addr: *listen, Handler: reader.handler(web), ReadHeaderTimeout: 8 * time.Second,
		ReadTimeout: 30 * time.Second, WriteTimeout: 2 * time.Minute,
		IdleTimeout: 60 * time.Second, MaxHeaderBytes: 32 << 10,
	}
	shutdownDone := make(chan struct{})
	go func() {
		defer close(shutdownDone)
		<-lifecycle.Done()
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		server.Shutdown(ctx)
	}()
	if *cert == "" {
		log.Printf("Legado Web listening at http://%s", *listen)
		err = server.ListenAndServe()
	} else {
		log.Printf("Legado Web listening at https://%s", *listen)
		err = server.ListenAndServeTLS(*cert, *key)
	}
	if !errors.Is(err, http.ErrServerClosed) {
		log.Fatal(err)
	}
	<-shutdownDone
}

func isLoopback(host string) bool {
	address, err := netip.ParseAddr(host)
	return strings.EqualFold(host, "localhost") || err == nil && address.IsLoopback()
}

func validToken(token string) bool {
	return len(token) >= 32 && len(token) <= 128 && strings.IndexFunc(token, func(r rune) bool {
		return !(r >= 'a' && r <= 'z' || r >= 'A' && r <= 'Z' || r >= '0' && r <= '9' || r == '-' || r == '_')
	}) == -1
}

func bookTransport(allow string) http.RoundTripper {
	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.Proxy = nil
	dialer := &net.Dialer{Timeout: 8 * time.Second}
	transport.DialContext = func(ctx context.Context, network, address string) (net.Conn, error) {
		if allow != "" && address == allow {
			return dialer.DialContext(ctx, network, address)
		}
		host, port, err := net.SplitHostPort(address)
		if err != nil {
			return nil, err
		}
		addresses, err := net.DefaultResolver.LookupNetIP(ctx, "ip", host)
		if err != nil {
			return nil, err
		}
		result := errors.New("the source resolved to a non-public address")
		for _, ip := range addresses {
			ip = ip.Unmap()
			if !ip.IsGlobalUnicast() || ip.IsPrivate() || ip.IsLoopback() ||
				netip.MustParsePrefix("100.64.0.0/10").Contains(ip) {
				continue
			}
			conn, err := dialer.DialContext(ctx, network, net.JoinHostPort(ip.String(), port))
			if err == nil {
				return conn, nil
			}
			result = err
		}
		return nil, result
	}
	return transport
}
