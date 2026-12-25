package dispatcharr

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestChannelsPaginationAndAuthHeader(t *testing.T) {
	var mu sync.Mutex
	pages := 0
	var gotKey string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		defer mu.Unlock()
		gotKey = r.Header.Get("X-API-Key")
		if r.URL.Path != "/api/channels/channels/" {
			http.NotFound(w, r)
			return
		}
		pages++
		// page_size is 500; return 500 then 1 to exercise pagination.
		switch r.URL.Query().Get("page") {
		case "1":
			results := make([]map[string]any, 500)
			for i := range results {
				results[i] = map[string]any{"id": i + 1, "uuid": "u", "name": "C", "channel_number": 1.0, "streams": []int{}}
			}
			_ = json.NewEncoder(w).Encode(map[string]any{"count": 501, "results": results})
		case "2":
			_ = json.NewEncoder(w).Encode(map[string]any{"count": 501, "results": []map[string]any{{"id": 501, "uuid": "u501", "name": "Last", "channel_number": 501, "effective_channel_number": 501, "streams": []int{}}}})
		default:
			_ = json.NewEncoder(w).Encode(map[string]any{"count": 501, "results": []any{}})
		}
	}))
	defer srv.Close()

	c := New(srv.URL, "secret-key")
	channels, err := c.Channels(context.Background())
	if err != nil {
		t.Fatal(err)
	}
	if len(channels) != 501 {
		t.Fatalf("expected 501 channels across 2 pages, got %d", len(channels))
	}
	if channels[500].DisplayName() != "Last" || channels[500].DisplayNumber() != "501" {
		t.Fatalf("unexpected last channel: %+v", channels[500])
	}
	if gotKey != "secret-key" {
		t.Fatalf("missing API key header: %q", gotKey)
	}
	if pages != 2 {
		t.Fatalf("expected 2 page requests, got %d", pages)
	}
}

func TestSearchProgramsMalformedQueryReturnsEmpty(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.Contains(r.URL.Query().Get("title"), "bad") {
			w.WriteHeader(http.StatusBadRequest)
			_, _ = w.Write([]byte(`{"error":"invalid query"}`))
			return
		}
		_, _ = w.Write([]byte(`{"count":1,"results":[{"id":1,"title":"Good","start_time":"2026-12-25T20:00:00Z","end_time":"2026-12-25T21:00:00Z","channels":[]}]}`))
	}))
	defer srv.Close()
	c := New(srv.URL, "k")
	results, err := c.SearchPrograms(context.Background(), "good", 10)
	if err != nil || len(results) != 1 || results[0].Title != "Good" {
		t.Fatalf("good search failed: %v %+v", err, results)
	}
	results, err = c.SearchPrograms(context.Background(), "bad(", 10)
	if err != nil {
		t.Fatalf("malformed query should be treated as no matches: %v", err)
	}
	if len(results) != 0 {
		t.Fatalf("expected no results for malformed query, got %+v", results)
	}
}

func TestUpstreamErrorParsing(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusServiceUnavailable)
		_, _ = w.Write([]byte(`{"error":"All active M3U profiles have reached maximum connection limits"}`))
	}))
	defer srv.Close()
	c := New(srv.URL, "k")
	err := c.DeleteRecording(context.Background(), 5)
	var ue *UpstreamError
	if !errors.As(err, &ue) {
		t.Fatalf("expected UpstreamError, got %v", err)
	}
	if ue.Status != 503 || !strings.Contains(ue.Message, "maximum connection limits") {
		t.Fatalf("unexpected upstream error: %+v", ue)
	}
}

func TestInitLiveHLSAndStreamEndpoints(t *testing.T) {
	var mu sync.Mutex
	var paths []string
	var lastRange string
	var stopPath string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		paths = append(paths, r.Method+" "+r.URL.RequestURI())
		lastRange = r.Header.Get("Range")
		mu.Unlock()
		switch {
		case r.URL.Path == "/proxy/ts/stream/ch-uuid":
			if r.URL.Query().Get("output_format") == "hls" {
				w.Header().Set("Location", "/proxy/hls/hls-token-1/index.m3u8")
				w.WriteHeader(http.StatusFound)
				return
			}
			w.Header().Set("Content-Type", "video/mp2t")
			_, _ = w.Write([]byte("STREAM"))
		case r.URL.Path == "/proxy/hls/hls-token-1/index.m3u8":
			_, _ = w.Write([]byte("#EXTM3U\n1.ts\n"))
		case r.URL.Path == "/proxy/hls/hls-token-1/2.ts":
			_, _ = w.Write([]byte("TS2"))
		case r.URL.Path == "/api/proxy/hls/sessions/hls-token-1/":
			mu.Lock()
			stopPath = r.Method + " " + r.URL.Path
			mu.Unlock()
			w.WriteHeader(http.StatusNoContent)
		case r.URL.Path == "/api/channels/recordings/7/file/":
			if r.Header.Get("Range") != "" {
				w.Header().Set("Content-Range", "bytes 0-3/10")
				w.WriteHeader(http.StatusPartialContent)
				_, _ = w.Write([]byte("0123"))
				return
			}
			_, _ = w.Write([]byte("full"))
		case r.URL.Path == "/api/channels/recordings/8/hls/seg_00001.ts":
			_, _ = w.Write([]byte("SEG"))
		case r.URL.Path == "/api/channels/logos/1/cache/":
			_, _ = w.Write([]byte("PNG"))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	c := New(srv.URL, "key")

	token, err := c.InitLiveHLS(context.Background(), "ch-uuid", nil)
	if err != nil || token != "hls-token-1" {
		t.Fatalf("InitLiveHLS: token=%q err=%v", token, err)
	}
	resp, err := c.HLSPlaylist(context.Background(), token)
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if !strings.Contains(string(body), "1.ts") {
		t.Fatalf("unexpected playlist: %q", body)
	}
	seg, err := c.HLSSegment(context.Background(), token, "2")
	if err != nil {
		t.Fatal(err)
	}
	segBody, _ := io.ReadAll(seg.Body)
	seg.Body.Close()
	if string(segBody) != "TS2" {
		t.Fatalf("unexpected segment: %q", segBody)
	}
	if err := c.StopHLSSession(context.Background(), token); err != nil {
		t.Fatalf("StopHLSSession: %v", err)
	}
	fileResp, err := c.OpenRecordingFile(context.Background(), 7, "bytes=0-3")
	if err != nil {
		t.Fatal(err)
	}
	fileBody, _ := io.ReadAll(fileResp.Body)
	fileResp.Body.Close()
	if fileResp.StatusCode != http.StatusPartialContent || string(fileBody) != "0123" {
		t.Fatalf("recording file range: %d %q", fileResp.StatusCode, fileBody)
	}
	if lastRange != "bytes=0-3" {
		t.Fatalf("range header not forwarded: %q", lastRange)
	}
	dvrResp, err := c.OpenRecordingHLS(context.Background(), 8, "seg_00001.ts")
	if err != nil {
		t.Fatal(err)
	}
	dvrBody, _ := io.ReadAll(dvrResp.Body)
	dvrResp.Body.Close()
	if string(dvrBody) != "SEG" {
		t.Fatalf("recording hls segment: %q", dvrBody)
	}
	logo, err := c.Logo(context.Background(), 1)
	if err != nil {
		t.Fatal(err)
	}
	logoBody, _ := io.ReadAll(logo.Body)
	logo.Body.Close()
	if string(logoBody) != "PNG" {
		t.Fatalf("logo: %q", logoBody)
	}
	mu.Lock()
	defer mu.Unlock()
	if stopPath != "DELETE /api/proxy/hls/sessions/hls-token-1/" {
		t.Fatalf("unexpected stop request: %q (paths=%v)", stopPath, paths)
	}
}

func TestInitLiveHLSSurfacesProviderLimit(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusServiceUnavailable)
		_, _ = w.Write([]byte(`{"error":"All active M3U profiles have reached maximum connection limits"}`))
	}))
	defer srv.Close()
	c := New(srv.URL, "key")
	_, err := c.InitLiveHLS(context.Background(), "ch", nil)
	var ue *UpstreamError
	if !errors.As(err, &ue) || ue.Status != 503 || !strings.Contains(ue.Message, "maximum connection limits") {
		t.Fatalf("expected provider limit error, got %v", err)
	}
}

func TestGridSendsRFC3339Window(t *testing.T) {
	var start, end string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start, end = r.URL.Query().Get("start"), r.URL.Query().Get("end")
		_, _ = w.Write([]byte(`{"data":[{"id":1,"start_time":"2026-12-25T20:00:00Z","end_time":"2026-12-25T21:00:00Z","title":"A","tvg_id":"x","is_new":false,"is_live":false,"is_premiere":false,"is_finale":false}]}`))
	}))
	defer srv.Close()
	c := New(srv.URL, "key")
	s := time.Date(2026, 12, 25, 20, 0, 0, 0, time.UTC)
	progs, err := c.Grid(context.Background(), s, s.Add(6*time.Hour))
	if err != nil || len(progs) != 1 {
		t.Fatalf("grid: %v %+v", err, progs)
	}
	if start != "2026-12-25T20:00:00Z" || end != "2026-12-26T02:00:00Z" {
		t.Fatalf("unexpected grid query: start=%q end=%q", start, end)
	}
	if progs[0].IDString() != "1" || progs[0].TitleString() != "A" {
		t.Fatalf("unexpected program: %+v", progs[0])
	}
}
