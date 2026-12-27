package api

import (
	"context"
	"errors"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
	"github.com/vember31/dispatcharr-tv/server/internal/stream"
)

func (s *Server) upstreamHTTPError(w http.ResponseWriter, err error, action string) {
	var ue *dispatcharr.UpstreamError
	if errors.As(err, &ue) {
		s.metrics.upstreamErrors.WithLabelValues(strconv.Itoa(ue.Status)).Inc()
		switch ue.Status {
		case http.StatusBadRequest, http.StatusNotFound, http.StatusConflict, http.StatusUnprocessableEntity:
			writeError(w, ue.Status, "upstream_rejected", ue.Message)
			return
		case http.StatusServiceUnavailable, http.StatusTooManyRequests:
			writeError(w, ue.Status, "upstream_unavailable", ue.Message)
			return
		}
	}
	s.logger.Error(action, "error", err)
	writeError(w, http.StatusBadGateway, "upstream_error", "Dispatcharr request failed")
}

func findRecordingDTO(resp RecordingsResponse, id int) (RecordingDTO, bool) {
	for _, list := range [][]RecordingDTO{resp.InProgress, resp.Upcoming, resp.Completed} {
		for _, rec := range list {
			if rec.ID == id {
				return rec, true
			}
		}
	}
	return RecordingDTO{}, false
}

func (s *Server) handleRecordings(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	resp, err := s.buildRecordingsData(r.Context(), r, viewer, false)
	if err != nil {
		s.internalError(w, err, "load recordings")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleRecording(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	resp, err := s.buildRecordingsData(r.Context(), r, viewer, false)
	if err != nil {
		s.internalError(w, err, "load recordings")
		return
	}
	if rec, ok := findRecordingDTO(resp, id); ok {
		writeJSON(w, http.StatusOK, rec)
		return
	}
	writeError(w, http.StatusNotFound, "not_found", "recording not found")
}

func (s *Server) handleCreateRecording(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	var req CreateRecordingRequest
	if err := decodeJSON(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	if req.ChannelID <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_channel", "channel_id is required")
		return
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	if _, ok := cat.ByID[req.ChannelID]; !ok {
		writeError(w, http.StatusBadRequest, "invalid_channel", "channel does not exist")
		return
	}
	var payload dispatcharr.RecordingPayload
	payload.Channel = strconv.Itoa(req.ChannelID)
	if req.Program != nil {
		prog := *req.Program
		if prog.Start.IsZero() || prog.End.IsZero() || !prog.End.After(prog.Start) {
			writeError(w, http.StatusBadRequest, "invalid_program", "program start/end are invalid")
			return
		}
		if strings.TrimSpace(prog.Title) == "" {
			writeError(w, http.StatusBadRequest, "invalid_program", "program title is required")
			return
		}
		payload.StartTime = prog.Start
		payload.EndTime = prog.End
		payload.CustomProperties = map[string]any{"program": programRawFromInput(prog)}
	} else {
		if req.Start == nil || req.End == nil || !req.End.After(*req.Start) {
			writeError(w, http.StatusBadRequest, "invalid_times", "either program or start/end are required")
			return
		}
		payload.StartTime = *req.Start
		payload.EndTime = *req.End
	}
	rec, err := s.ds.CreateRecording(r.Context(), payload)
	if err != nil {
		s.upstreamHTTPError(w, err, "create recording")
		return
	}
	if err := s.store.SetRecordingOwner(r.Context(), rec.ID, viewer.Sub); err != nil {
		s.logger.Error("set recording owner", "error", err, "recording", rec.ID)
	}
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "recording_create", "recording", strconv.Itoa(rec.ID), map[string]any{"channel_id": req.ChannelID, "start": payload.StartTime, "end": payload.EndTime})
	resp, err := s.buildRecordingsData(r.Context(), r, viewer, true)
	if err == nil {
		if dto, ok := findRecordingDTO(resp, rec.ID); ok {
			writeJSON(w, http.StatusCreated, dto)
			return
		}
	}
	// Fall back to the created row even if the refresh failed.
	dto := s.recordingDTO(s.baseURL(r), rec, cat, s.profileMap(r.Context()), viewer.Sub, store.WatchProgress{}, viewer)
	writeJSON(w, http.StatusCreated, dto)
}

func (s *Server) loadRecordingForManage(ctx context.Context, r *http.Request, viewer ProfileDTO, id int) (dispatcharr.Recording, bool) {
	rec, err := s.ds.Recording(ctx, id)
	if err != nil {
		return dispatcharr.Recording{}, false
	}
	owners, err := s.store.GetRecordingOwners(ctx, []int{id})
	if err != nil {
		return rec, false
	}
	return rec, canManage(owners[id], viewer)
}

func (s *Server) handleDeleteRecording(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	_, allowed := s.loadRecordingForManage(r.Context(), r, viewer, id)
	owners, _ := s.store.GetRecordingOwners(r.Context(), []int{id})
	if _, exists := owners[id]; !exists {
		// Distinguish not-found from forbidden by probing Dispatcharr.
		if _, getErr := s.ds.Recording(r.Context(), id); getErr != nil {
			s.upstreamHTTPError(w, getErr, "load recording")
			return
		}
	}
	if !allowed {
		writeError(w, http.StatusForbidden, "forbidden", "only the recording owner or an admin can delete this recording")
		return
	}
	if err := s.ds.DeleteRecording(r.Context(), id); err != nil {
		s.upstreamHTTPError(w, err, "delete recording")
		return
	}
	_ = s.store.DeleteRecordingOwner(r.Context(), id)
	_ = s.store.DeleteWatchProgressForRecording(r.Context(), id)
	_ = s.store.DeleteComskipRun(r.Context(), id)
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "recording_delete", "recording", strconv.Itoa(id), nil)
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) handleStopRecording(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	if _, allowed := s.loadRecordingForManage(r.Context(), r, viewer, id); !allowed {
		writeError(w, http.StatusForbidden, "forbidden", "only the recording owner or an admin can stop this recording")
		return
	}
	if err := s.ds.StopRecording(r.Context(), id); err != nil {
		s.upstreamHTTPError(w, err, "stop recording")
		return
	}
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "recording_stop", "recording", strconv.Itoa(id), nil)
	writeJSON(w, http.StatusOK, map[string]any{"success": true})
}

func (s *Server) handleExtendRecording(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	var req ExtendRecordingRequest
	if err := decodeJSON(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	if req.ExtraMinutes <= 0 || req.ExtraMinutes > 720 {
		writeError(w, http.StatusBadRequest, "invalid_minutes", "extra_minutes must be between 1 and 720")
		return
	}
	if _, allowed := s.loadRecordingForManage(r.Context(), r, viewer, id); !allowed {
		writeError(w, http.StatusForbidden, "forbidden", "only the recording owner or an admin can extend this recording")
		return
	}
	if err := s.ds.ExtendRecording(r.Context(), id, req.ExtraMinutes); err != nil {
		s.upstreamHTTPError(w, err, "extend recording")
		return
	}
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "recording_extend", "recording", strconv.Itoa(id), map[string]any{"extra_minutes": req.ExtraMinutes})
	writeJSON(w, http.StatusOK, map[string]any{"success": true, "extra_minutes": req.ExtraMinutes})
}

func (s *Server) handleRunComskip(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	rec, allowed := s.loadRecordingForManage(r.Context(), r, viewer, id)
	if !allowed {
		writeError(w, http.StatusForbidden, "forbidden", "only the recording owner or an admin can run comskip")
		return
	}
	// Dispatcharr's comskip task returns "already_processed" for recordings
	// whose custom_properties.comskip.status is already completed, so don't
	// pretend to queue a run that will be ignored.
	if cs := cpMapField(cpMap(rec), "comskip"); cs != nil && cpString(cs, "status") == "completed" {
		writeError(w, http.StatusConflict, "already_completed", "Comskip has already completed for this recording")
		return
	}
	if err := s.ds.RunComskip(r.Context(), id); err != nil {
		s.upstreamHTTPError(w, err, "run comskip")
		return
	}
	now := time.Now().UTC()
	run, err := s.store.UpsertComskipRun(r.Context(), store.ComskipRun{
		RecordingID: id,
		Trigger:     "manual",
		Status:      "queued",
		RequestedBy: viewer.Sub,
		QueuedAt:    now,
		Detail:      map[string]any{},
	})
	if err != nil {
		s.logger.Warn("persist comskip queue", "error", err, "recording", id)
	}
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "recording_comskip", "recording", strconv.Itoa(id), nil)
	writeJSON(w, http.StatusOK, map[string]any{
		"success":   true,
		"queued":    true,
		"phase":     run.Status,
		"queued_at": run.QueuedAt,
	})
}

func (s *Server) handleRecordingPlay(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	rec, err := s.ds.Recording(r.Context(), id)
	if err != nil {
		s.upstreamHTTPError(w, err, "load recording")
		return
	}
	cp := cpMap(rec)
	status := recordingStatus(rec)
	now := time.Now().UTC()
	fileURL := cpString(cp, "file_url")
	inProgress := status == "recording" || strings.Contains(fileURL, "/hls/") || (!isTerminalStatus(status) && !now.Before(rec.StartTime) && !now.After(rec.EndTime))
	exp := now.Add(s.cfg.MaxRecordPlay)
	claims := stream.RecordingClaims{
		SessionID:   stream.NewSessionID(),
		Sub:         viewer.Sub,
		RecordingID: id,
		ExpiresAt:   exp.Unix(),
	}
	token := s.signer.SignRecording(claims)
	base := s.baseURL(r)
	kind := "file"
	url := base + "/stream/rec/" + token + "/file"
	if inProgress {
		kind = "hls"
		url = base + "/stream/rec/" + token + "/index.m3u8"
	}
	writeJSON(w, http.StatusOK, PlayResponse{
		SessionID:   claims.SessionID,
		URL:         url,
		Kind:        kind,
		ExpiresAt:   exp,
		RecordingID: id,
	})
}

func (s *Server) handleSetProgress(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_recording", "invalid recording id")
		return
	}
	var req SetProgressRequest
	if err := decodeJSON(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	if req.PositionMs < 0 || req.DurationMs < 0 {
		writeError(w, http.StatusBadRequest, "invalid_progress", "position and duration must be non-negative")
		return
	}
	if req.DurationMs > 0 && req.PositionMs > req.DurationMs {
		req.PositionMs = req.DurationMs
	}
	completed := false
	if req.Completed != nil {
		completed = *req.Completed
	} else if req.DurationMs > 0 {
		completed = req.PositionMs*100 >= req.DurationMs*95 ||
			(req.DurationMs >= 120_000 && req.PositionMs >= req.DurationMs-30_000)
	}
	wp, err := s.store.SetWatchProgress(r.Context(), viewer.Sub, store.WatchProgress{
		RecordingID: id,
		PositionMs:  req.PositionMs,
		DurationMs:  req.DurationMs,
		Completed:   completed,
	})
	if err != nil {
		s.internalError(w, err, "save watch progress")
		return
	}
	writeJSON(w, http.StatusOK, WatchProgressDTO{
		PositionMs: wp.PositionMs,
		DurationMs: wp.DurationMs,
		Completed:  wp.Completed,
		UpdatedAt:  wp.UpdatedAt,
	})
}

// ---------- Series rules ----------

func normalizeRuleRequest(req SeriesRuleRequest) (dispatcharr.SeriesRule, error) {
	rule := dispatcharr.SeriesRule{
		TvgID:           strings.TrimSpace(req.TvgID),
		Title:           strings.TrimSpace(req.Title),
		Mode:            strings.ToLower(defaultString(strings.TrimSpace(req.Mode), "all")),
		TitleMode:       strings.ToLower(defaultString(strings.TrimSpace(req.TitleMode), "exact")),
		Description:     strings.TrimSpace(req.Description),
		DescriptionMode: strings.ToLower(defaultString(strings.TrimSpace(req.DescriptionMode), "contains")),
		UntaggedIsNew:   req.UntaggedIsNew,
		ChannelID:       req.ChannelID,
		EPGSourceID:     req.EPGSourceID,
	}
	if rule.Title == "" && rule.Description == "" {
		return rule, errors.New("title or description is required")
	}
	if rule.Mode != "all" && rule.Mode != "new" {
		return rule, errors.New("mode must be 'all' or 'new'")
	}
	switch rule.TitleMode {
	case "exact", "contains", "search", "regex":
	default:
		return rule, errors.New("title_mode must be exact, contains, search, or regex")
	}
	switch rule.DescriptionMode {
	case "contains", "search", "regex":
	default:
		return rule, errors.New("description_mode must be contains, search, or regex")
	}
	return rule, nil
}

func (s *Server) handleSeriesRules(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	rules, err := s.SeriesRulesRaw(r.Context(), false)
	if err != nil {
		s.internalError(w, err, "load series rules")
		return
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	dtos, err := s.seriesRuleDTOs(r.Context(), rules, viewer, s.profileMap(r.Context()))
	if err != nil {
		s.internalError(w, err, "map series rules")
		return
	}
	for i := range dtos {
		if dtos[i].ChannelID != nil {
			if ch, ok := cat.ByID[*dtos[i].ChannelID]; ok {
				dtos[i].ChannelName = ch.DisplayName()
			}
		}
	}
	writeJSON(w, http.StatusOK, SeriesRulesResponse{Rules: dtos})
}

func (s *Server) handleCreateSeriesRule(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	var req SeriesRuleRequest
	if err := decodeJSON(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	rule, err := normalizeRuleRequest(req)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid_rule", err.Error())
		return
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	if rule.ChannelID != nil {
		if _, ok := cat.ByID[*rule.ChannelID]; !ok {
			writeError(w, http.StatusBadRequest, "invalid_channel", "pinned channel does not exist")
			return
		}
	}
	key := RuleKey(rule.TvgID, rule.Title, rule.EPGSourceID)
	owners, err := s.store.GetSeriesRuleOwners(r.Context())
	if err != nil {
		s.internalError(w, err, "load rule owners")
		return
	}
	if existing := owners[key]; existing != "" && !canManage(existing, viewer) {
		writeError(w, http.StatusForbidden, "forbidden", "this series rule belongs to another viewer")
		return
	}
	// If the rule already exists in Dispatcharr without an owner, it was
	// created outside this app (web UI). Only admins may take it over.
	if owners[key] == "" {
		current, err := s.SeriesRulesRaw(r.Context(), false)
		if err == nil {
			for _, existing := range current {
				if RuleKey(existing.TvgID, existing.Title, existing.EPGSourceID) == key && !viewer.IsAdmin {
					writeError(w, http.StatusForbidden, "forbidden", "this series rule was created outside the app; ask an admin to change it")
					return
				}
			}
		}
	}
	rules, err := s.ds.CreateSeriesRule(r.Context(), rule)
	if err != nil {
		s.upstreamHTTPError(w, err, "create series rule")
		return
	}
	if err := s.ds.EvaluateSeriesRules(r.Context(), rule.TvgID); err != nil {
		// The rule is saved; matching episodes are re-evaluated on the next
		// EPG refresh or explicit evaluate. Log and continue.
		s.logger.Warn("evaluate series rules", "error", err)
	}
	if err := s.store.SetSeriesRuleOwner(r.Context(), key, viewer.Sub); err != nil {
		s.logger.Error("set series rule owner", "error", err)
	}
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "series_rule_create", "series_rule", key, map[string]any{"tvg_id": rule.TvgID, "title": rule.Title, "mode": rule.Mode})
	dtos, err := s.seriesRuleDTOs(r.Context(), rules, viewer, s.profileMap(r.Context()))
	if err != nil {
		s.internalError(w, err, "map series rules")
		return
	}
	var created *SeriesRuleDTO
	for i := range dtos {
		if dtos[i].Key == key {
			if dtos[i].ChannelID != nil {
				if ch, ok := cat.ByID[*dtos[i].ChannelID]; ok {
					dtos[i].ChannelName = ch.DisplayName()
				}
			}
			c := dtos[i]
			created = &c
			break
		}
	}
	writeJSON(w, http.StatusCreated, map[string]any{"rule": created, "rules": dtos})
}

func (s *Server) handlePreviewSeriesRule(w http.ResponseWriter, r *http.Request) {
	var req SeriesRuleRequest
	if err := decodeJSON(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	rule, err := normalizeRuleRequest(req)
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid_rule", err.Error())
		return
	}
	limit := req.Limit
	if limit <= 0 || limit > 100 {
		limit = 25
	}
	preview, err := s.ds.PreviewSeriesRule(r.Context(), rule, limit)
	if err != nil {
		s.upstreamHTTPError(w, err, "preview series rule")
		return
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	tvgChannels := make(map[string][]int)
	for _, ch := range cat.Channels {
		key := cat.EPGKey[ch.ID]
		tvgChannels[key] = append(tvgChannels[key], ch.ID)
	}
	matches := make([]PreviewMatchDTO, 0, len(preview.Matches))
	for _, m := range preview.Matches {
		ids := append([]int(nil), tvgChannels[m.TvgID]...)
		if ids == nil {
			ids = []int{}
		}
		matches = append(matches, PreviewMatchDTO{
			ID:          strconv.Itoa(m.ID),
			TvgID:       m.TvgID,
			Title:       m.Title,
			Subtitle:    m.SubTitle,
			Description: m.Description,
			Start:       m.StartTime,
			End:         m.EndTime,
			Season:      m.Season,
			Episode:     m.Episode,
			IsNew:       m.IsNew,
			ChannelIDs:  ids,
		})
	}
	writeJSON(w, http.StatusOK, PreviewResponse{Matches: matches, Total: preview.Total, Limit: preview.Limit, Warn: preview.Warn})
}

func (s *Server) handleDeleteSeriesRule(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	key := r.PathValue("key")
	if key == "" {
		writeError(w, http.StatusBadRequest, "invalid_rule", "rule key is required")
		return
	}
	rules, err := s.SeriesRulesRaw(r.Context(), true)
	if err != nil {
		s.internalError(w, err, "load series rules")
		return
	}
	var target *dispatcharr.SeriesRule
	for i := range rules {
		if RuleKey(rules[i].TvgID, rules[i].Title, rules[i].EPGSourceID) == key {
			target = &rules[i]
			break
		}
	}
	if target == nil {
		writeError(w, http.StatusNotFound, "not_found", "series rule not found")
		return
	}
	owners, err := s.store.GetSeriesRuleOwners(r.Context())
	if err != nil {
		s.internalError(w, err, "load rule owners")
		return
	}
	if !canManage(owners[key], viewer) {
		writeError(w, http.StatusForbidden, "forbidden", "only the rule owner or an admin can delete this series rule")
		return
	}
	if err := s.ds.DeleteSeriesRule(r.Context(), target.TvgID, target.Title, target.EPGSourceID); err != nil {
		s.upstreamHTTPError(w, err, "delete series rule")
		return
	}
	_ = s.store.DeleteSeriesRuleOwner(r.Context(), key)
	s.cache.Incr(r.Context(), "tv:ver:rec")
	s.audit(r, viewer, "series_rule_delete", "series_rule", key, map[string]any{"tvg_id": target.TvgID, "title": target.Title})
	writeJSON(w, http.StatusOK, map[string]any{"success": true})
}

var _ = sort.Strings
