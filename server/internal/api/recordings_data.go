package api

import (
	"context"
	"fmt"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
)

func (s *Server) buildRecordingsData(ctx context.Context, r *http.Request, viewer ProfileDTO, force bool) (RecordingsResponse, error) {
	now := time.Now().UTC()
	resp := RecordingsResponse{
		ServerTime:  now,
		InProgress:  []RecordingDTO{},
		Upcoming:    []RecordingDTO{},
		Completed:   []RecordingDTO{},
		SeriesRules: []SeriesRuleDTO{},
	}
	cat, err := s.Catalog(ctx)
	if err != nil {
		return resp, err
	}
	profiles := s.profileMap(ctx)
	recs, err := s.RecordingsRaw(ctx, false, force)
	if err != nil {
		return resp, err
	}
	rules, err := s.SeriesRulesRaw(ctx, force)
	if err != nil {
		return resp, err
	}
	progress, err := s.store.GetWatchProgress(ctx, viewer.Sub)
	if err != nil {
		return resp, err
	}
	ids := recordingIDs(recs)
	owners, err := s.store.GetRecordingOwners(ctx, ids)
	if err != nil {
		return resp, err
	}
	runs, err := s.store.GetComskipRuns(ctx, ids)
	if err != nil {
		s.logger.Warn("load comskip runs", "error", err)
		runs = map[int]store.ComskipRun{}
	}
	hadActiveComskip := false
	for _, run := range runs {
		if run.Active() {
			hadActiveComskip = true
			break
		}
	}
	if hadActiveComskip {
		// Poll Dispatcharr directly while a comskip run is queued/running so
		// completion is observed without waiting for the recordings cache TTL.
		if fresh, ferr := s.RecordingsRaw(ctx, false, true); ferr == nil {
			recs = fresh
		}
	}
	dvr := s.dvrSettings(ctx)
	base := s.baseURL(r)
	for _, rec := range recs {
		dto := s.recordingDTO(base, rec, cat, profiles, owners[rec.ID], progress[rec.ID], viewer)
		var runPtr *store.ComskipRun
		if run, ok := runs[rec.ID]; ok {
			r := run
			runPtr = &r
		}
		dto.Comskip = s.resolveComskip(ctx, rec, runPtr, &dto, dvr, now)
		age := now.Sub(rec.EndTime)
		_ = age
		status := dto.Status
		switch {
		case isTerminalStatus(status):
			resp.Completed = append(resp.Completed, dto)
		case now.Before(rec.StartTime):
			resp.Upcoming = append(resp.Upcoming, dto)
		case now.Before(rec.EndTime):
			dto.IsInProgress = true
			resp.InProgress = append(resp.InProgress, dto)
		default:
			resp.Completed = append(resp.Completed, dto)
		}
	}
	// A recording whose status is "recording" but whose end time has passed
	// belongs in the completed bucket until Dispatcharr finalizes it.
	sort.SliceStable(resp.InProgress, func(i, j int) bool { return resp.InProgress[i].Start.After(resp.InProgress[j].Start) })
	sort.SliceStable(resp.Upcoming, func(i, j int) bool {
		if !resp.Upcoming[i].Start.Equal(resp.Upcoming[j].Start) {
			return resp.Upcoming[i].Start.Before(resp.Upcoming[j].Start)
		}
		return resp.Upcoming[i].ID < resp.Upcoming[j].ID
	})
	sort.SliceStable(resp.Completed, func(i, j int) bool {
		if !resp.Completed[i].End.Equal(resp.Completed[j].End) {
			return resp.Completed[i].End.After(resp.Completed[j].End)
		}
		return resp.Completed[i].ID > resp.Completed[j].ID
	})
	rulesDTO, err := s.seriesRuleDTOs(ctx, rules, viewer, profiles)
	if err != nil {
		return resp, err
	}
	for i := range rulesDTO {
		if rulesDTO[i].ChannelID != nil {
			if ch, ok := cat.ByID[*rulesDTO[i].ChannelID]; ok {
				rulesDTO[i].ChannelName = ch.DisplayName()
			}
		}
	}
	resp.SeriesRules = rulesDTO
	if hadActiveComskip {
		// Invalidate the cached upstream recordings snapshot so the next request
		// sees the finalized comskip state (or the cleared pre-rerun state).
		s.cache.Incr(ctx, "tv:ver:rec")
	}
	return resp, nil
}

func (s *Server) recordingDTO(base string, rec dispatcharr.Recording, cat *Catalog, profiles map[string]store.Profile, ownerSub string, prog store.WatchProgress, viewer ProfileDTO) RecordingDTO {
	cp := cpMap(rec)
	progMap := cpProgram(rec)
	status := recordingStatus(rec)
	now := time.Now().UTC()

	channelName, channelNumber, channelLogo := "", "", ""
	var channel dispatcharr.Channel
	if ch, ok := cat.ByID[rec.Channel]; ok {
		channel = ch
		channelName = ch.DisplayName()
		channelNumber = ch.DisplayNumber()
		if ch.Logo() > 0 {
			channelLogo = fmt.Sprintf("%s/api/v1/channels/%d/logo", base, ch.ID)
		}
	}

	title := cpString(progMap, "title")
	if title == "" {
		title = cpString(cp, "title")
	}
	if title == "" {
		title = cpString(cp, "file_name")
	}
	if title == "" {
		title = "Recording"
	}
	subtitle := cpStringPtr(progMap, "sub_title")
	desc := cpStringPtr(progMap, "description")
	if desc == nil {
		desc = cpStringPtr(cp, "description")
	}
	season := cpIntPtr(progMap, "season")
	if season == nil {
		season = cpIntPtr(cp, "season")
	}
	episode := cpIntPtr(progMap, "episode")
	if episode == nil {
		episode = cpIntPtr(cp, "episode")
	}

	hasFile := cpString(cp, "file_path") != "" || cpString(cp, "file_url") != "" || cpString(cp, "_hls_dir") != ""
	isInProgress := status == "recording"
	if !isInProgress && !isTerminalStatus(status) && !now.Before(rec.StartTime) && now.Before(rec.EndTime) {
		isInProgress = true
	}
	playable := isInProgress || (hasFile && (status == "completed" || status == "stopped" || status == "interrupted"))

	dto := RecordingDTO{
		ID:             rec.ID,
		ChannelID:      rec.Channel,
		ChannelName:    channelName,
		ChannelNumber:  channelNumber,
		Title:          title,
		Subtitle:       subtitle,
		Description:    desc,
		Season:         season,
		Episode:        episode,
		Start:          rec.StartTime,
		End:            rec.EndTime,
		Status:         status,
		IsInProgress:   isInProgress,
		Playable:       playable,
		ChannelLogoURL: channelLogo,
		OwnedByMe:      ownerSub != "" && ownerSub == viewer.Sub,
		CanManage:      canManage(ownerSub, viewer),
	}
	if ownerSub != "" {
		p := profiles[ownerSub]
		dto.Owner = &OwnerDTO{Sub: ownerSub, Name: displayNameFor(p, ownerSub)}
	}

	// Artwork: prefer a poster logo resolved by Dispatcharr, then an https
	// external poster URL, then the channel logo.
	if logoID := cpIntPtr(cp, "poster_logo_id"); logoID != nil && *logoID > 0 {
		dto.ArtworkURL = fmt.Sprintf("%s/api/v1/artwork/logo/%d", base, *logoID)
	} else if pu := cpString(cp, "poster_url"); strings.HasPrefix(pu, "https://") {
		dto.ArtworkURL = pu
	} else if channelLogo != "" {
		dto.ArtworkURL = channelLogo
	}
	_ = channel

	if prog.RecordingID == rec.ID {
		dto.Progress = &WatchProgressDTO{
			PositionMs: prog.PositionMs,
			DurationMs: prog.DurationMs,
			Completed:  prog.Completed,
			UpdatedAt:  prog.UpdatedAt,
		}
	}

	return dto
}

// programRawFromInput converts the API program shape back into the program
// object Dispatcharr stores in custom_properties.program (the object the web
// guide sends when scheduling "just this one").
func programRawFromInput(in ProgramInput) map[string]any {
	prog := map[string]any{
		"id":          programIDValue(in.ID),
		"title":       in.Title,
		"start_time":  in.Start.UTC().Format(time.RFC3339),
		"end_time":    in.End.UTC().Format(time.RFC3339),
		"sub_title":   nil,
		"description": nil,
		"tvg_id":      in.TvgID,
		"season":      nil,
		"episode":     nil,
		"is_new":      in.IsNew,
		"is_live":     in.IsLive,
		"is_premiere": in.IsPremiere,
		"is_finale":   in.IsFinale,
	}
	if in.Subtitle != nil {
		prog["sub_title"] = *in.Subtitle
	}
	if in.Description != nil {
		prog["description"] = *in.Description
	}
	if in.Season != nil {
		prog["season"] = *in.Season
	}
	if in.Episode != nil {
		prog["episode"] = *in.Episode
	}
	return prog
}

func programIDValue(id string) any {
	if n, err := strconv.ParseInt(id, 10, 64); err == nil {
		return n
	}
	return id
}

func programInputFromGrid(p dispatcharr.GridProgram, epgSourceID *int) *ProgramInput {
	return &ProgramInput{
		ID:          p.IDString(),
		Title:       p.TitleString(),
		Subtitle:    p.SubTitle,
		Description: p.Description,
		Start:       p.StartTime,
		End:         p.EndTime,
		Season:      p.Season,
		Episode:     p.Episode,
		IsNew:       p.IsNew,
		IsLive:      p.IsLive,
		IsPremiere:  p.IsPremiere,
		IsFinale:    p.IsFinale,
		TvgID:       p.TvgIDString(),
		EPGSourceID: epgSourceID,
	}
}
