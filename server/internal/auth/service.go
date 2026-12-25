package auth

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"github.com/vember31/dispatcharr-tv/server/internal/cache"
)

var ErrUnauthorized = errors.New("unauthorized")

type Identity struct {
	Sub      string   `json:"sub"`
	Name     string   `json:"name"`
	Username string   `json:"username"`
	Email    string   `json:"email"`
	Groups   []string `json:"groups"`
	IsAdmin  bool     `json:"is_admin"`
}

type Config struct {
	Issuer      string
	ClientID    string
	Scopes      []string
	AdminGroups []string
	AdminRoles  []string
	UserInfoTTL time.Duration
	DevSub      string
	DevName     string
	DevAdmin    bool
}

// Service validates Pocket ID access tokens and resolves the person behind
// them. JWT verification uses Pocket ID's JWKS via OIDC discovery; names,
// groups and admin status come from the userinfo endpoint (Pocket ID only
// releases groups via the groups scope and userinfo/ID token by default).
type Service struct {
	cfg          Config
	logger       *slog.Logger
	cache        *cache.Cache
	verifier     *oidc.IDTokenVerifier
	userinfoURL  string
	userinfoHTTP *http.Client
	issuer       string
	hasOIDC      bool
	adminGroups  map[string]struct{}
	adminRoles   map[string]struct{}
}

func NewService(ctx context.Context, cfg Config, c *cache.Cache, logger *slog.Logger) (*Service, error) {
	s := &Service{
		cfg:          cfg,
		logger:       logger,
		cache:        c,
		adminGroups:  lowerSet(cfg.AdminGroups),
		adminRoles:   lowerSet(cfg.AdminRoles),
		userinfoHTTP: &http.Client{Timeout: 10 * time.Second},
	}
	if cfg.DevSub != "" {
		logger.Warn("DEV AUTH ENABLED: bearer token 'dev' maps to a local admin identity; never use this in production", "sub", cfg.DevSub)
	}
	if cfg.Issuer == "" || cfg.ClientID == "" {
		return s, nil
	}
	client := &http.Client{Timeout: 15 * time.Second}
	ctx = oidc.ClientContext(ctx, client)
	provider, err := oidc.NewProvider(ctx, strings.TrimRight(cfg.Issuer, "/"))
	if err != nil {
		return nil, fmt.Errorf("oidc discovery for %s: %w", cfg.Issuer, err)
	}
	var discovery struct {
		UserInfoEndpoint string `json:"userinfo_endpoint"`
		Issuer           string `json:"issuer"`
	}
	if err := provider.Claims(&discovery); err != nil {
		return nil, fmt.Errorf("decode oidc discovery: %w", err)
	}
	s.verifier = provider.Verifier(&oidc.Config{ClientID: cfg.ClientID})
	s.userinfoURL = discovery.UserInfoEndpoint
	s.issuer = discovery.Issuer
	s.hasOIDC = true
	return s, nil
}

func (s *Service) PublicConfig() map[string]any {
	return map[string]any{
		"issuer":    s.cfg.Issuer,
		"client_id": s.cfg.ClientID,
		"scopes":    s.cfg.Scopes,
	}
}

func (s *Service) Authenticate(ctx context.Context, rawToken string) (Identity, error) {
	rawToken = strings.TrimSpace(rawToken)
	if rawToken == "" {
		return Identity{}, ErrUnauthorized
	}
	if s.cfg.DevSub != "" && rawToken == "dev" {
		return Identity{Sub: s.cfg.DevSub, Name: s.cfg.DevName, Username: s.cfg.DevSub, IsAdmin: s.cfg.DevAdmin}, nil
	}
	if !s.hasOIDC {
		return Identity{}, ErrUnauthorized
	}
	token, err := s.verifier.Verify(ctx, rawToken)
	if err != nil {
		return Identity{}, fmt.Errorf("%w: %v", ErrUnauthorized, err)
	}
	cacheKey := s.cacheKey(rawToken)
	if cached, ok := s.cache.Get(ctx, cacheKey); ok {
		var id Identity
		if err := json.Unmarshal([]byte(cached), &id); err == nil && id.Sub == token.Subject {
			return id, nil
		}
	}
	id, err := s.fetchUserInfo(ctx, rawToken, token.Subject)
	if err != nil {
		return Identity{}, err
	}
	if b, err := json.Marshal(id); err == nil {
		s.cache.Set(ctx, cacheKey, string(b), s.cfg.UserInfoTTL)
	}
	return id, nil
}

func (s *Service) cacheKey(rawToken string) string {
	sum := sha256.Sum256([]byte(rawToken))
	return "tv:userinfo:" + hex.EncodeToString(sum[:12])
}

func (s *Service) fetchUserInfo(ctx context.Context, rawToken, subject string) (Identity, error) {
	if s.userinfoURL == "" {
		return Identity{}, fmt.Errorf("%w: userinfo endpoint unavailable", ErrUnauthorized)
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, s.userinfoURL, nil)
	if err != nil {
		return Identity{}, err
	}
	req.Header.Set("Authorization", "Bearer "+rawToken)
	req.Header.Set("Accept", "application/json")
	resp, err := s.userinfoHTTP.Do(req)
	if err != nil {
		return Identity{}, fmt.Errorf("userinfo request: %w", err)
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 256*1024))
	if resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden {
		return Identity{}, fmt.Errorf("%w: userinfo status %d", ErrUnauthorized, resp.StatusCode)
	}
	if resp.StatusCode != http.StatusOK {
		return Identity{}, fmt.Errorf("userinfo status %d", resp.StatusCode)
	}
	var claims struct {
		Sub               string          `json:"sub"`
		Name              string          `json:"name"`
		DisplayName       string          `json:"display_name"`
		PreferredUsername string          `json:"preferred_username"`
		Email             string          `json:"email"`
		Groups            []string        `json:"groups"`
		Role              json.RawMessage `json:"role"`
		Roles             json.RawMessage `json:"roles"`
	}
	if err := json.Unmarshal(body, &claims); err != nil {
		return Identity{}, fmt.Errorf("decode userinfo: %w", err)
	}
	if claims.Sub == "" || (subject != "" && claims.Sub != subject) {
		return Identity{}, fmt.Errorf("%w: userinfo subject mismatch", ErrUnauthorized)
	}
	name := firstNonEmpty(claims.DisplayName, claims.Name, claims.PreferredUsername, claims.Email, "Viewer")
	roles := append(extractStrings(claims.Role), extractStrings(claims.Roles)...)
	groups := claims.Groups
	if groups == nil {
		groups = []string{}
	}
	isAdmin := false
	for _, g := range groups {
		if _, ok := s.adminGroups[strings.ToLower(g)]; ok {
			isAdmin = true
			break
		}
	}
	if !isAdmin {
		for _, r := range roles {
			if _, ok := s.adminRoles[strings.ToLower(r)]; ok {
				isAdmin = true
				break
			}
		}
	}
	return Identity{
		Sub:      claims.Sub,
		Name:     name,
		Username: claims.PreferredUsername,
		Email:    claims.Email,
		Groups:   groups,
		IsAdmin:  isAdmin,
	}, nil
}

func extractStrings(raw json.RawMessage) []string {
	if len(raw) == 0 || string(raw) == "null" {
		return nil
	}
	var one string
	if err := json.Unmarshal(raw, &one); err == nil {
		if one == "" {
			return nil
		}
		return []string{one}
	}
	var many []string
	if err := json.Unmarshal(raw, &many); err == nil {
		return many
	}
	var anyMany []any
	if err := json.Unmarshal(raw, &anyMany); err == nil {
		out := make([]string, 0, len(anyMany))
		for _, v := range anyMany {
			if str, ok := v.(string); ok {
				out = append(out, str)
			}
		}
		return out
	}
	return nil
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func lowerSet(vals []string) map[string]struct{} {
	out := make(map[string]struct{}, len(vals))
	for _, v := range vals {
		out[strings.ToLower(strings.TrimSpace(v))] = struct{}{}
	}
	return out
}
