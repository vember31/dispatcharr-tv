package api

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"runtime/debug"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/prometheus/client_golang/prometheus"
	"github.com/prometheus/client_golang/prometheus/promhttp"

	"github.com/vember31/dispatcharr-tv/server/internal/auth"
	"github.com/vember31/dispatcharr-tv/server/internal/cache"
	"github.com/vember31/dispatcharr-tv/server/internal/config"
	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
	"github.com/vember31/dispatcharr-tv/server/internal/stream"
	"github.com/vember31/dispatcharr-tv/server/internal/version"
)

type Server struct {
	cfg    config.Config
	logger *slog.Logger
	store  store.Store
	cache  *cache.Cache
	ds     *dispatcharr.Client
	auth   *auth.Service
	signer *stream.Signer

	metrics *metrics
	mux     *http.ServeMux

	liveMu    sync.Mutex
	liveConns map[string]context.CancelFunc
}

type metrics struct {
	registry       *prometheus.Registry
	requestsTotal  *prometheus.CounterVec
	requestLatency *prometheus.HistogramVec
	upstreamErrors *prometheus.CounterVec
	activeStreams  prometheus.Gauge
	cacheOps       *prometheus.CounterVec
}

func newMetrics() *metrics {
	reg := prometheus.NewRegistry()
	m := &metrics{
		registry: reg,
		requestsTotal: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "tv_http_requests_total",
			Help: "HTTP requests handled by the BFF.",
		}, []string{"route", "method", "status"}),
		requestLatency: prometheus.NewHistogramVec(prometheus.HistogramOpts{
			Name:    "tv_http_request_duration_seconds",
			Help:    "HTTP request latency.",
			Buckets: prometheus.DefBuckets,
		}, []string{"route", "method"}),
		upstreamErrors: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "tv_upstream_errors_total",
			Help: "Dispatcharr upstream errors by kind.",
		}, []string{"kind"}),
		activeStreams: prometheus.NewGauge(prometheus.GaugeOpts{
			Name: "tv_active_streams",
			Help: "Live streams currently proxied by this replica.",
		}),
		cacheOps: prometheus.NewCounterVec(prometheus.CounterOpts{
			Name: "tv_cache_ops_total",
			Help: "Cache lookups by result.",
		}, []string{"result"}),
	}
	reg.MustRegister(m.requestsTotal, m.requestLatency, m.upstreamErrors, m.activeStreams, m.cacheOps)
	return m
}

func New(cfg config.Config, logger *slog.Logger, st store.Store, c *cache.Cache, ds *dispatcharr.Client, authSvc *auth.Service) *Server {
	s := &Server{
		cfg:       cfg,
		logger:    logger,
		store:     st,
		cache:     c,
		ds:        ds,
		auth:      authSvc,
		signer:    stream.NewSigner(cfg.SessionSecret),
		metrics:   newMetrics(),
		mux:       http.NewServeMux(),
		liveConns: make(map[string]context.CancelFunc),
	}
	s.routes()
	return s
}

func (s *Server) Handler() http.Handler {
	return s.recoverer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		s.mux.ServeHTTP(w, r)
	}))
}

func (s *Server) MetricsHandler() http.Handler {
	return promhttp.HandlerFor(s.metrics.registry, promhttp.HandlerOpts{})
}

func (s *Server) recoverer(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		defer func() {
			if rec := recover(); rec != nil {
				s.logger.Error("panic", "error", rec, "path", r.URL.Path, "stack", string(debug.Stack()))
				writeError(w, http.StatusInternalServerError, "internal_error", "internal server error")
			}
		}()
		next.ServeHTTP(w, r)
	})
}

// instrument wraps a handler with request logging and Prometheus metrics.
func (s *Server) instrument(route string, h http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rec := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
		h(rec, r)
		dur := time.Since(start)
		s.metrics.requestsTotal.WithLabelValues(route, r.Method, strconv.Itoa(rec.status)).Inc()
		s.metrics.requestLatency.WithLabelValues(route, r.Method).Observe(dur.Seconds())
		s.logger.Debug("request", "method", r.Method, "path", r.URL.Path, "status", rec.status, "duration", dur.String())
	}
}

type statusRecorder struct {
	http.ResponseWriter
	status int
	wrote  bool
}

func (r *statusRecorder) WriteHeader(code int) {
	if !r.wrote {
		r.status = code
		r.wrote = true
	}
	r.ResponseWriter.WriteHeader(code)
}

func (r *statusRecorder) Write(b []byte) (int, error) {
	if !r.wrote {
		r.wrote = true
	}
	return r.ResponseWriter.Write(b)
}

func (r *statusRecorder) Flush() {
	if f, ok := r.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

func (r *statusRecorder) Unwrap() http.ResponseWriter { return r.ResponseWriter }

func (s *Server) routes() {
	h := s.mux.HandleFunc

	h("GET /healthz", s.instrument("GET /healthz", s.handleHealthz))
	h("GET /readyz", s.instrument("GET /readyz", s.handleReadyz))
	h("POST /internal/dispatcharr/events", s.instrument("POST /internal/dispatcharr/events", s.handleDispatcharrWebhook))

	// Public auth bootstrap. The issuer and public client id are not secrets;
	// the app needs them before it can start the device authorization flow.
	h("GET /api/v1/auth/config", s.instrument("GET /api/v1/auth/config", s.handleAuthConfig))

	// Authenticated API.
	h("GET /api/v1/me", s.instrument("GET /api/v1/me", s.authWrap(s.handleMe)))
	h("GET /api/v1/config", s.instrument("GET /api/v1/config", s.authWrap(s.handleConfig)))
	h("GET /api/v1/home", s.instrument("GET /api/v1/home", s.authWrap(s.handleHome)))
	h("GET /api/v1/channels", s.instrument("GET /api/v1/channels", s.authWrap(s.handleChannels)))
	h("PUT /api/v1/channels/{id}/preference", s.instrument("PUT /api/v1/channels/{id}/preference", s.authWrap(s.handleChannelPreference)))
	h("GET /api/v1/channels/{id}/logo", s.instrument("GET /api/v1/channels/{id}/logo", s.authWrap(s.handleChannelLogo)))
	h("GET /api/v1/artwork/logo/{id}", s.instrument("GET /api/v1/artwork/logo/{id}", s.authWrap(s.handleArtworkLogo)))
	h("GET /api/v1/guide", s.instrument("GET /api/v1/guide", s.authWrap(s.handleGuide)))
	h("GET /api/v1/search", s.instrument("GET /api/v1/search", s.authWrap(s.handleSearch)))

	h("POST /api/v1/channels/{id}/play", s.instrument("POST /api/v1/channels/{id}/play", s.authWrap(s.handleLivePlay)))
	h("POST /api/v1/streams/{session}/stop", s.instrument("POST /api/v1/streams/{session}/stop", s.authWrap(s.handleStopLiveSession)))

	h("GET /api/v1/recordings", s.instrument("GET /api/v1/recordings", s.authWrap(s.handleRecordings)))
	h("POST /api/v1/recordings", s.instrument("POST /api/v1/recordings", s.authWrap(s.handleCreateRecording)))
	h("GET /api/v1/recordings/{id}", s.instrument("GET /api/v1/recordings/{id}", s.authWrap(s.handleRecording)))
	h("DELETE /api/v1/recordings/{id}", s.instrument("DELETE /api/v1/recordings/{id}", s.authWrap(s.handleDeleteRecording)))
	h("POST /api/v1/recordings/{id}/stop", s.instrument("POST /api/v1/recordings/{id}/stop", s.authWrap(s.handleStopRecording)))
	h("POST /api/v1/recordings/{id}/extend", s.instrument("POST /api/v1/recordings/{id}/extend", s.authWrap(s.handleExtendRecording)))
	h("POST /api/v1/recordings/{id}/comskip", s.instrument("POST /api/v1/recordings/{id}/comskip", s.authWrap(s.handleRunComskip)))
	h("POST /api/v1/recordings/{id}/play", s.instrument("POST /api/v1/recordings/{id}/play", s.authWrap(s.handleRecordingPlay)))
	h("PUT /api/v1/recordings/{id}/progress", s.instrument("PUT /api/v1/recordings/{id}/progress", s.authWrap(s.handleSetProgress)))

	h("GET /api/v1/series-rules", s.instrument("GET /api/v1/series-rules", s.authWrap(s.handleSeriesRules)))
	h("POST /api/v1/series-rules", s.instrument("POST /api/v1/series-rules", s.authWrap(s.handleCreateSeriesRule)))
	h("POST /api/v1/series-rules/preview", s.instrument("POST /api/v1/series-rules/preview", s.authWrap(s.handlePreviewSeriesRule)))
	h("DELETE /api/v1/series-rules/{key}", s.instrument("DELETE /api/v1/series-rules/{key}", s.authWrap(s.handleDeleteSeriesRule)))

	// Media routes: authenticated by signed, scoped play tokens (not the
	// Pocket ID bearer token), so ExoPlayer can fetch them like any media URL.
	h("GET /stream/live/{token}", s.instrument("GET /stream/live/{token}", s.handleLiveMPEGTS))
	h("GET /stream/live/{token}/index.m3u8", s.instrument("GET /stream/live/{token}/index.m3u8", s.handleLiveHLSPlaylist))
	h("GET /stream/live/{token}/{seg}", s.instrument("GET /stream/live/{token}/{seg}", s.handleLiveHLSSegment))
	h("GET /stream/rec/{token}/file", s.instrument("GET /stream/rec/{token}/file", s.handleRecordingFile))
	h("GET /stream/rec/{token}/index.m3u8", s.instrument("GET /stream/rec/{token}/index.m3u8", s.handleRecordingHLSPlaylist))
	h("GET /stream/rec/{token}/{seg}", s.instrument("GET /stream/rec/{token}/{seg}", s.handleRecordingHLSSegment))
}

type ctxKey int

const (
	ctxKeyIdentity ctxKey = iota
	ctxKeyProfile
)

func identityFrom(ctx context.Context) (auth.Identity, bool) {
	id, ok := ctx.Value(ctxKeyIdentity).(auth.Identity)
	return id, ok
}

func profileFrom(ctx context.Context) (ProfileDTO, bool) {
	p, ok := ctx.Value(ctxKeyProfile).(ProfileDTO)
	return p, ok
}

func (s *Server) authWrap(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		token := bearerToken(r)
		if token == "" {
			w.Header().Set("WWW-Authenticate", `Bearer realm="tv"`)
			writeError(w, http.StatusUnauthorized, "unauthorized", "missing bearer token")
			return
		}
		ident, err := s.auth.Authenticate(r.Context(), token)
		if err != nil {
			if errors.Is(err, auth.ErrUnauthorized) {
				w.Header().Set("WWW-Authenticate", `Bearer realm="tv", error="invalid_token"`)
				writeError(w, http.StatusUnauthorized, "invalid_token", "invalid or expired access token")
				return
			}
			s.logger.Warn("auth dependency error", "error", err)
			writeError(w, http.StatusBadGateway, "auth_unavailable", "could not resolve identity")
			return
		}
		prof, err := s.upsertProfile(r.Context(), ident)
		if err != nil {
			s.logger.Error("upsert profile", "error", err)
			writeError(w, http.StatusInternalServerError, "store_error", "could not persist profile")
			return
		}
		ctx := context.WithValue(r.Context(), ctxKeyIdentity, ident)
		ctx = context.WithValue(ctx, ctxKeyProfile, prof)
		next(w, r.WithContext(ctx))
	}
}

func bearerToken(r *http.Request) string {
	h := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(h) > 7 && strings.EqualFold(h[:7], "Bearer ") {
		return strings.TrimSpace(h[7:])
	}
	return ""
}

func (s *Server) baseURL(r *http.Request) string {
	if s.cfg.PublicURL != "" {
		return s.cfg.PublicURL
	}
	scheme := "http"
	if r.TLS != nil {
		scheme = "https"
	}
	if p := r.Header.Get("X-Forwarded-Proto"); p != "" {
		scheme = strings.TrimSpace(strings.Split(p, ",")[0])
	}
	host := r.Host
	if fh := r.Header.Get("X-Forwarded-Host"); fh != "" {
		host = strings.TrimSpace(strings.Split(fh, ",")[0])
	}
	return scheme + "://" + host
}

func (s *Server) absURL(r *http.Request, path string) string {
	if path == "" {
		return ""
	}
	if strings.HasPrefix(path, "http://") || strings.HasPrefix(path, "https://") {
		return path
	}
	if !strings.HasPrefix(path, "/") {
		path = "/" + path
	}
	return s.baseURL(r) + path
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	if v == nil {
		return
	}
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)
	_ = enc.Encode(v)
}

type apiErrorBody struct {
	Error apiError `json:"error"`
}

type apiError struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

func writeError(w http.ResponseWriter, status int, code, message string) {
	writeJSON(w, status, apiErrorBody{Error: apiError{Code: code, Message: message}})
}

func (s *Server) internalError(w http.ResponseWriter, err error, msg string) {
	s.logger.Error(msg, "error", err)
	var ue *dispatcharr.UpstreamError
	if errors.As(err, &ue) {
		s.metrics.upstreamErrors.WithLabelValues(strconv.Itoa(ue.Status)).Inc()
	}
	writeError(w, http.StatusBadGateway, "upstream_error", "Dispatcharr request failed")
}

func serverVersion() string { return version.Version }
