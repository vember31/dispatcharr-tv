package api

import (
	"context"

	"github.com/vember31/dispatcharr-tv/server/internal/auth"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
)

func toProfileDTO(p store.Profile) ProfileDTO {
	groups := p.Groups
	if groups == nil {
		groups = []string{}
	}
	return ProfileDTO{
		Sub:         p.Sub,
		DisplayName: p.DisplayName,
		Username:    p.Username,
		Email:       p.Email,
		Groups:      groups,
		IsAdmin:     p.IsAdmin,
		LastSeenAt:  p.LastSeenAt,
		CreatedAt:   p.CreatedAt,
	}
}

func (s *Server) upsertProfile(ctx context.Context, ident auth.Identity) (ProfileDTO, error) {
	p, err := s.store.UpsertProfile(ctx, store.ProfileInput{
		Sub:         ident.Sub,
		DisplayName: ident.Name,
		Username:    ident.Username,
		Email:       ident.Email,
		Groups:      ident.Groups,
		IsAdmin:     ident.IsAdmin,
	})
	if err != nil {
		return ProfileDTO{}, err
	}
	return toProfileDTO(p), nil
}

// profileMap loads every known profile and indexes it by Pocket ID sub. It is
// used to resolve owner display names for recordings and series rules.
func (s *Server) profileMap(ctx context.Context) map[string]store.Profile {
	out := make(map[string]store.Profile)
	profiles, err := s.store.ListProfiles(ctx)
	if err != nil {
		s.logger.Warn("list profiles", "error", err)
		return out
	}
	for _, p := range profiles {
		out[p.Sub] = p
	}
	return out
}

func displayNameFor(p store.Profile, fallback string) string {
	if p.DisplayName != "" {
		return p.DisplayName
	}
	if p.Username != "" {
		return p.Username
	}
	if fallback != "" {
		return fallback
	}
	return "Unknown viewer"
}

func canManage(ownerSub string, viewer ProfileDTO) bool {
	if viewer.IsAdmin {
		return true
	}
	return ownerSub != "" && ownerSub == viewer.Sub
}
