package main

import (
	"context"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/api"
	"github.com/vember31/dispatcharr-tv/server/internal/auth"
	"github.com/vember31/dispatcharr-tv/server/internal/cache"
	"github.com/vember31/dispatcharr-tv/server/internal/config"
	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
	"github.com/vember31/dispatcharr-tv/server/internal/version"
)

func main() {
	cfg, err := config.Load()
	if err != nil {
		slog.Error("invalid configuration", "error", err)
		os.Exit(1)
	}
	logger := newLogger(cfg.LogLevel)
	slog.SetDefault(logger)
	logger.Info("starting dispatcharr-tv bff", "version", version.Version, "commit", version.Commit)

	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGINT, syscall.SIGTERM)
	defer stop()

	startupCtx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()

	var st store.Store
	if cfg.DatabaseURL != "" {
		pg, err := store.NewPostgres(startupCtx, cfg.DatabaseURL)
		if err != nil {
			logger.Error("connect postgres", "error", err)
			os.Exit(1)
		}
		st = pg
		logger.Info("using postgres store")
	} else {
		st = store.NewMemory()
		logger.Warn("TV_DATABASE_URL is empty: using non-durable in-memory store (local development only)")
	}
	defer st.Close()

	c, err := cache.New(cfg.RedisURL, logger)
	if err != nil {
		logger.Error("configure redis", "error", err)
		os.Exit(1)
	}
	defer c.Close()
	if c.RedisEnabled() {
		if err := c.Ping(startupCtx); err != nil {
			logger.Warn("Dragonfly/Redis unreachable at startup; cache will fall back when needed", "error", err)
		} else {
			logger.Info("connected to Dragonfly/Redis")
		}
	} else {
		logger.Warn("TV_REDIS_URL is empty: using in-process cache (local development only)")
	}

	authSvc, err := auth.NewService(startupCtx, auth.Config{
		Issuer:      cfg.OIDCIssuer,
		ClientID:    cfg.OIDCClientID,
		Scopes:      cfg.OIDCScopes,
		AdminGroups: cfg.AdminGroups,
		AdminRoles:  cfg.AdminRoles,
		UserInfoTTL: cfg.UserInfoTTL,
		DevSub:      cfg.DevAuthSub,
		DevName:     cfg.DevAuthName,
		DevAdmin:    cfg.DevAuthAdmin,
	}, c, logger)
	if err != nil {
		logger.Error("configure Pocket ID OIDC", "error", err)
		os.Exit(1)
	}

	ds := dispatcharr.New(cfg.DispatcharrURL, cfg.DispatcharrAPIKey)
	srv := api.New(cfg, logger, st, c, ds, authSvc)

	httpServer := &http.Server{
		Addr:              cfg.Addr,
		Handler:           srv.Handler(),
		ReadHeaderTimeout: 15 * time.Second,
		IdleTimeout:       120 * time.Second,
	}
	metricsServer := &http.Server{
		Addr:              cfg.MetricsAddr,
		Handler:           srv.MetricsHandler(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	errCh := make(chan error, 2)
	go func() {
		logger.Info("api listening", "addr", cfg.Addr)
		if err := httpServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			errCh <- err
		}
	}()
	if cfg.MetricsAddr != "" && cfg.MetricsAddr != "disabled" {
		go func() {
			logger.Info("metrics listening", "addr", cfg.MetricsAddr)
			if err := metricsServer.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
				errCh <- err
			}
		}()
	}

	select {
	case <-ctx.Done():
		logger.Info("shutdown requested")
	case err := <-errCh:
		logger.Error("server error", "error", err)
	}
	shutdownCtx, shutdownCancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer shutdownCancel()
	_ = httpServer.Shutdown(shutdownCtx)
	_ = metricsServer.Shutdown(shutdownCtx)
	logger.Info("stopped")
}

func newLogger(level string) *slog.Logger {
	var lvl slog.Level
	switch strings.ToLower(level) {
	case "debug":
		lvl = slog.LevelDebug
	case "warn":
		lvl = slog.LevelWarn
	case "error":
		lvl = slog.LevelError
	default:
		lvl = slog.LevelInfo
	}
	h := slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: lvl})
	return slog.New(h)
}
