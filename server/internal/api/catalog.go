package api

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
)

// Catalog is the normalized Dispatcharr channel/EPG lookup snapshot shared by
// the channels, guide, search and recording views.
type Catalog struct {
	Channels          []dispatcharr.Channel            `json:"channels"`
	Groups            []dispatcharr.ChannelGroup       `json:"groups"`
	GroupByID         map[int]dispatcharr.ChannelGroup `json:"-"`
	EPGKey            map[int]string                   `json:"epg_key"`       // channel id -> grid tvg_id / uuid key
	EPGSourceID       map[int]*int                     `json:"epg_source_id"` // channel id -> Dispatcharr EPG source id
	EPGSourceByID     map[int]*int                     `json:"-"`             // epg_data_id -> source id
	EPGDataByID       map[int]dispatcharr.EPGData      `json:"-"`
	EPGSourceName     map[int]string                   `json:"-"`
	EPGSourceIDByName map[string]int                   `json:"epg_source_id_by_name"`
	ByID              map[int]dispatcharr.Channel      `json:"-"`
	ByUUID            map[string]dispatcharr.Channel   `json:"-"`
}

func (s *Server) epgVersion(ctx context.Context) int64 { return s.cache.Version(ctx, "tv:ver:epg") }
func (s *Server) recVersion(ctx context.Context) int64 { return s.cache.Version(ctx, "tv:ver:rec") }

func (s *Server) getCachedJSON(ctx context.Context, key string, dst any) bool {
	raw, ok := s.cache.Get(ctx, key)
	if !ok {
		s.metrics.cacheOps.WithLabelValues("miss").Inc()
		return false
	}
	if err := json.Unmarshal([]byte(raw), dst); err != nil {
		s.metrics.cacheOps.WithLabelValues("decode_error").Inc()
		return false
	}
	s.metrics.cacheOps.WithLabelValues("hit").Inc()
	return true
}

func (s *Server) setCachedJSON(ctx context.Context, key string, v any, ttl time.Duration) {
	b, err := json.Marshal(v)
	if err != nil {
		return
	}
	s.cache.Set(ctx, key, string(b), ttl)
}

func (s *Server) Catalog(ctx context.Context) (*Catalog, error) {
	key := fmt.Sprintf("tv:catalog:v%d", s.epgVersion(ctx))
	var cat Catalog
	if s.getCachedJSON(ctx, key, &cat) && len(cat.Channels) >= 0 && cat.EPGKey != nil {
		cat.rebuildIndexes()
		return &cat, nil
	}
	channels, err := s.ds.Channels(ctx)
	if err != nil {
		return nil, err
	}
	groups, err := s.ds.ChannelGroups(ctx)
	if err != nil {
		return nil, err
	}
	epgData, err := s.ds.EPGData(ctx)
	if err != nil {
		return nil, err
	}
	epgSources, err := s.ds.EPGSources(ctx)
	if err != nil {
		return nil, err
	}

	cat = Catalog{
		Channels:          channels,
		Groups:            groups,
		EPGKey:            make(map[int]string, len(channels)),
		EPGSourceID:       make(map[int]*int, len(channels)),
		EPGSourceByID:     make(map[int]*int),
		EPGDataByID:       make(map[int]dispatcharr.EPGData),
		EPGSourceName:     make(map[int]string),
		EPGSourceIDByName: make(map[string]int),
	}
	sourceType := make(map[int]string, len(epgSources))
	for _, src := range epgSources {
		sourceType[src.ID] = src.SourceType
		cat.EPGSourceName[src.ID] = src.Name
		cat.EPGSourceIDByName[src.Name] = src.ID
	}
	for _, d := range epgData {
		cat.EPGDataByID[d.ID] = d
		src := d.EPGSource
		cat.EPGSourceByID[d.ID] = &src
	}
	for _, ch := range channels {
		epgDataID := ch.EPGData()
		epgRec, hasEPG := cat.EPGDataByID[epgDataID]
		var srcID int
		hasSource := false
		if hasEPG {
			srcID = epgRec.EPGSource
			hasSource = true
			if sourceType[srcID] == "dummy" {
				cat.EPGKey[ch.ID] = ch.UUID
			} else if strings.TrimSpace(epgRec.TvgID) != "" {
				cat.EPGKey[ch.ID] = epgRec.TvgID
			} else {
				cat.EPGKey[ch.ID] = ch.UUID
			}
		} else {
			cat.EPGKey[ch.ID] = ch.UUID
		}
		if hasSource {
			v := srcID
			cat.EPGSourceID[ch.ID] = &v
		}
	}
	sort.SliceStable(cat.Channels, func(i, j int) bool {
		a, b := channelSortKey(cat.Channels[i]), channelSortKey(cat.Channels[j])
		if a != b {
			return a < b
		}
		return cat.Channels[i].DisplayName() < cat.Channels[j].DisplayName()
	})
	cat.rebuildIndexes()
	s.setCachedJSON(ctx, key, &cat, 5*time.Minute)
	return &cat, nil
}

func channelSortKey(ch dispatcharr.Channel) float64 {
	if n, err := strconv.ParseFloat(strings.TrimSpace(ch.DisplayNumber()), 64); err == nil {
		return n
	}
	return 1e9
}

func (c *Catalog) rebuildIndexes() {
	c.ByID = make(map[int]dispatcharr.Channel, len(c.Channels))
	c.ByUUID = make(map[string]dispatcharr.Channel, len(c.Channels))
	for _, ch := range c.Channels {
		c.ByID[ch.ID] = ch
		c.ByUUID[ch.UUID] = ch
	}
	c.GroupByID = make(map[int]dispatcharr.ChannelGroup, len(c.Groups))
	for _, g := range c.Groups {
		c.GroupByID[g.ID] = g
	}
	if c.EPGKey == nil {
		c.EPGKey = map[int]string{}
	}
	if c.EPGSourceID == nil {
		c.EPGSourceID = map[int]*int{}
	}
}

func (c *Catalog) GroupName(id int) string {
	if g, ok := c.GroupByID[id]; ok {
		return g.Name
	}
	return ""
}

// Grid returns the raw Dispatcharr EPG programs overlapping [start, end],
// cached briefly in Dragonfly. The same programs may be shared by multiple
// channels that map to the same EPG tvg_id.
func (s *Server) Grid(ctx context.Context, start, end time.Time) ([]dispatcharr.GridProgram, error) {
	key := fmt.Sprintf("tv:grid:v%d:%d:%d", s.epgVersion(ctx), start.UTC().Unix(), end.UTC().Unix())
	var programs []dispatcharr.GridProgram
	if s.getCachedJSON(ctx, key, &programs) {
		return programs, nil
	}
	programs, err := s.ds.Grid(ctx, start, end)
	if err != nil {
		return nil, err
	}
	if programs == nil {
		programs = []dispatcharr.GridProgram{}
	}
	s.setCachedJSON(ctx, key, programs, 2*time.Minute)
	return programs, nil
}

func (s *Server) OutputProfiles(ctx context.Context) ([]OutputProfileDTO, error) {
	key := fmt.Sprintf("tv:outputprofiles:v%d", s.epgVersion(ctx))
	var out []OutputProfileDTO
	if s.getCachedJSON(ctx, key, &out) {
		return out, nil
	}
	profiles, err := s.ds.OutputProfiles(ctx)
	if err != nil {
		return nil, err
	}
	out = make([]OutputProfileDTO, 0, len(profiles))
	for _, p := range profiles {
		if p.IsActive {
			out = append(out, OutputProfileDTO{ID: p.ID, Name: p.Name})
		}
	}
	s.setCachedJSON(ctx, key, out, 10*time.Minute)
	return out, nil
}

func (s *Server) RecordingsRaw(ctx context.Context, forGuide, force bool) ([]dispatcharr.Recording, error) {
	if force {
		return s.ds.Recordings(ctx, forGuide)
	}
	key := fmt.Sprintf("tv:recordings:%t:v%d", forGuide, s.recVersion(ctx))
	var recs []dispatcharr.Recording
	if s.getCachedJSON(ctx, key, &recs) {
		return recs, nil
	}
	recs, err := s.ds.Recordings(ctx, forGuide)
	if err != nil {
		return nil, err
	}
	if recs == nil {
		recs = []dispatcharr.Recording{}
	}
	s.setCachedJSON(ctx, key, recs, 4*time.Second)
	return recs, nil
}

func (s *Server) SeriesRulesRaw(ctx context.Context, force bool) ([]dispatcharr.SeriesRule, error) {
	if force {
		return s.ds.SeriesRules(ctx)
	}
	key := fmt.Sprintf("tv:seriesrules:v%d", s.recVersion(ctx))
	var rules []dispatcharr.SeriesRule
	if s.getCachedJSON(ctx, key, &rules) {
		return rules, nil
	}
	rules, err := s.ds.SeriesRules(ctx)
	if err != nil {
		return nil, err
	}
	if rules == nil {
		rules = []dispatcharr.SeriesRule{}
	}
	s.setCachedJSON(ctx, key, rules, 5*time.Second)
	return rules, nil
}

func gridByTVGID(programs []dispatcharr.GridProgram) map[string][]dispatcharr.GridProgram {
	out := make(map[string][]dispatcharr.GridProgram)
	for _, p := range programs {
		tvg := p.TvgIDString()
		out[tvg] = append(out[tvg], p)
	}
	for k := range out {
		sort.SliceStable(out[k], func(i, j int) bool { return out[k][i].StartTime.Before(out[k][j].StartTime) })
	}
	return out
}

func gridProgramsForChannel(cat *Catalog, byTVG map[string][]dispatcharr.GridProgram, channelID int) []dispatcharr.GridProgram {
	key, ok := cat.EPGKey[channelID]
	if !ok {
		return nil
	}
	return byTVG[key]
}

func nowAndNext(programs []dispatcharr.GridProgram, now time.Time) (current, next *dispatcharr.GridProgram) {
	for i := range programs {
		p := &programs[i]
		if !p.StartTime.After(now) && p.EndTime.After(now) {
			current = p
			// The next program is the first one starting at/after the current
			// program ends (or after now).
			for j := range programs {
				q := &programs[j]
				if q.StartTime.After(p.StartTime) && q.StartTime.Before(q.EndTime) {
					next = q
					break
				}
			}
			return
		}
		if p.StartTime.After(now) {
			return nil, p
		}
	}
	return nil, nil
}

func programDTOFromGrid(p dispatcharr.GridProgram, channelID int, epgSourceID *int) ProgramDTO {
	return ProgramDTO{
		ID:          p.IDString(),
		ChannelID:   channelID,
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

func boolPtr(v bool) *bool { return &v }

func (s *Server) channelDTO(r *http.Request, cat *Catalog, ch dispatcharr.Channel, pref store.ChannelPref, nowProg, nextProg *dispatcharr.GridProgram) ChannelDTO {
	base := s.baseURL(r)
	logo := ""
	if ch.Logo() > 0 {
		logo = fmt.Sprintf("%s/api/v1/channels/%d/logo", base, ch.ID)
	}
	dto := ChannelDTO{
		ID:           ch.ID,
		UUID:         ch.UUID,
		Number:       ch.DisplayNumber(),
		Name:         ch.DisplayName(),
		GroupID:      ch.GroupID(),
		GroupName:    cat.GroupName(ch.GroupID()),
		LogoURL:      logo,
		IsRadio:      ch.IsRadio,
		IsAdult:      ch.IsAdult,
		EpgAvailable: ch.EPGData() > 0 || ch.TVGID() != "",
		Favorite:     pref.Favorite,
		Hidden:       pref.Hidden,
	}
	if nowProg != nil {
		p := programDTOFromGrid(*nowProg, ch.ID, cat.EPGSourceID[ch.ID])
		dto.Now = &p
	}
	if nextProg != nil {
		p := programDTOFromGrid(*nextProg, ch.ID, cat.EPGSourceID[ch.ID])
		dto.Next = &p
	}
	return dto
}

func (s *Server) guideChannels(cat *Catalog, prefs map[int]store.ChannelPref, base string, includeHidden bool, channels []dispatcharr.Channel) []GuideChannelDTO {
	out := make([]GuideChannelDTO, 0, len(channels))
	for _, ch := range channels {
		pref := prefs[ch.ID]
		if pref.Hidden && !includeHidden {
			continue
		}
		logo := ""
		if ch.Logo() > 0 {
			logo = fmt.Sprintf("%s/api/v1/channels/%d/logo", base, ch.ID)
		}
		out = append(out, GuideChannelDTO{
			ID:          ch.ID,
			UUID:        ch.UUID,
			Number:      ch.DisplayNumber(),
			Name:        ch.DisplayName(),
			GroupName:   cat.GroupName(ch.GroupID()),
			LogoURL:     logo,
			EPGSourceID: cat.EPGSourceID[ch.ID],
			Favorite:    pref.Favorite,
			Hidden:      pref.Hidden,
		})
	}
	return out
}

// RuleKey is the stable identifier used for series-rule ownership and DELETE
// URLs. Dispatcharr upserts series rules by (tvg_id, title, epg_source_id).
func RuleKey(tvgID, title string, epgSourceID *int) string {
	src := ""
	if epgSourceID != nil {
		src = strconv.Itoa(*epgSourceID)
	}
	sum := sha256.Sum256([]byte(tvgID + "\x1f" + title + "\x1f" + src))
	return hex.EncodeToString(sum[:12])
}

func (s *Server) seriesRuleDTOs(ctx context.Context, rules []dispatcharr.SeriesRule, viewer ProfileDTO, profileNames map[string]store.Profile) ([]SeriesRuleDTO, error) {
	owners, err := s.store.GetSeriesRuleOwners(ctx)
	if err != nil {
		return nil, err
	}
	out := make([]SeriesRuleDTO, 0, len(rules))
	for _, rule := range rules {
		key := RuleKey(rule.TvgID, rule.Title, rule.EPGSourceID)
		ownerSub := owners[key]
		dto := SeriesRuleDTO{
			Key:             key,
			TvgID:           rule.TvgID,
			Title:           rule.Title,
			Mode:            defaultString(rule.Mode, "all"),
			TitleMode:       defaultString(rule.TitleMode, "exact"),
			Description:     rule.Description,
			DescriptionMode: defaultString(rule.DescriptionMode, "contains"),
			UntaggedIsNew:   rule.UntaggedIsNew,
			ChannelID:       rule.ChannelID,
			EPGSourceID:     rule.EPGSourceID,
			OwnedByMe:       ownerSub != "" && ownerSub == viewer.Sub,
			CanManage:       canManage(ownerSub, viewer),
		}
		if ownerSub != "" {
			dto.Owner = &OwnerDTO{Sub: ownerSub, Name: displayNameFor(profileNames[ownerSub], ownerSub)}
		}
		out = append(out, dto)
	}
	return out, nil
}

func defaultString(v, fallback string) string {
	if strings.TrimSpace(v) == "" {
		return fallback
	}
	return v
}

// RuleMatchesProgram reports whether a Dispatcharr series rule applies to a
// guide program. It mirrors Dispatcharr's guide indicator logic: tvg_id and
// title must match; an optional description expression and EPG source narrow
// it further.
func RuleMatchesProgram(rule dispatcharr.SeriesRule, programTvgID, programTitle string, programDesc string, channelSource *int) bool {
	if rule.TvgID != "" && rule.TvgID != programTvgID {
		return false
	}
	if rule.Title != "" && rule.Title != programTitle {
		return false
	}
	if rule.EPGSourceID != nil {
		if channelSource == nil || *channelSource != *rule.EPGSourceID {
			return false
		}
	}
	// Description filters are evaluated by Dispatcharr when it schedules the
	// rule. For the guide badge, only match when it is empty or a simple
	// case-insensitive contains expression, avoiding false positives.
	if rule.Description != "" {
		if defaultString(rule.DescriptionMode, "contains") != "contains" {
			return false
		}
		if !strings.Contains(strings.ToLower(programDesc), strings.ToLower(rule.Description)) {
			return false
		}
	}
	return true
}

// ---------- Guide ----------

func (s *Server) buildGuide(ctx context.Context, r *http.Request, viewer ProfileDTO, cat *Catalog, prefs map[int]store.ChannelPref, start, end time.Time, includeHidden bool) (GuideResponse, error) {
	resp := GuideResponse{Start: start, End: end, Channels: []GuideChannelDTO{}, Programs: []ProgramDTO{}}
	base := s.baseURL(r)
	channels := make([]dispatcharr.Channel, 0, len(cat.Channels))
	for _, ch := range cat.Channels {
		if prefs[ch.ID].Hidden && !includeHidden {
			continue
		}
		channels = append(channels, ch)
	}
	resp.Channels = s.guideChannels(cat, prefs, base, includeHidden, cat.Channels)

	programs, err := s.Grid(ctx, start, end)
	if err != nil {
		return resp, err
	}
	byTVG := gridByTVGID(programs)

	// Recordings for the guide indicator (for_guide=true already filters out
	// finished recordings) and series rules. These are small and cached.
	guideRecs, err := s.RecordingsRaw(ctx, true, false)
	if err != nil {
		return resp, err
	}
	rules, err := s.SeriesRulesRaw(ctx, false)
	if err != nil {
		return resp, err
	}
	owners, err := s.store.GetRecordingOwners(ctx, recordingIDs(guideRecs))
	if err != nil {
		return resp, err
	}
	ruleOwners, err := s.store.GetSeriesRuleOwners(ctx)
	if err != nil {
		return resp, err
	}

	out := make([]ProgramDTO, 0, len(programs))
	for _, ch := range channels {
		for _, p := range gridProgramsForChannel(cat, byTVG, ch.ID) {
			dto := programDTOFromGrid(p, ch.ID, cat.EPGSourceID[ch.ID])
			// Recording indicator
			if rec := findProgramRecording(guideRecs, ch.ID, p); rec != nil {
				owner := owners[rec.ID]
				dto.Recording = &ProgramRecordingDTO{
					ID:        rec.ID,
					Status:    recordingStatus(*rec),
					CanManage: canManage(owner, viewer),
				}
			}
			// Series rule indicator
			for _, rule := range rules {
				if RuleMatchesProgram(rule, p.TvgIDString(), p.TitleString(), strPtr(p.Description), cat.EPGSourceID[ch.ID]) {
					key := RuleKey(rule.TvgID, rule.Title, rule.EPGSourceID)
					dto.SeriesRule = &ProgramSeriesRuleDTO{
						Key:       key,
						Mode:      defaultString(rule.Mode, "all"),
						CanManage: canManage(ruleOwners[key], viewer),
					}
					break
				}
			}
			out = append(out, dto)
		}
	}
	resp.Programs = out
	return resp, nil
}

func strPtr(p *string) string {
	if p == nil {
		return ""
	}
	return *p
}

func recordingIDs(recs []dispatcharr.Recording) []int {
	ids := make([]int, 0, len(recs))
	for _, rec := range recs {
		ids = append(ids, rec.ID)
	}
	return ids
}

func cpMap(rec dispatcharr.Recording) map[string]any {
	if rec.CustomProperties == nil {
		return map[string]any{}
	}
	return rec.CustomProperties
}

func recordingStatus(rec dispatcharr.Recording) string {
	cp := cpMap(rec)
	if s, ok := cp["status"].(string); ok && s != "" {
		return s
	}
	return "scheduled"
}

func isTerminalStatus(status string) bool {
	switch status {
	case "completed", "stopped", "interrupted", "failed":
		return true
	}
	return false
}

func cpProgram(rec dispatcharr.Recording) map[string]any {
	cp := cpMap(rec)
	if p, ok := cp["program"].(map[string]any); ok {
		return p
	}
	return map[string]any{}
}

func anyToString(v any) string {
	switch t := v.(type) {
	case string:
		return t
	case float64:
		return strconv.FormatFloat(t, 'f', -1, 64)
	case json.Number:
		return t.String()
	default:
		return ""
	}
}

func cpString(m map[string]any, key string) string {
	if m == nil {
		return ""
	}
	return anyToString(m[key])
}

func cpStringPtr(m map[string]any, key string) *string {
	if m == nil {
		return nil
	}
	if v, ok := m[key]; ok && v != nil {
		if s := anyToString(v); s != "" {
			return &s
		}
	}
	return nil
}

func cpIntPtr(m map[string]any, key string) *int {
	if m == nil {
		return nil
	}
	switch t := m[key].(type) {
	case float64:
		v := int(t)
		return &v
	case int:
		v := t
		return &v
	case json.Number:
		if v, err := t.Int64(); err == nil {
			iv := int(v)
			return &iv
		}
	}
	return nil
}

func cpMapField(m map[string]any, key string) map[string]any {
	if v, ok := m[key].(map[string]any); ok {
		return v
	}
	return nil
}

// findProgramRecording returns the active/upcoming recording covering a guide
// program on the same channel: first by exact EPG program id, then by >50%
// time overlap (recordings may include pre/post padding).
func findProgramRecording(recordings []dispatcharr.Recording, channelID int, p dispatcharr.GridProgram) *dispatcharr.Recording {
	pid := p.IDString()
	progDur := p.EndTime.Sub(p.StartTime)
	var overlapBest *dispatcharr.Recording
	var overlapBestDur time.Duration
	for i := range recordings {
		rec := &recordings[i]
		if rec.Channel != channelID {
			continue
		}
		status := recordingStatus(*rec)
		if status == "stopped" || status == "completed" || status == "interrupted" || status == "failed" {
			continue
		}
		prog := cpProgram(*rec)
		if pid != "" && cpString(prog, "id") == pid {
			return rec
		}
		start := rec.StartTime
		if start.Before(p.StartTime) {
			start = p.StartTime
		}
		end := rec.EndTime
		if end.After(p.EndTime) {
			end = p.EndTime
		}
		ov := end.Sub(start)
		if ov > 0 && (progDur <= 0 || ov*2 > progDur) && ov > overlapBestDur {
			overlapBest = rec
			overlapBestDur = ov
		}
	}
	return overlapBest
}

var errNotFound = errors.New("not found")
