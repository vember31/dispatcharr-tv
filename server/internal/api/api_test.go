package api

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/auth"
	"github.com/vember31/dispatcharr-tv/server/internal/cache"
	"github.com/vember31/dispatcharr-tv/server/internal/config"
	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
)

type fakeDispatcharr struct {
	mu            sync.Mutex
	now           time.Time
	recordings    map[int]dispatcharr.Recording
	nextRecID     int
	rules         []dispatcharr.SeriesRule
	hlsInits      int
	hlsTokens     []string
	stoppedHLS    []string
	failHLS       string
	mpegtsCalls   int
	deletedRecs   []int
	extendedRecs  []int
	comskipCalls  []int
	evaluateCalls int
	apiKeys       map[string]bool
	gridRequests  int
	createdBodies []map[string]any
}

func newFakeDispatcharr(now time.Time) *fakeDispatcharr {
	mkRec := func(id, channel int, start, end time.Time, cp map[string]any) dispatcharr.Recording {
		return dispatcharr.Recording{ID: id, Channel: channel, StartTime: start, EndTime: end, CustomProperties: cp}
	}
	return &fakeDispatcharr{
		now:       now,
		nextRecID: 100,
		apiKeys:   map[string]bool{},
		recordings: map[int]dispatcharr.Recording{
			1: mkRec(1, 1, now.Add(-30*time.Minute), now.Add(30*time.Minute), map[string]any{
				"status":    "recording",
				"file_url":  "/api/channels/recordings/1/hls/index.m3u8",
				"file_path": "/data/recordings/News/Evening News.mkv",
				"_hls_dir":  "/data/recordings/.dvr_1_hls",
				"program": map[string]any{
					"id": 501.0, "title": "Evening News", "sub_title": "Top stories", "description": "Daily news",
					"tvg_id": "news.us", "season": 1.0, "episode": 2.0, "is_new": true,
				},
			}),
			2: mkRec(2, 2, now.Add(-48*time.Hour), now.Add(-47*time.Hour), map[string]any{
				"status":         "completed",
				"file_url":       "/api/channels/recordings/2/file/",
				"file_path":      "/data/recordings/Shows/Sports/Match.mkv",
				"poster_logo_id": 22.0,
				"bytes_written":  123.0,
				"comskip":        map[string]any{"status": "completed", "mode": "mark", "edl": "Match.edl", "commercials": 1.0},
				"program": map[string]any{
					"id": 503.0, "title": "Match", "sub_title": "Final", "description": "Big match", "tvg_id": "sports.us",
				},
			}),
		},
		rules: []dispatcharr.SeriesRule{
			{TvgID: "news.us", Title: "Evening News", Mode: "new", TitleMode: "exact"},
		},
	}
}

func (f *fakeDispatcharr) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	keyOK := r.Header.Get("X-API-Key") == "ds-key"
	if r.Header.Get("X-API-Key") != "" {
		f.apiKeys[r.Header.Get("X-API-Key")] = true
	}
	f.mu.Unlock()
	if !keyOK {
		writeJSON(w, http.StatusUnauthorized, map[string]any{"detail": "bad key"})
		return
	}
	p := r.URL.Path
	switch {
	case r.Method == http.MethodGet && p == "/api/channels/channels/":
		writeJSON(w, http.StatusOK, map[string]any{
			"count": 3,
			"results": []map[string]any{
				{"id": 1, "uuid": "ch-news", "name": "News One", "channel_number": 2.0, "effective_channel_number": 2.0, "effective_name": "News One", "channel_group_id": 5, "effective_channel_group_id": 5, "epg_data_id": 101, "effective_epg_data_id": 101, "logo_id": 11, "effective_logo_id": 11, "tvg_id": "", "effective_tvg_id": "", "streams": []int{11}},
				{"id": 2, "uuid": "ch-sports", "name": "Sports", "channel_number": 1.0, "effective_channel_number": 1.0, "effective_name": "Sports", "channel_group_id": 5, "effective_channel_group_id": 5, "epg_data_id": 102, "effective_epg_data_id": 102, "logo_id": nil, "logo_id_raw": nil, "effective_logo_id": nil, "tvg_id": "", "effective_tvg_id": "", "streams": []int{12}},
				{"id": 3, "uuid": "ch-noguide", "name": "No Guide", "channel_number": 3.0, "effective_channel_number": 3.0, "effective_name": "No Guide", "channel_group_id": 5, "effective_channel_group_id": 5, "epg_data_id": nil, "effective_epg_data_id": nil, "effective_logo_id": nil, "tvg_id": nil, "streams": []int{13}},
			},
		})
	case r.Method == http.MethodGet && p == "/api/channels/groups/":
		writeJSON(w, http.StatusOK, []map[string]any{{"id": 5, "name": "General", "channel_count": 3}})
	case r.Method == http.MethodGet && p == "/api/epg/epgdata/":
		writeJSON(w, http.StatusOK, []map[string]any{
			{"id": 101, "tvg_id": "news.us", "name": "News", "epg_source": 1},
			{"id": 102, "tvg_id": "sports.us", "name": "Sports", "epg_source": 1},
		})
	case r.Method == http.MethodGet && p == "/api/epg/sources/":
		writeJSON(w, http.StatusOK, []map[string]any{{"id": 1, "name": "Guide", "source_type": "xmltv"}})
	case r.Method == http.MethodGet && p == "/api/core/outputprofiles/":
		writeJSON(w, http.StatusOK, []map[string]any{{"id": 1, "name": "AAC", "command": "ffmpeg", "parameters": "-i pipe:0", "is_active": true, "locked": false}})
	case r.Method == http.MethodGet && p == "/api/core/settings/":
		writeJSON(w, http.StatusOK, []map[string]any{
			{"key": "dvr_settings", "value": map[string]any{"comskip_enabled": true, "comskip_mode": "mark", "comskip_hw_accel": "none"}},
		})
	case r.Method == http.MethodGet && p == "/api/epg/grid/":
		f.mu.Lock()
		f.gridRequests++
		now := f.now
		f.mu.Unlock()
		progs := []map[string]any{
			{"id": 501, "start_time": now.Add(-30 * time.Minute).Format(time.RFC3339), "end_time": now.Add(30 * time.Minute).Format(time.RFC3339), "title": "Evening News", "sub_title": "Top stories", "description": "Daily news", "tvg_id": "news.us", "season": 1, "episode": 2, "is_new": true, "is_live": false, "is_premiere": false, "is_finale": false},
			{"id": 502, "start_time": now.Add(30 * time.Minute).Format(time.RFC3339), "end_time": now.Add(90 * time.Minute).Format(time.RFC3339), "title": "Late News", "description": "Later news", "tvg_id": "news.us", "is_new": false, "is_live": false, "is_premiere": false, "is_finale": false},
			{"id": 503, "start_time": now.Add(-15 * time.Minute).Format(time.RFC3339), "end_time": now.Add(45 * time.Minute).Format(time.RFC3339), "title": "Match", "sub_title": "Final", "description": "Big match", "tvg_id": "sports.us", "is_new": false, "is_live": true, "is_premiere": false, "is_finale": false},
		}
		writeJSON(w, http.StatusOK, map[string]any{"data": progs})
	case r.Method == http.MethodGet && p == "/api/epg/programs/search/":
		q := strings.ToLower(r.URL.Query().Get("title"))
		if q == "bad(" {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid query"})
			return
		}
		f.mu.Lock()
		now := f.now
		f.mu.Unlock()
		results := []map[string]any{}
		if strings.Contains("match", q) {
			results = append(results, map[string]any{
				"id": 503, "title": "Match", "sub_title": "Final", "description": "Big match",
				"start_time": now.Add(-15 * time.Minute).Format(time.RFC3339), "end_time": now.Add(45 * time.Minute).Format(time.RFC3339),
				"tvg_id": "sports.us", "epg_source": "Guide", "epg_name": "Sports",
				"channels": []map[string]any{{"id": 2, "name": "Sports", "channel_number": 1.0, "channel_group": "General", "tvg_id": "sports.us"}},
			})
		}
		writeJSON(w, http.StatusOK, map[string]any{"count": len(results), "results": results})
	case strings.HasPrefix(p, "/api/channels/recordings/"):
		f.handleRecordings(w, r)
	case strings.HasPrefix(p, "/api/channels/series-rules/"):
		f.handleSeriesRules(w, r)
	case strings.HasPrefix(p, "/api/channels/logos/") && strings.HasSuffix(p, "/cache/"):
		w.Header().Set("Content-Type", "image/png")
		w.Header().Set("Cache-Control", "public, max-age=604800")
		_, _ = w.Write([]byte{0x89, 'P', 'N', 'G', 1, 2, 3})
	case strings.HasPrefix(p, "/proxy/ts/stream/"):
		f.handleLiveStream(w, r)
	case strings.HasPrefix(p, "/proxy/hls/"):
		f.handleUpstreamHLS(w, r)
	case strings.HasPrefix(p, "/api/proxy/hls/sessions/"):
		token := strings.TrimSuffix(strings.TrimPrefix(p, "/api/proxy/hls/sessions/"), "/")
		f.mu.Lock()
		f.stoppedHLS = append(f.stoppedHLS, token)
		f.mu.Unlock()
		w.WriteHeader(http.StatusNoContent)
	default:
		writeJSON(w, http.StatusNotFound, map[string]any{"detail": "not found: " + p})
	}
}

func (f *fakeDispatcharr) handleRecordings(w http.ResponseWriter, r *http.Request) {
	rest := strings.TrimPrefix(r.URL.Path, "/api/channels/recordings/")
	if rest == "" {
		switch r.Method {
		case http.MethodGet:
			forGuide := r.URL.Query().Get("for_guide") == "true"
			f.mu.Lock()
			list := make([]dispatcharr.Recording, 0, len(f.recordings))
			for _, rec := range f.recordings {
				if forGuide {
					st := recordingStatus(rec)
					if st == "completed" || st == "stopped" || st == "interrupted" || st == "failed" {
						continue
					}
				}
				list = append(list, rec)
			}
			f.mu.Unlock()
			writeJSON(w, http.StatusOK, list)
		case http.MethodPost:
			var body map[string]any
			_ = json.NewDecoder(r.Body).Decode(&body)
			format, _ := body["start_time"].(string)
			endFormat, _ := body["end_time"].(string)
			start, _ := time.Parse(time.RFC3339, format)
			end, _ := time.Parse(time.RFC3339, endFormat)
			channelID := 0
			switch v := body["channel"].(type) {
			case string:
				_, _ = fmt.Sscanf(v, "%d", &channelID)
			case float64:
				channelID = int(v)
			}
			cp, _ := body["custom_properties"].(map[string]any)
			f.mu.Lock()
			f.nextRecID++
			id := f.nextRecID
			rec := dispatcharr.Recording{ID: id, Channel: channelID, StartTime: start, EndTime: end, CustomProperties: cp}
			if cp == nil {
				rec.CustomProperties = map[string]any{}
			}
			rec.CustomProperties["status"] = "scheduled"
			f.recordings[id] = rec
			f.createdBodies = append(f.createdBodies, body)
			f.mu.Unlock()
			writeJSON(w, http.StatusCreated, rec)
		}
		return
	}
	parts := strings.Split(strings.Trim(rest, "/"), "/")
	id := 0
	_, _ = fmt.Sscanf(parts[0], "%d", &id)
	if id == 0 {
		http.NotFound(w, r)
		return
	}
	if len(parts) == 1 {
		switch r.Method {
		case http.MethodGet:
			f.mu.Lock()
			rec, ok := f.recordings[id]
			f.mu.Unlock()
			if !ok {
				writeJSON(w, http.StatusNotFound, map[string]any{"detail": "not found"})
				return
			}
			writeJSON(w, http.StatusOK, rec)
		case http.MethodDelete:
			f.mu.Lock()
			_, ok := f.recordings[id]
			if ok {
				delete(f.recordings, id)
				f.deletedRecs = append(f.deletedRecs, id)
			}
			f.mu.Unlock()
			if !ok {
				writeJSON(w, http.StatusNotFound, map[string]any{"detail": "not found"})
				return
			}
			w.WriteHeader(http.StatusNoContent)
		case http.MethodPatch, http.MethodPut:
			var body map[string]any
			_ = json.NewDecoder(r.Body).Decode(&body)
			f.mu.Lock()
			rec, ok := f.recordings[id]
			if ok {
				if cp, has := body["custom_properties"].(map[string]any); has {
					rec.CustomProperties = cp
					f.recordings[id] = rec
				}
			}
			f.mu.Unlock()
			if !ok {
				writeJSON(w, http.StatusNotFound, map[string]any{"detail": "not found"})
				return
			}
			writeJSON(w, http.StatusOK, rec)
		}
		return
	}
	action := parts[1]
	switch action {
	case "stop":
		f.mu.Lock()
		rec, ok := f.recordings[id]
		if ok {
			rec.CustomProperties["status"] = "stopped"
			f.recordings[id] = rec
		}
		f.mu.Unlock()
		if !ok {
			writeJSON(w, http.StatusNotFound, map[string]any{"detail": "not found"})
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{"success": true})
	case "extend":
		f.mu.Lock()
		f.extendedRecs = append(f.extendedRecs, id)
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"success": true})
	case "comskip":
		f.mu.Lock()
		f.comskipCalls = append(f.comskipCalls, id)
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"success": true, "queued": true})
	case "file":
		f.mu.Lock()
		rec, ok := f.recordings[id]
		f.mu.Unlock()
		if !ok {
			writeJSON(w, http.StatusNotFound, map[string]any{"error": "not found"})
			return
		}
		if id == 1 {
			w.Header().Set("Location", "http://dispatcharr.internal/api/channels/recordings/1/hls/index.m3u8")
			w.WriteHeader(http.StatusFound)
			return
		}
		if rec.StartTime.IsZero() {
			w.WriteHeader(http.StatusNotFound)
			return
		}
		if rng := r.Header.Get("Range"); rng == "bytes=0-3" {
			w.Header().Set("Content-Type", "video/x-matroska")
			w.Header().Set("Content-Range", "bytes 0-3/10")
			w.Header().Set("Accept-Ranges", "bytes")
			w.Header().Set("Content-Length", "4")
			w.WriteHeader(http.StatusPartialContent)
			_, _ = w.Write([]byte("0123"))
			return
		}
		w.Header().Set("Content-Type", "video/x-matroska")
		w.Header().Set("Accept-Ranges", "bytes")
		_, _ = w.Write([]byte("0123456789"))
	case "hls":
		seg := strings.Join(parts[2:], "/")
		if seg == "index.m3u8" {
			body := "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-PLAYLIST-TYPE:EVENT\n#EXT-X-TARGETDURATION:2\n#EXTINF:2.0,\n" +
				"http://" + r.Host + "/api/channels/recordings/1/hls/seg_00001.ts?token=abc\n"
			w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
			_, _ = w.Write([]byte(body))
			return
		}
		if seg == "seg_00001.ts" {
			w.Header().Set("Content-Type", "video/mp2t")
			_, _ = w.Write([]byte("DVRSEG"))
			return
		}
		writeJSON(w, http.StatusNotFound, map[string]any{"error": "HLS file not found"})
	}
}

func (f *fakeDispatcharr) handleSeriesRules(w http.ResponseWriter, r *http.Request) {
	rest := strings.TrimPrefix(r.URL.Path, "/api/channels/series-rules/")
	switch {
	case rest == "" && r.Method == http.MethodGet:
		f.mu.Lock()
		rules := append([]dispatcharr.SeriesRule(nil), f.rules...)
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"rules": rules})
	case rest == "" && r.Method == http.MethodPost:
		var rule dispatcharr.SeriesRule
		_ = json.NewDecoder(r.Body).Decode(&rule)
		if rule.Mode == "" {
			rule.Mode = "all"
		}
		if rule.TitleMode == "" {
			rule.TitleMode = "exact"
		}
		if rule.DescriptionMode == "" {
			rule.DescriptionMode = "contains"
		}
		f.mu.Lock()
		found := false
		for i := range f.rules {
			if f.rules[i].TvgID == rule.TvgID && f.rules[i].Title == rule.Title && intPtrEq(f.rules[i].EPGSourceID, rule.EPGSourceID) {
				f.rules[i] = rule
				found = true
			}
		}
		if !found {
			f.rules = append(f.rules, rule)
		}
		rules := append([]dispatcharr.SeriesRule(nil), f.rules...)
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"success": true, "rules": rules})
	case rest == "" && r.Method == http.MethodDelete:
		tvg := r.URL.Query().Get("tvg_id")
		title := r.URL.Query().Get("title")
		f.mu.Lock()
		kept := make([]dispatcharr.SeriesRule, 0, len(f.rules))
		for _, rule := range f.rules {
			if rule.TvgID == tvg && (title == "" || rule.Title == title) {
				continue
			}
			kept = append(kept, rule)
		}
		f.rules = kept
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"success": true, "rules": kept})
	case rest == "evaluate/" && r.Method == http.MethodPost:
		f.mu.Lock()
		f.evaluateCalls++
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{"success": true})
	case rest == "preview/" && r.Method == http.MethodPost:
		var body map[string]any
		_ = json.NewDecoder(r.Body).Decode(&body)
		f.mu.Lock()
		now := f.now
		f.mu.Unlock()
		writeJSON(w, http.StatusOK, map[string]any{
			"matches": []map[string]any{{
				"id": 503, "tvg_id": "sports.us", "title": "Match", "sub_title": "Final", "description": "Big match",
				"start_time": now.Add(-15 * time.Minute).Format(time.RFC3339), "end_time": now.Add(45 * time.Minute).Format(time.RFC3339),
				"season": nil, "episode": nil, "is_new": false,
			}},
			"total": 1, "limit": 25, "epg_found": true, "warn": false,
		})
	default:
		writeJSON(w, http.StatusNotFound, map[string]any{"detail": "not found: " + r.URL.Path})
	}
}

func intPtrEq(a, b *int) bool {
	if a == nil || b == nil {
		return a == nil && b == nil
	}
	return *a == *b
}

func (f *fakeDispatcharr) handleLiveStream(w http.ResponseWriter, r *http.Request) {
	uuid := strings.TrimPrefix(r.URL.Path, "/proxy/ts/stream/")
	format := r.URL.Query().Get("output_format")
	if format == "hls" {
		f.mu.Lock()
		f.hlsInits++
		n := f.hlsInits
		fail := f.failHLS
		f.mu.Unlock()
		if fail != "" {
			writeJSON(w, http.StatusServiceUnavailable, map[string]any{"error": fail})
			return
		}
		token := fmt.Sprintf("hls-%s-%d", uuid, n)
		f.mu.Lock()
		f.hlsTokens = append(f.hlsTokens, token)
		f.mu.Unlock()
		w.Header().Set("Location", "/proxy/hls/"+token+"/index.m3u8")
		w.WriteHeader(http.StatusFound)
		return
	}
	f.mu.Lock()
	f.mpegtsCalls++
	f.mu.Unlock()
	w.Header().Set("Content-Type", "video/mp2t")
	_, _ = w.Write([]byte("MPEGTSSTREAM"))
}

func (f *fakeDispatcharr) handleUpstreamHLS(w http.ResponseWriter, r *http.Request) {
	rest := strings.TrimPrefix(r.URL.Path, "/proxy/hls/")
	parts := strings.Split(strings.Trim(rest, "/"), "/")
	if len(parts) != 2 {
		http.NotFound(w, r)
		return
	}
	token, file := parts[0], parts[1]
	if file == "index.m3u8" {
		if strings.Contains(token, "gone") {
			writeJSON(w, http.StatusGone, map[string]any{"error": "Stream stopped"})
			return
		}
		w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
		_, _ = w.Write([]byte("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:1\n#EXTINF:2.0,\n1.ts\n#EXTINF:2.0,\n2.ts\n"))
		return
	}
	if strings.HasSuffix(file, ".ts") {
		w.Header().Set("Content-Type", "video/mp2t")
		_, _ = w.Write([]byte("TSSEG-" + strings.TrimSuffix(file, ".ts")))
		return
	}
	http.NotFound(w, r)
}

type testEnv struct {
	fake    *fakeDispatcharr
	ds      *httptest.Server
	store   *store.MemoryStore
	cache   *cache.Cache
	cfg     config.Config
	newUser func(sub, name string, admin bool) *httptest.Server
}

func newTestEnv(t *testing.T) *testEnv {
	t.Helper()
	now := time.Now().UTC().Truncate(time.Second)
	fake := newFakeDispatcharr(now)
	ds := httptest.NewServer(fake)
	t.Cleanup(ds.Close)

	logger := slog.New(slog.NewTextHandler(io.Discard, nil))
	st := store.NewMemory()
	c, err := cache.New("", logger)
	if err != nil {
		t.Fatal(err)
	}
	root := t.TempDir()
	if err := os.MkdirAll(filepath.Join(root, "Shows", "Sports"), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "Shows", "Sports", "Match.edl"), []byte("10.0 20.0 0\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	cfg := config.Config{
		SessionSecret:    "test-session-secret",
		RecordingsRoot:   root,
		RecordingsPrefix: "/data/recordings",
		MaxGuideSpan:     24 * time.Hour,
		MaxStreamAge:     6 * time.Hour,
		MaxRecordPlay:    12 * time.Hour,
		Timezone:         "America/Chicago",
		WebhookToken:     "webhook-secret",
		AdminGroups:      []string{"Administrators"},
		AdminRoles:       []string{"admin"},
	}
	client := dispatcharr.New(ds.URL, "ds-key")
	env := &testEnv{fake: fake, ds: ds, store: st, cache: c, cfg: cfg}
	env.newUser = func(sub, name string, admin bool) *httptest.Server {
		authSvc, err := auth.NewService(context.Background(), auth.Config{DevSub: sub, DevName: name, DevAdmin: admin}, c, logger)
		if err != nil {
			t.Fatal(err)
		}
		srv := New(cfg, logger, st, c, client, authSvc)
		ts := httptest.NewServer(srv.Handler())
		t.Cleanup(ts.Close)
		return ts
	}
	return env
}

func doReq(t *testing.T, method, url, token string, body any) (*http.Response, []byte) {
	t.Helper()
	var rdr io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			t.Fatal(err)
		}
		rdr = bytes.NewReader(b)
	}
	req, err := http.NewRequest(method, url, rdr)
	if err != nil {
		t.Fatal(err)
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(resp.Body)
	return resp, data
}

func decodeBody[T any](t *testing.T, data []byte) T {
	t.Helper()
	var out T
	if err := json.Unmarshal(data, &out); err != nil {
		t.Fatalf("decode %s: %v", string(data), err)
	}
	return out
}

func TestAuthRequiredAndConfig(t *testing.T) {
	env := newTestEnv(t)
	bff := env.newUser("user-a", "Alice", false)
	resp, _ := doReq(t, http.MethodGet, bff.URL+"/api/v1/channels", "", nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 without token, got %d", resp.StatusCode)
	}
	resp, data := doReq(t, http.MethodGet, bff.URL+"/api/v1/auth/config", "", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("auth config: %d %s", resp.StatusCode, data)
	}
	resp, data = doReq(t, http.MethodGet, bff.URL+"/api/v1/me", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("me: %d %s", resp.StatusCode, data)
	}
	me := decodeBody[ProfileDTO](t, data)
	if me.Sub != "user-a" || me.DisplayName != "Alice" || me.IsAdmin {
		t.Fatalf("unexpected me: %+v", me)
	}
	resp, _ = doReq(t, http.MethodGet, bff.URL+"/api/v1/config", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("config: %d", resp.StatusCode)
	}
}

func TestChannelsGuidePrefsAndHome(t *testing.T) {
	env := newTestEnv(t)
	bff := env.newUser("user-a", "Alice", false)

	resp, data := doReq(t, http.MethodGet, bff.URL+"/api/v1/channels", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("channels: %d %s", resp.StatusCode, data)
	}
	chans := decodeBody[ChannelsResponse](t, data)
	if len(chans.Channels) != 3 {
		t.Fatalf("expected 3 channels, got %d", len(chans.Channels))
	}
	// Sorted by number: Sports (1), News (2), No Guide (3)
	if chans.Channels[0].Name != "Sports" || chans.Channels[1].Name != "News One" || chans.Channels[1].Number != "2" {
		t.Fatalf("unexpected channel order/numbers: %+v", chans.Channels)
	}
	news := chans.Channels[1]
	if news.Now == nil || news.Now.Title != "Evening News" || news.Next == nil || news.Next.Title != "Late News" {
		t.Fatalf("unexpected now/next for news: now=%+v next=%+v", news.Now, news.Next)
	}
	if news.GroupName != "General" || !strings.HasSuffix(news.LogoURL, "/api/v1/channels/1/logo") {
		t.Fatalf("unexpected group/logo: %+v", news)
	}

	// Favourite + hide preference, then verify /channels hides it and /home moves favourites first.
	resp, data = doReq(t, http.MethodPut, bff.URL+"/api/v1/channels/3/preference", "dev", map[string]any{"favorite": true})
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("pref: %d %s", resp.StatusCode, data)
	}
	resp, data = doReq(t, http.MethodPut, bff.URL+"/api/v1/channels/2/preference", "dev", map[string]any{"hidden": true})
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("pref: %d %s", resp.StatusCode, data)
	}
	resp, data = doReq(t, http.MethodGet, bff.URL+"/api/v1/channels", "dev", nil)
	chans = decodeBody[ChannelsResponse](t, data)
	if len(chans.Channels) != 2 {
		t.Fatalf("expected hidden channel to be excluded, got %d", len(chans.Channels))
	}
	resp, data = doReq(t, http.MethodGet, bff.URL+"/api/v1/channels?include_hidden=true", "dev", nil)
	chans = decodeBody[ChannelsResponse](t, data)
	if len(chans.Channels) != 3 {
		t.Fatalf("expected include_hidden to return 3, got %d", len(chans.Channels))
	}

	resp, data = doReq(t, http.MethodGet, bff.URL+"/api/v1/home", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("home: %d %s", resp.StatusCode, data)
	}
	home := decodeBody[HomeResponse](t, data)
	if len(home.Live) != 2 || !home.Live[0].Favorite || home.Live[0].Name != "No Guide" {
		t.Fatalf("expected hidden removed and favourite first, got %+v", home.Live)
	}
	if len(home.Recent) != 1 || home.Recent[0].Title != "Match" {
		t.Fatalf("expected recent completed recording Match, got %+v", home.Recent)
	}
	// Unowned recordings are manageable only by admins; Alice is not an admin.
	if home.Recent[0].Owner != nil || home.Recent[0].CanManage {
		t.Fatalf("non-admin should not manage unowned recording: %+v", home.Recent[0])
	}
	if home.Recent[0].Comskip == nil || len(home.Recent[0].Comskip.Markers) != 1 || home.Recent[0].Comskip.Markers[0].StartMs != 10000 {
		t.Fatalf("expected comskip markers from EDL, got %+v", home.Recent[0].Comskip)
	}

	// Guide: news programme should carry recording indicator + series rule badge.
	now := time.Now().UTC()
	resp, data = doReq(t, http.MethodGet, bff.URL+"/api/v1/guide?start="+now.Add(-time.Hour).Format(time.RFC3339)+"&end="+now.Add(2*time.Hour).Format(time.RFC3339), "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("guide: %d %s", resp.StatusCode, data)
	}
	guide := decodeBody[GuideResponse](t, data)
	var evening *ProgramDTO
	for i := range guide.Programs {
		if guide.Programs[i].ChannelID == 1 && guide.Programs[i].Title == "Evening News" {
			evening = &guide.Programs[i]
		}
	}
	if evening == nil {
		t.Fatalf("Evening News not found in guide (%d programs)", len(guide.Programs))
	}
	if evening.Recording == nil || evening.Recording.ID != 1 || evening.Recording.Status != "recording" || evening.Recording.CanManage {
		t.Fatalf("unexpected recording merge: %+v", evening.Recording)
	}
	if evening.SeriesRule == nil || evening.SeriesRule.Mode != "new" || evening.SeriesRule.CanManage {
		t.Fatalf("unexpected series rule merge: %+v", evening.SeriesRule)
	}
	if evening.Season == nil || *evening.Season != 1 || evening.Episode == nil || *evening.Episode != 2 {
		t.Fatalf("unexpected season/episode: %+v", evening)
	}

	// Bad window.
	resp, _ = doReq(t, http.MethodGet, bff.URL+"/api/v1/guide?start="+now.Format(time.RFC3339)+"&end="+now.Add(-time.Hour).Format(time.RFC3339), "dev", nil)
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 for inverted window, got %d", resp.StatusCode)
	}
}

func TestRecordingLifecycleAndOwnership(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", false)
	bob := env.newUser("user-b", "Bob", false)
	admin := env.newUser("admin", "Admin", true)

	now := time.Now().UTC().Truncate(time.Second)
	start := now.Add(2 * time.Hour)
	end := start.Add(time.Hour)
	body := map[string]any{
		"channel_id": 1,
		"program": map[string]any{
			"id": "777", "title": "Future Show", "subtitle": "Ep", "description": "Desc",
			"start": start.Format(time.RFC3339), "end": end.Format(time.RFC3339),
			"tvg_id": "news.us", "is_new": true,
		},
	}
	resp, data := doReq(t, http.MethodPost, alice.URL+"/api/v1/recordings", "dev", body)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("create recording: %d %s", resp.StatusCode, data)
	}
	created := decodeBody[RecordingDTO](t, data)
	if created.ID <= 2 || !created.OwnedByMe || !created.CanManage || created.Owner == nil || created.Owner.Name != "Alice" {
		t.Fatalf("unexpected created recording: %+v", created)
	}
	if created.Status != "scheduled" || created.Title != "Future Show" || created.Start.Equal(start) == false {
		t.Fatalf("unexpected scheduling fields: %+v", created)
	}
	// Dispatcharr received the program object in custom_properties.program.
	env.fake.mu.Lock()
	if len(env.fake.createdBodies) != 1 {
		t.Fatalf("expected one created body, got %d", len(env.fake.createdBodies))
	}
	cp, _ := env.fake.createdBodies[0]["custom_properties"].(map[string]any)
	prog, _ := cp["program"].(map[string]any)
	if prog == nil || prog["title"] != "Future Show" || prog["id"].(float64) != 777 {
		t.Fatalf("unexpected upstream program payload: %+v", env.fake.createdBodies[0])
	}
	env.fake.mu.Unlock()

	// Bob can see the shared DVR but cannot delete Alice's recording.
	resp, data = doReq(t, http.MethodGet, bob.URL+"/api/v1/recordings", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("bob recordings: %d %s", resp.StatusCode, data)
	}
	bobRecs := decodeBody[RecordingsResponse](t, data)
	found := false
	for _, rec := range bobRecs.Upcoming {
		if rec.ID == created.ID {
			found = true
			if rec.OwnedByMe || rec.CanManage || rec.Owner == nil || rec.Owner.Name != "Alice" {
				t.Fatalf("bob ownership flags wrong: %+v", rec)
			}
		}
	}
	if !found {
		t.Fatal("bob should see Alice's upcoming recording")
	}
	resp, _ = doReq(t, http.MethodDelete, fmt.Sprintf("%s/api/v1/recordings/%d", bob.URL, created.ID), "dev", nil)
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for Bob deleting Alice's recording, got %d", resp.StatusCode)
	}
	resp, _ = doReq(t, http.MethodPost, fmt.Sprintf("%s/api/v1/recordings/%d/stop", bob.URL, created.ID), "dev", nil)
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for Bob stopping Alice's recording, got %d", resp.StatusCode)
	}
	// Alice can extend and eventually delete her own recording.
	resp, data = doReq(t, http.MethodPost, fmt.Sprintf("%s/api/v1/recordings/%d/extend", alice.URL, created.ID), "dev", map[string]any{"extra_minutes": 15})
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("alice extend: %d %s", resp.StatusCode, data)
	}
	// Admin can delete Alice's recording.
	resp, data = doReq(t, http.MethodDelete, fmt.Sprintf("%s/api/v1/recordings/%d", admin.URL, created.ID), "dev", nil)
	if resp.StatusCode != http.StatusNoContent {
		t.Fatalf("admin delete: %d %s", resp.StatusCode, data)
	}
	env.fake.mu.Lock()
	if len(env.fake.deletedRecs) != 1 || env.fake.deletedRecs[0] != created.ID {
		t.Fatalf("expected fake delete of %d, got %v", created.ID, env.fake.deletedRecs)
	}
	env.fake.mu.Unlock()

	// Non-admin cannot delete an unowned recording created outside the app.
	resp, _ = doReq(t, http.MethodDelete, bob.URL+"/api/v1/recordings/2", "dev", nil)
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for deleting unowned recording, got %d", resp.StatusCode)
	}
	// A recording whose end is in the past is rejected by Dispatcharr; our fake
	// accepts it, so validate BFF-side bad input only.
	resp, _ = doReq(t, http.MethodPost, alice.URL+"/api/v1/recordings", "dev", map[string]any{"channel_id": 1})
	if resp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 for missing times, got %d", resp.StatusCode)
	}
}

func TestSeriesRuleOwnership(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", false)
	bob := env.newUser("user-b", "Bob", false)
	admin := env.newUser("admin", "Admin", true)

	ruleBody := map[string]any{"tvg_id": "sports.us", "title": "Match", "mode": "all"}
	resp, data := doReq(t, http.MethodPost, alice.URL+"/api/v1/series-rules", "dev", ruleBody)
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("create rule: %d %s", resp.StatusCode, data)
	}
	created := decodeBody[struct {
		Rule  *SeriesRuleDTO  `json:"rule"`
		Rules []SeriesRuleDTO `json:"rules"`
	}](t, data)
	if created.Rule == nil || !created.Rule.OwnedByMe || !created.Rule.CanManage || created.Rule.Owner == nil || created.Rule.Owner.Name != "Alice" {
		t.Fatalf("unexpected created rule: %+v", created.Rule)
	}
	key := created.Rule.Key
	if key == "" {
		t.Fatal("rule key is empty")
	}
	// Bob cannot delete or overwrite Alice's rule.
	resp, _ = doReq(t, http.MethodDelete, bob.URL+"/api/v1/series-rules/"+key, "dev", nil)
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 deleting Alice's rule as Bob, got %d", resp.StatusCode)
	}
	resp, _ = doReq(t, http.MethodPost, bob.URL+"/api/v1/series-rules", "dev", ruleBody)
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 overwriting Alice's rule as Bob, got %d", resp.StatusCode)
	}
	// Bob cannot take over the rule that was created outside the app (Evening News).
	resp, _ = doReq(t, http.MethodPost, bob.URL+"/api/v1/series-rules", "dev", map[string]any{"tvg_id": "news.us", "title": "Evening News", "mode": "all"})
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 taking over unowned rule as Bob, got %d", resp.StatusCode)
	}
	// Admin can modify the unowned rule.
	resp, data = doReq(t, http.MethodPost, admin.URL+"/api/v1/series-rules", "dev", map[string]any{"tvg_id": "news.us", "title": "Evening News", "mode": "all"})
	if resp.StatusCode != http.StatusCreated {
		t.Fatalf("admin take over rule: %d %s", resp.StatusCode, data)
	}
	// Preview works for anyone and maps tvg_id to channel ids.
	resp, data = doReq(t, http.MethodPost, bob.URL+"/api/v1/series-rules/preview", "dev", map[string]any{"tvg_id": "sports.us", "title": "Match", "title_mode": "exact"})
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("preview: %d %s", resp.StatusCode, data)
	}
	preview := decodeBody[PreviewResponse](t, data)
	if len(preview.Matches) != 1 || len(preview.Matches[0].ChannelIDs) != 1 || preview.Matches[0].ChannelIDs[0] != 2 {
		t.Fatalf("unexpected preview: %+v", preview)
	}
	// Alice deletes her own rule.
	resp, data = doReq(t, http.MethodDelete, alice.URL+"/api/v1/series-rules/"+key, "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("alice delete rule: %d %s", resp.StatusCode, data)
	}
	env.fake.mu.Lock()
	if env.fake.evaluateCalls == 0 {
		t.Fatal("expected series rule evaluation call")
	}
	env.fake.mu.Unlock()
}

func TestProgressAndSearch(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", false)

	// Save 40% progress on completed recording 2.
	resp, data := doReq(t, http.MethodPut, alice.URL+"/api/v1/recordings/2/progress", "dev", map[string]any{"position_ms": 4000, "duration_ms": 10000})
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("progress: %d %s", resp.StatusCode, data)
	}
	wp := decodeBody[WatchProgressDTO](t, data)
	if wp.Completed || wp.PositionMs != 4000 {
		t.Fatalf("unexpected progress: %+v", wp)
	}
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/home", "dev", nil)
	home := decodeBody[HomeResponse](t, data)
	if resp.StatusCode != http.StatusOK || len(home.ContinueWatching) != 1 || home.ContinueWatching[0].ID != 2 || home.ContinueWatching[0].Progress == nil {
		t.Fatalf("expected continue watching with recording 2, got %+v", home.ContinueWatching)
	}
	// 96% auto-completes and drops out of continue watching.
	resp, data = doReq(t, http.MethodPut, alice.URL+"/api/v1/recordings/2/progress", "dev", map[string]any{"position_ms": 9600, "duration_ms": 10000})
	wp = decodeBody[WatchProgressDTO](t, data)
	if !wp.Completed {
		t.Fatalf("expected auto-complete at 96%%, got %+v", wp)
	}
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/home", "dev", nil)
	home = decodeBody[HomeResponse](t, data)
	if len(home.ContinueWatching) != 0 {
		t.Fatalf("expected completed recording removed from continue watching, got %+v", home.ContinueWatching)
	}

	// Search merges channel/recording/program matches; malformed upstream query returns no programs, not an error.
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/search?q=match", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("search: %d %s", resp.StatusCode, data)
	}
	sr := decodeBody[SearchResponse](t, data)
	if len(sr.Programs) != 1 || sr.Programs[0].Title != "Match" || len(sr.Programs[0].Channels) != 1 || sr.Programs[0].Channels[0].ID != 2 {
		t.Fatalf("unexpected program search results: %+v", sr.Programs)
	}
	if len(sr.Recordings) != 1 || sr.Recordings[0].ID != 2 {
		t.Fatalf("unexpected recording search results: %+v", sr.Recordings)
	}
	// The search result should carry the active series rule after Alice creates it.
	doReq(t, http.MethodPost, alice.URL+"/api/v1/series-rules", "dev", map[string]any{"tvg_id": "sports.us", "title": "Match", "mode": "all"})
	env.cache.Incr(context.Background(), "tv:ver:rec")
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/search?q=match", "dev", nil)
	sr = decodeBody[SearchResponse](t, data)
	if len(sr.Programs) != 1 || sr.Programs[0].SeriesRule == nil || sr.Programs[0].SeriesRule.Mode != "all" {
		t.Fatalf("expected series rule badge on search result: %+v", sr.Programs)
	}
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/search?q=bad(", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("malformed upstream search should not fail: %d %s", resp.StatusCode, data)
	}
}

func TestLivePlaybackHLSAndMPEGTS(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", false)
	bob := env.newUser("user-b", "Bob", false)

	device := map[string]any{"format": "hls", "device_id": "living-room"}
	resp, data := doReq(t, http.MethodPost, alice.URL+"/api/v1/channels/1/play", "dev", device)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("play: %d %s", resp.StatusCode, data)
	}
	play := decodeBody[PlayResponse](t, data)
	if play.Kind != "hls" || !strings.Contains(play.URL, "/stream/live/") || !strings.HasSuffix(play.URL, "/index.m3u8") {
		t.Fatalf("unexpected play response: %+v", play)
	}
	if resp, _ := doReq(t, http.MethodGet, play.URL, "", nil); resp.StatusCode != http.StatusOK {
		t.Fatalf("playlist status: %d", resp.StatusCode)
	}
	resp, data = doReq(t, http.MethodGet, play.URL, "", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("playlist: %d %s", resp.StatusCode, data)
	}
	body := string(data)
	u, _ := url.Parse(play.URL)
	base := strings.TrimSuffix(play.URL, "/index.m3u8")
	pathBase := strings.TrimSuffix(u.Path, "/index.m3u8")
	if !strings.Contains(body, pathBase+"/1.ts") || !strings.Contains(body, pathBase+"/2.ts") || strings.Contains(body, "dispatcharr") {
		t.Fatalf("playlist was not rewritten to BFF URLs: %s", body)
	}
	resp, data = doReq(t, http.MethodGet, base+"/1.ts", "", nil)
	if resp.StatusCode != http.StatusOK || string(data) != "TSSEG-1" || resp.Header.Get("Content-Type") != "video/mp2t" {
		t.Fatalf("segment: %d %q %q", resp.StatusCode, data, resp.Header.Get("Content-Type"))
	}
	// Bob cannot stop Alice's session.
	resp, _ = doReq(t, http.MethodPost, bob.URL+"/api/v1/streams/"+play.SessionID+"/stop", "dev", nil)
	if resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for Bob stopping Alice's session, got %d", resp.StatusCode)
	}
	// Tuning another channel on the same TV stops the previous upstream HLS session first.
	resp, data = doReq(t, http.MethodPost, alice.URL+"/api/v1/channels/2/play", "dev", device)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("second play: %d %s", resp.StatusCode, data)
	}
	env.fake.mu.Lock()
	if len(env.fake.stoppedHLS) != 1 || !strings.HasPrefix(env.fake.stoppedHLS[0], "hls-ch-news") {
		t.Fatalf("expected previous HLS session stopped, got %v", env.fake.stoppedHLS)
	}
	env.fake.mu.Unlock()

	// Upstream connection-limit failure surfaces synchronously as a clear 503.
	env.fake.mu.Lock()
	env.fake.failHLS = "All active M3U profiles have reached maximum connection limits"
	env.fake.mu.Unlock()
	resp, data = doReq(t, http.MethodPost, alice.URL+"/api/v1/channels/1/play", "dev", device)
	if resp.StatusCode != http.StatusServiceUnavailable || !strings.Contains(string(data), "maximum connection limits") {
		t.Fatalf("expected relayed 503, got %d %s", resp.StatusCode, string(data))
	}
	env.fake.mu.Lock()
	env.fake.failHLS = ""
	env.fake.mu.Unlock()

	// MPEG-TS playback proxies the upstream stream directly.
	resp, data = doReq(t, http.MethodPost, alice.URL+"/api/v1/channels/1/play", "dev", map[string]any{"format": "mpegts", "device_id": "bedroom"})
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("mpegts play: %d %s", resp.StatusCode, data)
	}
	play = decodeBody[PlayResponse](t, data)
	if play.Kind != "mpegts" || strings.HasSuffix(play.URL, "index.m3u8") {
		t.Fatalf("unexpected mpegts play: %+v", play)
	}
	resp, data = doReq(t, http.MethodGet, play.URL, "", nil)
	if resp.StatusCode != http.StatusOK || string(data) != "MPEGTSSTREAM" {
		t.Fatalf("mpegts proxy: %d %q", resp.StatusCode, data)
	}

	// Bogus token is rejected.
	resp, _ = doReq(t, http.MethodGet, alice.URL+"/stream/live/not-a-token/index.m3u8", "", nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for bogus stream token, got %d", resp.StatusCode)
	}
}

func TestRecordingPlaybackProxy(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", false)

	// Completed recording -> file proxy with Range passthrough.
	resp, data := doReq(t, http.MethodPost, alice.URL+"/api/v1/recordings/2/play", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("recording play: %d %s", resp.StatusCode, data)
	}
	play := decodeBody[PlayResponse](t, data)
	if play.Kind != "file" || !strings.HasSuffix(play.URL, "/file") {
		t.Fatalf("unexpected recording play: %+v", play)
	}
	req, _ := http.NewRequest(http.MethodGet, play.URL, nil)
	req.Header.Set("Range", "bytes=0-3")
	r2, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	b, _ := io.ReadAll(r2.Body)
	r2.Body.Close()
	if r2.StatusCode != http.StatusPartialContent || string(b) != "0123" || r2.Header.Get("Content-Range") != "bytes 0-3/10" {
		t.Fatalf("range proxy: %d %q %q", r2.StatusCode, b, r2.Header.Get("Content-Range"))
	}

	// In-progress recording -> HLS playlist rewritten to BFF segment URLs.
	resp, data = doReq(t, http.MethodPost, alice.URL+"/api/v1/recordings/1/play", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("in-progress play: %d %s", resp.StatusCode, data)
	}
	play = decodeBody[PlayResponse](t, data)
	if play.Kind != "hls" || !strings.HasSuffix(play.URL, "/index.m3u8") {
		t.Fatalf("unexpected in-progress play: %+v", play)
	}
	resp, data = doReq(t, http.MethodGet, play.URL, "", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("dvr playlist: %d %s", resp.StatusCode, data)
	}
	u, _ := url.Parse(play.URL)
	base := strings.TrimSuffix(play.URL, "/index.m3u8")
	pathBase := strings.TrimSuffix(u.Path, "/index.m3u8")
	if !strings.Contains(string(data), pathBase+"/seg_00001.ts") || strings.Contains(string(data), "dispatcharr.internal") || strings.Contains(string(data), "token=") {
		t.Fatalf("dvr playlist not safely rewritten: %s", string(data))
	}
	resp, data = doReq(t, http.MethodGet, base+"/seg_00001.ts", "", nil)
	if resp.StatusCode != http.StatusOK || string(data) != "DVRSEG" {
		t.Fatalf("dvr segment: %d %q", resp.StatusCode, data)
	}
}

func TestWebhookInvalidationAndLogos(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", false)

	// First channels request builds the catalog and grid caches.
	resp, _ := doReq(t, http.MethodGet, alice.URL+"/api/v1/channels", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("channels: %d", resp.StatusCode)
	}
	env.fake.mu.Lock()
	grid1 := env.fake.gridRequests
	env.fake.mu.Unlock()

	// Wrong webhook token is rejected.
	req, _ := http.NewRequest(http.MethodPost, alice.URL+"/internal/dispatcharr/events", strings.NewReader(`{}`))
	req.Header.Set("X-Auth-Token", "wrong")
	resp, _ = http.DefaultClient.Do(req)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for bad webhook token, got %d", resp.StatusCode)
	}
	resp.Body.Close()

	req, _ = http.NewRequest(http.MethodPost, alice.URL+"/internal/dispatcharr/events", strings.NewReader(`{}`))
	req.Header.Set("X-Auth-Token", "webhook-secret")
	req.Header.Set("X-Dispatcharr-Event", "epg_refresh")
	resp, _ = http.DefaultClient.Do(req)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("webhook: %d", resp.StatusCode)
	}
	resp.Body.Close()
	// A new request after the version bump must rebuild the grid.
	resp, _ = doReq(t, http.MethodGet, alice.URL+"/api/v1/channels", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("channels after webhook: %d", resp.StatusCode)
	}
	env.fake.mu.Lock()
	grid2 := env.fake.gridRequests
	env.fake.mu.Unlock()
	if grid2 <= grid1 {
		t.Fatalf("expected cache invalidation to refetch grid (before=%d after=%d)", grid1, grid2)
	}

	// Logo proxying requires auth and forwards bytes.
	resp, _ = doReq(t, http.MethodGet, alice.URL+"/api/v1/channels/1/logo", "", nil)
	if resp.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected auth on logo endpoint, got %d", resp.StatusCode)
	}
	resp, data := doReq(t, http.MethodGet, alice.URL+"/api/v1/channels/1/logo", "dev", nil)
	if resp.StatusCode != http.StatusOK || resp.Header.Get("Content-Type") != "image/png" || len(data) == 0 {
		t.Fatalf("logo: %d %q len=%d", resp.StatusCode, resp.Header.Get("Content-Type"), len(data))
	}
	// Channel 2 has no logo; its DTO must omit logo_url.
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/channels", "dev", nil)
	chans := decodeBody[ChannelsResponse](t, data)
	for _, ch := range chans.Channels {
		if ch.ID == 2 && ch.LogoURL != "" {
			t.Fatalf("expected no logo_url for channel without logo, got %q", ch.LogoURL)
		}
	}
}

func TestComskipRunLifecycle(t *testing.T) {
	env := newTestEnv(t)
	alice := env.newUser("user-a", "Alice", true)

	// Completed comskip cannot be re-queued through Dispatcharr's API.
	resp, data := doReq(t, http.MethodPost, alice.URL+"/api/v1/recordings/2/comskip", "dev", nil)
	if resp.StatusCode != http.StatusConflict {
		t.Fatalf("expected 409 for completed comskip, got %d %s", resp.StatusCode, data)
	}
	// Manual queue on an unprocessed recording reports queued/running.
	env.fake.mu.Lock()
	delete(env.fake.recordings[2].CustomProperties, "comskip")
	env.fake.mu.Unlock()
	resp, data = doReq(t, http.MethodPost, alice.URL+"/api/v1/recordings/2/comskip", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("queue comskip: %d %s", resp.StatusCode, data)
	}
	env.fake.mu.Lock()
	if len(env.fake.comskipCalls) != 1 || env.fake.comskipCalls[0] != 2 {
		t.Fatalf("comskip not queued upstream: %+v", env.fake.comskipCalls)
	}
	env.fake.mu.Unlock()

	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/recordings/2", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("get recording: %d %s", resp.StatusCode, data)
	}
	dto := decodeBody[RecordingDTO](t, data)
	if dto.Comskip == nil || dto.Comskip.Trigger != "manual" || (dto.Comskip.Phase != "queued" && dto.Comskip.Phase != "running") {
		t.Fatalf("expected active manual comskip, got %+v", dto.Comskip)
	}
	if dto.Comskip.QueuedAt == nil || dto.Comskip.LastRunAt != nil {
		t.Fatalf("unexpected active timestamps: %+v", dto.Comskip)
	}

	// Dispatcharr finishes -> BFF reconciles timestamps, markers and trigger.
	env.fake.mu.Lock()
	env.fake.recordings[2].CustomProperties["comskip"] = map[string]any{
		"status": "completed", "mode": "mark", "edl": "Match.edl", "commercials": 1.0,
	}
	env.fake.mu.Unlock()
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/recordings/2", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("get recording after comskip: %d %s", resp.StatusCode, data)
	}
	dto = decodeBody[RecordingDTO](t, data)
	if dto.Comskip == nil || dto.Comskip.Phase != "completed" || dto.Comskip.Status != "completed" || dto.Comskip.Trigger != "manual" {
		t.Fatalf("expected completed manual comskip, got %+v", dto.Comskip)
	}
	if dto.Comskip.FinishedAt == nil || dto.Comskip.LastRunAt == nil || dto.Comskip.StartedAt == nil {
		t.Fatalf("expected finish timestamps: %+v", dto.Comskip)
	}
	if len(dto.Comskip.Markers) != 1 || dto.Comskip.Commercials != 1 {
		t.Fatalf("expected markers/commercials: %+v", dto.Comskip)
	}

	// Automatic comskip after recording_end: webhook pre-creates an active auto run.
	env.fake.mu.Lock()
	env.fake.recordings[3] = dispatcharr.Recording{
		ID: 3, Channel: 2, StartTime: env.fake.now.Add(-2 * time.Hour), EndTime: env.fake.now.Add(-time.Hour),
		CustomProperties: map[string]any{
			"status": "completed", "file_path": "/data/recordings/Shows/Sports/Match.mkv", "bytes_written": 10.0,
			"program": map[string]any{"title": "Auto Comskip Show"},
		},
	}
	env.fake.mu.Unlock()
	req, _ := http.NewRequest(http.MethodPost, alice.URL+"/internal/dispatcharr/events", strings.NewReader(`{"recording_id":3,"outcome":"success"}`))
	req.Header.Set("X-Auth-Token", "webhook-secret")
	wresp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	wresp.Body.Close()
	if wresp.StatusCode != http.StatusOK {
		t.Fatalf("recording_end webhook: %d", wresp.StatusCode)
	}
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/recordings/3", "dev", nil)
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("get auto recording: %d %s", resp.StatusCode, data)
	}
	dto = decodeBody[RecordingDTO](t, data)
	if dto.Comskip == nil || dto.Comskip.Trigger != "auto" || (dto.Comskip.Phase != "queued" && dto.Comskip.Phase != "running") {
		t.Fatalf("expected active auto comskip, got %+v", dto.Comskip)
	}
	env.fake.mu.Lock()
	env.fake.recordings[3].CustomProperties["comskip"] = map[string]any{
		"status": "completed", "mode": "mark", "edl": "Match.edl", "commercials": 1.0,
	}
	env.fake.mu.Unlock()
	resp, data = doReq(t, http.MethodGet, alice.URL+"/api/v1/recordings/3", "dev", nil)
	dto = decodeBody[RecordingDTO](t, data)
	if resp.StatusCode != http.StatusOK || dto.Comskip == nil || dto.Comskip.Phase != "completed" || dto.Comskip.Trigger != "auto" || dto.Comskip.LastRunAt == nil {
		t.Fatalf("expected completed auto comskip: %d %+v", resp.StatusCode, dto.Comskip)
	}
}
