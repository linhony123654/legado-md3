package main

import (
	"context"
	"embed"
	"errors"
	"io/fs"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"
)

//go:embed web
var webAssets embed.FS

func main() {
	filename := os.Getenv("LEGADO_CLOUD_CONFIG")
	if filename == "" {
		filename = "cloud-manager.json"
	}
	cfg, err := loadConfig(filename)
	if err != nil {
		log.Fatal("Cloud configuration: ", err)
	}

	token := os.Getenv("LEGADO_CLOUD_TOKEN")
	if !tokenFormat.MatchString(token) {
		log.Fatal("LEGADO_CLOUD_TOKEN must be a random URL-safe token (32 to 128 characters)")
	}
	access, secret := os.Getenv("AWS_ACCESS_KEY_ID"), os.Getenv("AWS_SECRET_ACCESS_KEY")
	if access == "" || secret == "" {
		log.Fatal("AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY are required")
	}
	addr := os.Getenv("LEGADO_CLOUD_LISTEN")
	if addr == "" {
		addr = "127.0.0.1:8787"
	}
	cert, key := os.Getenv("LEGADO_CLOUD_TLS_CERT"), os.Getenv("LEGADO_CLOUD_TLS_KEY")
	host, _, err := net.SplitHostPort(addr)
	if err != nil || (cert == "") != (key == "") || (cert == "" && !loopback(host)) {
		log.Fatal("Configure a loopback listen address or set both TLS certificate and key for network access")
	}

	assets, err := fs.Sub(webAssets, "web")
	if err != nil {
		log.Fatal(err)
	}
	manager := newManager(newS3Store(cfg, access, secret, os.Getenv("AWS_SESSION_TOKEN")), cfg.Libraries, token)
	server := &http.Server{
		Addr: addr, Handler: manager.handler(assets),
		ReadHeaderTimeout: 8 * time.Second,
		ReadTimeout:       8 * time.Minute,
		WriteTimeout:      15 * time.Minute,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    32 << 10,
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		<-ctx.Done()
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		if shutdownErr := server.Shutdown(shutdownCtx); shutdownErr != nil {
			log.Printf("Graceful shutdown error: %v", shutdownErr)
		}
	}()
	if cert != "" {
		log.Printf("Legado cloud files at https://%s", addr)
		err = server.ListenAndServeTLS(cert, key)
	} else {
		log.Printf("Legado cloud files at http://%s", addr)
		err = server.ListenAndServe()
	}
	if !errors.Is(err, http.ErrServerClosed) {
		log.Fatal(err)
	}
}
