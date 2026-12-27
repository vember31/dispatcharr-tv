package api

import (
	"crypto/subtle"
	"encoding/json"
	"io"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
)

func (s *Server) handleHealthz(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok", "version": serverVersion()})
}

func (s *Server) handleReadyz(w http.ResponseWriter, r *http.Request) {
	if err := s.store.Ping(r.Context()); err != nil {
		s.logger.Error("readiness database check failed", "error", err)
		writeJSON(w, http.StatusServiceUnavailable, map[string]any{"status": "unavailable", "database": "error"})
		return
	}
	cacheStatus := "ok"
	if s.cache.RedisEnabled() {
		if err := s.cache.Ping(r.Context()); err != nil {
			cacheStatus = "degraded"
		}
	} else {
		cacheStatus = "memory"
	}
	writeJSON(w, http.StatusOK, map[string]any{"status": "ok", "database": "ok", "cache": cacheStatus})
}

func (s *Server) handleDispatcharrWebhook(w http.ResponseWriter, r *http.Request) {
	if s.cfg.WebhookToken == "" {
		http.NotFound(w, r)
		return
	}
	got := r.Header.Get("X-Auth-Token")
	if subtle.ConstantTimeCompare([]byte(got), []byte(s.cfg.WebhookToken)) != 1 {
		writeError(w, http.StatusUnauthorized, "unauthorized", "invalid webhook token")
		return
	}
	body, _ := io.ReadAll(io.LimitReader(r.Body, 64*1024))
	var payload map[string]any
	_ = json.Unmarshal(body, &payload)
	event := strings.ToLower(strings.TrimSpace(r.Header.Get("X-Dispatcharr-Event")))
	if event == "" {
		event = strings.ToLower(strings.TrimSpace(cpString(payload, "event")))
	}
	outcome := strings.ToLower(strings.TrimSpace(cpString(payload, "outcome")))
	if event == "" && outcome != "" && cpIntPtr(payload, "recording_id") != nil {
		event = "recording_end"
	}
	if strings.Contains(event, "recording_end") {
		if recID := cpIntPtr(payload, "recording_id"); recID != nil && *recID > 0 {
			dvr := s.dvrSettings(r.Context())
			if dvr.ComskipEnabled {
				if existing, ok, _ := s.store.GetComskipRun(r.Context(), *recID); !ok || !existing.Active() {
					now := time.Now().UTC()
					if _, err := s.store.UpsertComskipRun(r.Context(), store.ComskipRun{
						RecordingID: *recID,
						Trigger:     "auto",
						Status:      "queued",
						QueuedAt:    now,
						Detail:      map[string]any{"outcome": outcome},
					}); err != nil {
						s.logger.Warn("queue auto comskip run", "error", err, "recording", *recID)
					}
				}
			}
		}
	}
	bumpEPG, bumpRec := false, false
	switch {
	case event == "":
		bumpEPG, bumpRec = true, true
	case strings.Contains(event, "epg") || strings.Contains(event, "m3u"):
		bumpEPG = true
	case strings.Contains(event, "recording"), strings.Contains(event, "channel"), event == "epg_refresh":
		bumpRec = true
	default:
		bumpEPG, bumpRec = true, true
	}
	if bumpEPG {
		s.cache.Incr(r.Context(), "tv:ver:epg")
	}
	if bumpRec {
		s.cache.Incr(r.Context(), "tv:ver:rec")
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "event": event})
}

func (s *Server) handleAuthConfig(w http.ResponseWriter, _ *http.Request) {
	cfg := s.auth.PublicConfig()
	writeJSON(w, http.StatusOK, AuthConfigDTO{
		Issuer:   stringVal(cfg["issuer"]),
		ClientID: stringVal(cfg["client_id"]),
		Scopes:   stringSliceVal(cfg["scopes"]),
	})
}

func stringVal(v any) string {
	s, _ := v.(string)
	return s
}

func stringSliceVal(v any) []string {
	s, _ := v.([]string)
	if s == nil {
		return []string{}
	}
	return s
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request) {
	p, _ := profileFrom(r.Context())
	writeJSON(w, http.StatusOK, p)
}

func (s *Server) handleConfig(w http.ResponseWriter, r *http.Request) {
	profiles, err := s.OutputProfiles(r.Context())
	if err != nil {
		s.logger.Warn("output profiles unavailable", "error", err)
		s.metrics.upstreamErrors.WithLabelValues("outputprofiles").Inc()
		profiles = []OutputProfileDTO{}
	}
	if profiles == nil {
		profiles = []OutputProfileDTO{}
	}
	writeJSON(w, http.StatusOK, ConfigDTO{
		ServerTime: time.Now().UTC(),
		Timezone:   s.cfg.Timezone,
		Features: map[string]bool{
			"dvr":             true,
			"comskip_markers": true,
			"search":          true,
			"multi_profile":   true,
		},
		OutputProfiles: profiles,
		ServerVersion:  serverVersion(),
	})
}

func (s *Server) parseChannelID(r *http.Request) (int, bool) {
	id, err := strconv.Atoi(r.PathValue("id"))
	return id, err == nil && id > 0
}

func (s *Server) nowNextWindow(now time.Time) (time.Time, time.Time) {
	base := now.UTC().Truncate(15 * time.Minute)
	// For now/next only a short window is needed; include a couple of hours
	// of look-ahead so the "next" program is available.
	return base.Add(-2 * time.Hour), base.Add(4 * time.Hour)
}

func (s *Server) handleChannels(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	prefs, err := s.store.GetChannelPrefs(r.Context(), viewer.Sub)
	if err != nil {
		s.internalError(w, err, "load channel preferences")
		return
	}
	includeHidden := r.URL.Query().Get("include_hidden") == "true"
	now := time.Now().UTC()
	start, end := s.nowNextWindow(now)
	programs, err := s.Grid(r.Context(), start, end)
	if err != nil {
		s.internalError(w, err, "load guide window")
		return
	}
	byTVG := gridByTVGID(programs)
	resp := ChannelsResponse{ServerTime: now, Channels: []ChannelDTO{}, Groups: []ChannelGroupDTO{}}
	for _, ch := range cat.Channels {
		pref := prefs[ch.ID]
		if pref.Hidden && !includeHidden {
			continue
		}
		nowProg, nextProg := nowAndNext(gridProgramsForChannel(cat, byTVG, ch.ID), now)
		resp.Channels = append(resp.Channels, s.channelDTO(r, cat, ch, pref, nowProg, nextProg))
	}
	for _, g := range cat.Groups {
		resp.Groups = append(resp.Groups, ChannelGroupDTO{ID: g.ID, Name: g.Name})
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleChannelPreference(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	channelID, ok := s.parseChannelID(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "invalid_channel", "invalid channel id")
		return
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	if _, exists := cat.ByID[channelID]; !exists {
		writeError(w, http.StatusNotFound, "not_found", "channel not found")
		return
	}
	var req ChannelPreferenceRequest
	if err := decodeJSON(w, r, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
		return
	}
	if req.Favorite == nil && req.Hidden == nil {
		writeError(w, http.StatusBadRequest, "invalid_request", "favorite or hidden must be set")
		return
	}
	pref, err := s.store.SetChannelPref(r.Context(), viewer.Sub, channelID, req.Favorite, req.Hidden)
	if err != nil {
		s.internalError(w, err, "set channel preference")
		return
	}
	s.audit(r, viewer, "channel_preference", "channel", strconv.Itoa(channelID), map[string]any{"favorite": pref.Favorite, "hidden": pref.Hidden})
	writeJSON(w, http.StatusOK, map[string]any{
		"channel_id": channelID,
		"favorite":   pref.Favorite,
		"hidden":     pref.Hidden,
		"updated_at": pref.UpdatedAt,
	})
}

func (s *Server) handleGuide(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	now := time.Now().UTC()
	q := r.URL.Query()
	start := now.Truncate(30 * time.Minute).Add(-30 * time.Minute)
	end := start.Add(6 * time.Hour)
	if v := q.Get("start"); v != "" {
		t, err := time.Parse(time.RFC3339, v)
		if err != nil {
			writeError(w, http.StatusBadRequest, "invalid_start", "start must be RFC3339")
			return
		}
		start = t.UTC()
	}
	if v := q.Get("end"); v != "" {
		t, err := time.Parse(time.RFC3339, v)
		if err != nil {
			writeError(w, http.StatusBadRequest, "invalid_end", "end must be RFC3339")
			return
		}
		end = t.UTC()
	}
	if !end.After(start) {
		writeError(w, http.StatusBadRequest, "invalid_window", "end must be after start")
		return
	}
	if end.Sub(start) > s.cfg.MaxGuideSpan {
		writeError(w, http.StatusBadRequest, "window_too_large", "requested guide window is too large")
		return
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	prefs, err := s.store.GetChannelPrefs(r.Context(), viewer.Sub)
	if err != nil {
		s.internalError(w, err, "load channel preferences")
		return
	}
	resp, err := s.buildGuide(r.Context(), r, viewer, cat, prefs, start, end, q.Get("include_hidden") == "true")
	if err != nil {
		s.internalError(w, err, "build guide")
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleHome(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	now := time.Now().UTC()
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	prefs, err := s.store.GetChannelPrefs(r.Context(), viewer.Sub)
	if err != nil {
		s.internalError(w, err, "load channel preferences")
		return
	}
	start, end := s.nowNextWindow(now)
	programs, err := s.Grid(r.Context(), start, end)
	if err != nil {
		s.internalError(w, err, "load guide window")
		return
	}
	byTVG := gridByTVGID(programs)
	live := make([]ChannelDTO, 0, len(cat.Channels))
	for _, ch := range cat.Channels {
		pref := prefs[ch.ID]
		if pref.Hidden {
			continue
		}
		nowProg, nextProg := nowAndNext(gridProgramsForChannel(cat, byTVG, ch.ID), now)
		live = append(live, s.channelDTO(r, cat, ch, pref, nowProg, nextProg))
	}
	// Favourites first, then channel number (order already sorted by number).
	sort.SliceStable(live, func(i, j int) bool { return live[i].Favorite && !live[j].Favorite })
	if len(live) > 24 {
		live = live[:24]
	}

	recs, err := s.buildRecordingsData(r.Context(), r, viewer, false)
	if err != nil {
		s.internalError(w, err, "load recordings")
		return
	}
	cont := make([]RecordingDTO, 0)
	for _, rec := range recs.InProgress {
		if rec.Progress != nil && rec.Progress.PositionMs > 0 && !rec.Progress.Completed {
			cont = append(cont, rec)
		}
	}
	for _, rec := range recs.Completed {
		if rec.Progress != nil && rec.Progress.PositionMs > 0 && !rec.Progress.Completed && rec.Playable {
			cont = append(cont, rec)
		}
	}
	sort.SliceStable(cont, func(i, j int) bool {
		return cont[i].Progress.UpdatedAt.After(cont[j].Progress.UpdatedAt)
	})
	if len(cont) > 12 {
		cont = cont[:12]
	}
	upcoming := recs.Upcoming
	if len(upcoming) > 12 {
		upcoming = upcoming[:12]
	}
	recent := recs.Completed
	if len(recent) > 12 {
		recent = recent[:12]
	}
	writeJSON(w, http.StatusOK, HomeResponse{
		ServerTime:       now,
		ContinueWatching: cont,
		Live:             live,
		Upcoming:         upcoming,
		Recent:           recent,
	})
}

func (s *Server) handleSearch(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	resp := SearchResponse{Query: q, Channels: []ChannelDTO{}, Programs: []SearchProgramDTO{}, Recordings: []RecordingDTO{}}
	if q == "" {
		writeJSON(w, http.StatusOK, resp)
		return
	}
	needle := strings.ToLower(q)
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	prefs, err := s.store.GetChannelPrefs(r.Context(), viewer.Sub)
	if err != nil {
		s.internalError(w, err, "load channel preferences")
		return
	}
	// Matching channels
	for _, ch := range cat.Channels {
		pref := prefs[ch.ID]
		if pref.Hidden {
			continue
		}
		if strings.Contains(strings.ToLower(ch.DisplayName()), needle) || strings.Contains(strings.ToLower(ch.DisplayNumber()), needle) {
			if len(resp.Channels) < 12 {
				resp.Channels = append(resp.Channels, s.channelDTO(r, cat, ch, pref, nil, nil))
			}
		}
	}

	recData, err := s.buildRecordingsData(r.Context(), r, viewer, false)
	if err != nil {
		s.internalError(w, err, "load recordings")
		return
	}
	allRecs := append(append([]RecordingDTO{}, recData.InProgress...), recData.Completed...)
	allRecs = append(allRecs, recData.Upcoming...)
	for _, rec := range allRecs {
		if len(resp.Recordings) >= 20 {
			break
		}
		hay := strings.ToLower(strings.Join([]string{rec.Title, strPtr(rec.Subtitle), strPtr(rec.Description), rec.ChannelName}, " "))
		if strings.Contains(hay, needle) {
			resp.Recordings = append(resp.Recordings, rec)
		}
	}

	// Matching programmes in the EPG (upstream search).
	results, err := s.ds.SearchPrograms(r.Context(), q, 40)
	if err != nil {
		s.internalError(w, err, "search programs")
		return
	}
	rawRecs, _ := s.RecordingsRaw(r.Context(), true, false)
	rules, _ := s.SeriesRulesRaw(r.Context(), false)
	owners, _ := s.store.GetRecordingOwners(r.Context(), recordingIDs(rawRecs))
	ruleOwners, _ := s.store.GetSeriesRuleOwners(r.Context())
	for _, res := range results {
		channels := make([]SearchChannelDTO, 0)
		var primary *dispatcharr.Channel
		var primarySource *int
		for _, sc := range res.Channels {
			ch, ok := cat.ByID[sc.ID]
			if !ok || prefs[ch.ID].Hidden {
				continue
			}
			channels = append(channels, SearchChannelDTO{ID: ch.ID, Name: ch.DisplayName(), Number: ch.DisplayNumber()})
			if primary == nil {
				c := ch
				primary = &c
				primarySource = cat.EPGSourceID[ch.ID]
			}
		}
		if primary == nil {
			continue
		}
		p := ProgramDTO{
			ID:          strconv.Itoa(res.ID),
			ChannelID:   primary.ID,
			Title:       res.Title,
			Subtitle:    res.SubTitle,
			Description: res.Description,
			Start:       res.StartTime,
			End:         res.EndTime,
			TvgID:       strPtr(res.TvgID),
			EPGSourceID: primarySource,
		}
		if id, ok := cat.EPGSourceIDByName[res.EPGSource]; ok {
			src := id
			p.EPGSourceID = &src
		}
		gp := dispatcharr.GridProgram{
			ID:        json.RawMessage(strconv.Itoa(res.ID)),
			StartTime: res.StartTime,
			EndTime:   res.EndTime,
		}
		if rec := findProgramRecording(rawRecs, primary.ID, gp); rec != nil {
			owner := owners[rec.ID]
			p.Recording = &ProgramRecordingDTO{ID: rec.ID, Status: recordingStatus(*rec), CanManage: canManage(owner, viewer)}
		}
		for _, rule := range rules {
			if RuleMatchesProgram(rule, p.TvgID, res.Title, strPtr(res.Description), primarySource) {
				key := RuleKey(rule.TvgID, rule.Title, rule.EPGSourceID)
				p.SeriesRule = &ProgramSeriesRuleDTO{Key: key, Mode: defaultString(rule.Mode, "all"), CanManage: canManage(ruleOwners[key], viewer)}
				break
			}
		}
		resp.Programs = append(resp.Programs, SearchProgramDTO{ProgramDTO: p, EPGName: res.EPGName, Channels: channels})
	}
	writeJSON(w, http.StatusOK, resp)
}

func decodeJSON(w http.ResponseWriter, r *http.Request, dst any) error {
	r.Body = http.MaxBytesReader(w, r.Body, 1<<20)
	dec := json.NewDecoder(r.Body)
	if err := dec.Decode(dst); err != nil {
		return err
	}
	return nil
}

func (s *Server) audit(r *http.Request, viewer ProfileDTO, action, resource, resourceID string, detail map[string]any) {
	_ = s.store.AddAudit(r.Context(), store.AuditEntry{
		Sub:        viewer.Sub,
		Action:     action,
		Resource:   resource,
		ResourceID: resourceID,
		Detail:     detail,
	})
}
