package config

import (
	"fmt"
	"os"
	"strings"
	"time"
)

// Config holds all runtime configuration for the BFF. Everything is supplied
// through environment variables so it maps cleanly onto a Kubernetes
// Deployment and ExternalSecret.
type Config struct {
	Addr        string
	MetricsAddr string
	PublicURL   string
	LogLevel    string
	Timezone    string

	DatabaseURL string
	RedisURL    string

	DispatcharrURL    string
	DispatcharrAPIKey string

	RecordingsRoot   string
	RecordingsPrefix string

	OIDCIssuer   string
	OIDCClientID string
	OIDCScopes   []string
	AdminGroups  []string
	AdminRoles   []string
	UserInfoTTL  time.Duration

	SessionSecret string
	WebhookToken  string

	// DevAuthSub enables a local-only bearer token ("dev") that bypasses
	// Pocket ID. Never set this in a deployed environment.
	DevAuthSub   string
	DevAuthName  string
	DevAuthAdmin bool

	MaxGuideSpan  time.Duration
	MaxStreamAge  time.Duration
	MaxRecordPlay time.Duration
}

func Load() (Config, error) {
	c := Config{
		Addr:              env("TV_ADDR", ":8080"),
		MetricsAddr:       env("TV_METRICS_ADDR", ":9090"),
		PublicURL:         strings.TrimRight(os.Getenv("TV_PUBLIC_URL"), "/"),
		LogLevel:          env("TV_LOG_LEVEL", "info"),
		Timezone:          env("TV_TIMEZONE", "America/Chicago"),
		DatabaseURL:       os.Getenv("TV_DATABASE_URL"),
		RedisURL:          os.Getenv("TV_REDIS_URL"),
		DispatcharrURL:    strings.TrimRight(env("TV_DISPATCHARR_URL", "http://dispatcharr.media.svc.cluster.local:9191"), "/"),
		DispatcharrAPIKey: os.Getenv("TV_DISPATCHARR_API_KEY"),
		RecordingsRoot:    env("TV_RECORDINGS_ROOT", "/recordings"),
		RecordingsPrefix:  env("TV_RECORDINGS_PREFIX", "/data/recordings"),
		OIDCIssuer:        strings.TrimRight(os.Getenv("TV_OIDC_ISSUER"), "/"),
		OIDCClientID:      os.Getenv("TV_OIDC_CLIENT_ID"),
		OIDCScopes:        splitList(env("TV_OIDC_SCOPES", "openid profile email groups offline_access")),
		AdminGroups:       splitList(env("TV_ADMIN_GROUPS", "Administrators,admins,admin")),
		AdminRoles:        splitList(env("TV_ADMIN_ROLES", "admin")),
		UserInfoTTL:       envDuration("TV_USERINFO_CACHE_TTL", 5*time.Minute),
		SessionSecret:     os.Getenv("TV_SESSION_SECRET"),
		WebhookToken:      os.Getenv("TV_WEBHOOK_TOKEN"),
		DevAuthSub:        os.Getenv("TV_DEV_AUTH_SUB"),
		DevAuthName:       env("TV_DEV_AUTH_NAME", "Dev User"),
		DevAuthAdmin:      envBool("TV_DEV_AUTH_ADMIN", true),
		MaxGuideSpan:      envDuration("TV_MAX_GUIDE_SPAN", 24*time.Hour),
		MaxStreamAge:      envDuration("TV_MAX_STREAM_AGE", 6*time.Hour),
		MaxRecordPlay:     envDuration("TV_MAX_RECORDING_PLAY_AGE", 12*time.Hour),
	}

	if c.DispatcharrAPIKey == "" {
		return c, fmt.Errorf("TV_DISPATCHARR_API_KEY is required")
	}
	if c.DevAuthSub == "" {
		if c.OIDCIssuer == "" || c.OIDCClientID == "" {
			return c, fmt.Errorf("TV_OIDC_ISSUER and TV_OIDC_CLIENT_ID are required unless TV_DEV_AUTH_SUB is set")
		}
		if c.SessionSecret == "" {
			return c, fmt.Errorf("TV_SESSION_SECRET is required")
		}
	} else if c.SessionSecret == "" {
		return c, fmt.Errorf("TV_SESSION_SECRET is required even with dev auth")
	}
	return c, nil
}

func env(key, fallback string) string {
	if v, ok := os.LookupEnv(key); ok && strings.TrimSpace(v) != "" {
		return strings.TrimSpace(v)
	}
	return fallback
}

func envDuration(key string, fallback time.Duration) time.Duration {
	v := os.Getenv(key)
	if v == "" {
		return fallback
	}
	d, err := time.ParseDuration(v)
	if err != nil {
		return fallback
	}
	return d
}

func envBool(key string, fallback bool) bool {
	v := strings.ToLower(strings.TrimSpace(os.Getenv(key)))
	if v == "" {
		return fallback
	}
	return v == "1" || v == "true" || v == "yes" || v == "on"
}

func splitList(v string) []string {
	parts := strings.Split(v, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		p = strings.TrimSpace(p)
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}
