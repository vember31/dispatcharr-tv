package dispatcharr

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// UpstreamError is returned when Dispatcharr answers with a non-2xx status.
type UpstreamError struct {
	Status  int
	Path    string
	Message string
}

func (e *UpstreamError) Error() string {
	if e.Message != "" {
		return fmt.Sprintf("dispatcharr %s: %d: %s", e.Path, e.Status, e.Message)
	}
	return fmt.Sprintf("dispatcharr %s: status %d", e.Path, e.Status)
}

type Client struct {
	baseURL      string
	apiKey       string
	httpClient   *http.Client
	streamClient *http.Client
	noRedirect   *http.Client
}

func New(baseURL, apiKey string) *Client {
	transport := &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		DialContext:           (&net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:     true,
		MaxIdleConns:          64,
		MaxIdleConnsPerHost:   32,
		IdleConnTimeout:       90 * time.Second,
		TLSHandshakeTimeout:   10 * time.Second,
		ExpectContinueTimeout: time.Second,
		ResponseHeaderTimeout: 90 * time.Second,
	}
	streamTransport := &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		DialContext:           (&net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
		ForceAttemptHTTP2:     false,
		MaxIdleConns:          64,
		MaxIdleConnsPerHost:   32,
		IdleConnTimeout:       90 * time.Second,
		ResponseHeaderTimeout: 90 * time.Second,
		DisableCompression:    true,
	}
	return &Client{
		baseURL:      strings.TrimRight(baseURL, "/"),
		apiKey:       apiKey,
		httpClient:   &http.Client{Timeout: 90 * time.Second, Transport: transport},
		streamClient: &http.Client{Transport: streamTransport},
		noRedirect: &http.Client{
			Transport: streamTransport,
			CheckRedirect: func(*http.Request, []*http.Request) error {
				return http.ErrUseLastResponse
			},
		},
	}
}

func (c *Client) headers(req *http.Request) {
	req.Header.Set("X-API-Key", c.apiKey)
	req.Header.Set("Accept", "application/json")
	req.Header.Set("User-Agent", "dispatcharr-tv-bff/0.1")
}

func (c *Client) doJSON(ctx context.Context, method, path string, query url.Values, body any, out any) error {
	u := c.baseURL + path
	if len(query) > 0 {
		u += "?" + query.Encode()
	}
	var reader io.Reader
	if body != nil {
		b, err := json.Marshal(body)
		if err != nil {
			return err
		}
		reader = bytes.NewReader(b)
	}
	req, err := http.NewRequestWithContext(ctx, method, u, reader)
	if err != nil {
		return err
	}
	c.headers(req)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := c.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return parseUpstreamError(resp, path)
	}
	if out == nil || resp.StatusCode == http.StatusNoContent {
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 1<<20))
		return nil
	}
	data, err := io.ReadAll(resp.Body)
	if err != nil {
		return err
	}
	if len(bytes.TrimSpace(data)) == 0 {
		return nil
	}
	if err := json.Unmarshal(data, out); err != nil {
		return fmt.Errorf("decode %s: %w", path, err)
	}
	return nil
}

func parseUpstreamError(resp *http.Response, path string) error {
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 64*1024))
	msg := strings.TrimSpace(string(data))
	if msg == "" {
		msg = resp.Status
	} else {
		var parsed map[string]any
		if err := json.Unmarshal(data, &parsed); err == nil {
			for _, k := range []string{"error", "detail", "message"} {
				if v, ok := parsed[k]; ok {
					if s, ok := v.(string); ok {
						msg = s
						break
					}
				}
			}
		}
		if len(msg) > 500 {
			msg = msg[:500]
		}
	}
	return &UpstreamError{Status: resp.StatusCode, Path: path, Message: msg}
}

func (c *Client) rawGet(ctx context.Context, base string, path string, query url.Values, headers map[string]string) (*http.Response, error) {
	u := base + path
	if len(query) > 0 {
		u += "?" + query.Encode()
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("X-API-Key", c.apiKey)
	req.Header.Set("User-Agent", "dispatcharr-tv-bff/0.1")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	return c.noRedirect.Do(req)
}

func (c *Client) Channels(ctx context.Context) ([]Channel, error) {
	var all []Channel
	const pageSize = 500
	for page := 1; page <= 100; page++ {
		q := url.Values{}
		q.Set("page", strconv.Itoa(page))
		q.Set("page_size", strconv.Itoa(pageSize))
		var resp struct {
			Count   int       `json:"count"`
			Results []Channel `json:"results"`
		}
		if err := c.doJSON(ctx, http.MethodGet, "/api/channels/channels/", q, nil, &resp); err != nil {
			return nil, err
		}
		all = append(all, resp.Results...)
		if len(resp.Results) < pageSize || (resp.Count > 0 && len(all) >= resp.Count) {
			break
		}
	}
	return all, nil
}

func (c *Client) ChannelGroups(ctx context.Context) ([]ChannelGroup, error) {
	var out []ChannelGroup
	err := c.doJSON(ctx, http.MethodGet, "/api/channels/groups/", nil, nil, &out)
	return out, err
}

func (c *Client) EPGData(ctx context.Context) ([]EPGData, error) {
	var out []EPGData
	err := c.doJSON(ctx, http.MethodGet, "/api/epg/epgdata/", nil, nil, &out)
	return out, err
}

func (c *Client) EPGSources(ctx context.Context) ([]EPGSource, error) {
	var out []EPGSource
	err := c.doJSON(ctx, http.MethodGet, "/api/epg/sources/", nil, nil, &out)
	return out, err
}

func (c *Client) Grid(ctx context.Context, start, end time.Time) ([]GridProgram, error) {
	q := url.Values{}
	q.Set("start", start.UTC().Format(time.RFC3339))
	q.Set("end", end.UTC().Format(time.RFC3339))
	var resp gridResponse
	if err := c.doJSON(ctx, http.MethodGet, "/api/epg/grid/", q, nil, &resp); err != nil {
		return nil, err
	}
	return resp.Data, nil
}

func (c *Client) SearchPrograms(ctx context.Context, title string, limit int) ([]ProgramSearchResult, error) {
	if limit <= 0 || limit > 100 {
		limit = 40
	}
	q := url.Values{}
	q.Set("title", title)
	q.Set("page_size", strconv.Itoa(limit))
	q.Set("fields", "id,title,sub_title,description,start_time,end_time,tvg_id,custom_properties,epg_source,epg_name,channels,streams")
	var resp ProgramSearchResponse
	if err := c.doJSON(ctx, http.MethodGet, "/api/epg/programs/search/", q, nil, &resp); err != nil {
		var ue *UpstreamError
		if errors.As(err, &ue) && ue.Status == http.StatusBadRequest {
			// Dispatcharr's boolean search parser rejects malformed expressions.
			// Treat that as no matches instead of failing the whole search screen.
			return []ProgramSearchResult{}, nil
		}
		return nil, err
	}
	if resp.Results == nil {
		return []ProgramSearchResult{}, nil
	}
	return resp.Results, nil
}

func (c *Client) Recordings(ctx context.Context, forGuide bool) ([]Recording, error) {
	q := url.Values{}
	if forGuide {
		q.Set("for_guide", "true")
	}
	var out []Recording
	if err := c.doJSON(ctx, http.MethodGet, "/api/channels/recordings/", q, nil, &out); err != nil {
		return nil, err
	}
	if out == nil {
		out = []Recording{}
	}
	return out, nil
}

func (c *Client) Recording(ctx context.Context, id int) (Recording, error) {
	var out Recording
	err := c.doJSON(ctx, http.MethodGet, fmt.Sprintf("/api/channels/recordings/%d/", id), nil, nil, &out)
	return out, err
}

func (c *Client) CreateRecording(ctx context.Context, payload RecordingPayload) (Recording, error) {
	var out Recording
	err := c.doJSON(ctx, http.MethodPost, "/api/channels/recordings/", nil, payload, &out)
	return out, err
}

func (c *Client) UpdateRecording(ctx context.Context, id int, payload map[string]any) (Recording, error) {
	var out Recording
	err := c.doJSON(ctx, http.MethodPatch, fmt.Sprintf("/api/channels/recordings/%d/", id), nil, payload, &out)
	return out, err
}

func (c *Client) DeleteRecording(ctx context.Context, id int) error {
	return c.doJSON(ctx, http.MethodDelete, fmt.Sprintf("/api/channels/recordings/%d/", id), nil, nil, nil)
}

func (c *Client) StopRecording(ctx context.Context, id int) error {
	return c.doJSON(ctx, http.MethodPost, fmt.Sprintf("/api/channels/recordings/%d/stop/", id), nil, nil, nil)
}

func (c *Client) ExtendRecording(ctx context.Context, id, extraMinutes int) error {
	return c.doJSON(ctx, http.MethodPost, fmt.Sprintf("/api/channels/recordings/%d/extend/", id), nil, map[string]int{"extra_minutes": extraMinutes}, nil)
}

func (c *Client) RunComskip(ctx context.Context, id int) error {
	return c.doJSON(ctx, http.MethodPost, fmt.Sprintf("/api/channels/recordings/%d/comskip/", id), nil, nil, nil)
}

// DVRSettings reads the DVR settings entry (comskip enabled/mode) from Dispatcharr.
func (c *Client) DVRSettings(ctx context.Context) (DVRSettings, error) {
	var out DVRSettings
	var settings []coreSetting
	if err := c.doJSON(ctx, http.MethodGet, "/api/core/settings/", nil, nil, &settings); err != nil {
		return out, err
	}
	for _, item := range settings {
		if item.Key != "dvr_settings" || len(item.Value) == 0 {
			continue
		}
		if err := json.Unmarshal(item.Value, &out); err != nil {
			return DVRSettings{}, err
		}
		return out, nil
	}
	return out, nil
}

func (c *Client) SeriesRules(ctx context.Context) ([]SeriesRule, error) {
	var resp seriesRulesResponse
	if err := c.doJSON(ctx, http.MethodGet, "/api/channels/series-rules/", nil, nil, &resp); err != nil {
		return nil, err
	}
	if resp.Rules == nil {
		return []SeriesRule{}, nil
	}
	return resp.Rules, nil
}

func (c *Client) CreateSeriesRule(ctx context.Context, rule SeriesRule) ([]SeriesRule, error) {
	var resp seriesRulesResponse
	if err := c.doJSON(ctx, http.MethodPost, "/api/channels/series-rules/", nil, rule, &resp); err != nil {
		return nil, err
	}
	if resp.Rules == nil {
		return []SeriesRule{}, nil
	}
	return resp.Rules, nil
}

func (c *Client) DeleteSeriesRule(ctx context.Context, tvgID, title string, epgSourceID *int) error {
	q := url.Values{}
	q.Set("tvg_id", tvgID)
	if title != "" {
		q.Set("title", title)
	}
	if epgSourceID != nil {
		q.Set("epg_source_id", strconv.Itoa(*epgSourceID))
	}
	return c.doJSON(ctx, http.MethodDelete, "/api/channels/series-rules/", q, nil, nil)
}

func (c *Client) PreviewSeriesRule(ctx context.Context, rule SeriesRule, limit int) (SeriesRulePreviewResponse, error) {
	body := map[string]any{
		"tvg_id":           rule.TvgID,
		"mode":             rule.Mode,
		"untagged_is_new":  rule.UntaggedIsNew,
		"title":            rule.Title,
		"title_mode":       rule.TitleMode,
		"description":      rule.Description,
		"description_mode": rule.DescriptionMode,
	}
	if rule.ChannelID != nil {
		body["channel_id"] = *rule.ChannelID
	}
	if rule.EPGSourceID != nil {
		body["epg_source_id"] = *rule.EPGSourceID
	}
	if limit > 0 {
		body["limit"] = limit
	}
	var resp SeriesRulePreviewResponse
	if err := c.doJSON(ctx, http.MethodPost, "/api/channels/series-rules/preview/", nil, body, &resp); err != nil {
		return resp, err
	}
	if resp.Matches == nil {
		resp.Matches = []PreviewMatch{}
	}
	return resp, nil
}

func (c *Client) EvaluateSeriesRules(ctx context.Context, tvgID string) error {
	body := map[string]any{}
	if tvgID != "" {
		body["tvg_id"] = tvgID
	}
	return c.doJSON(ctx, http.MethodPost, "/api/channels/series-rules/evaluate/", nil, body, nil)
}

func (c *Client) OutputProfiles(ctx context.Context) ([]OutputProfile, error) {
	var out []OutputProfile
	if err := c.doJSON(ctx, http.MethodGet, "/api/core/outputprofiles/", nil, nil, &out); err != nil {
		return nil, err
	}
	return out, nil
}

// Stream endpoints ---------------------------------------------------------

func profileQuery(q url.Values, profileID *int) {
	if profileID != nil && *profileID > 0 {
		q.Set("output_profile", strconv.Itoa(*profileID))
	}
}

// InitLiveHLS starts an HLS live session upstream and returns the opaque HLS
// capability token from Dispatcharr's redirect Location header.
func (c *Client) InitLiveHLS(ctx context.Context, channelUUID string, profileID *int) (string, error) {
	q := url.Values{}
	q.Set("output_format", "hls")
	profileQuery(q, profileID)
	path := "/proxy/ts/stream/" + url.PathEscape(channelUUID)
	resp, err := c.rawGet(ctx, c.baseURL, path, q, nil)
	if err != nil {
		return "", err
	}
	defer func() {
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 64*1024))
		resp.Body.Close()
	}()
	if resp.StatusCode >= 400 {
		return "", parseUpstreamError(resp, path)
	}
	if resp.StatusCode >= 300 && resp.StatusCode < 400 {
		loc := resp.Header.Get("Location")
		if loc == "" {
			return "", fmt.Errorf("dispatcharr HLS redirect had no Location header")
		}
		u, err := url.Parse(loc)
		if err != nil {
			return "", fmt.Errorf("parse HLS Location: %w", err)
		}
		// Expected: /proxy/hls/<token>/index.m3u8
		parts := strings.Split(strings.Trim(u.Path, "/"), "/")
		if len(parts) >= 4 && parts[0] == "proxy" && parts[1] == "hls" {
			return parts[2], nil
		}
		return "", fmt.Errorf("unexpected HLS redirect location: %s", loc)
	}
	return "", fmt.Errorf("unexpected dispatcharr HLS init status %d", resp.StatusCode)
}

func (c *Client) HLSPlaylist(ctx context.Context, hlsToken string) (*http.Response, error) {
	path := "/proxy/hls/" + url.PathEscape(hlsToken) + "/index.m3u8"
	return c.rawGet(ctx, c.baseURL, path, nil, nil)
}

func (c *Client) HLSSegment(ctx context.Context, hlsToken, seq string) (*http.Response, error) {
	path := "/proxy/hls/" + url.PathEscape(hlsToken) + "/" + url.PathEscape(seq) + ".ts"
	return c.rawGet(ctx, c.baseURL, path, nil, nil)
}

func (c *Client) StopHLSSession(ctx context.Context, hlsToken string) error {
	return c.doJSON(ctx, http.MethodDelete, "/api/proxy/hls/sessions/"+url.PathEscape(hlsToken)+"/", nil, nil, nil)
}

func (c *Client) OpenLiveMPEGTS(ctx context.Context, channelUUID string, profileID *int) (*http.Response, error) {
	q := url.Values{}
	q.Set("output_format", "mpegts")
	profileQuery(q, profileID)
	return c.rawGet(ctx, c.baseURL, "/proxy/ts/stream/"+url.PathEscape(channelUUID), q, nil)
}

func (c *Client) OpenRecordingFile(ctx context.Context, id int, rangeHeader string) (*http.Response, error) {
	headers := map[string]string{}
	if rangeHeader != "" {
		headers["Range"] = rangeHeader
	}
	return c.rawGet(ctx, c.baseURL, fmt.Sprintf("/api/channels/recordings/%d/file/", id), nil, headers)
}

func (c *Client) OpenRecordingHLS(ctx context.Context, id int, segPath string) (*http.Response, error) {
	clean := strings.TrimPrefix(segPath, "/")
	escaped := make([]string, 0, 2)
	for _, part := range strings.Split(clean, "/") {
		if part == "" || part == "." || part == ".." {
			continue
		}
		escaped = append(escaped, url.PathEscape(part))
	}
	return c.rawGet(ctx, c.baseURL, fmt.Sprintf("/api/channels/recordings/%d/hls/%s", id, strings.Join(escaped, "/")), nil, nil)
}

func (c *Client) Logo(ctx context.Context, logoID int) (*http.Response, error) {
	resp, err := c.rawGet(ctx, c.baseURL, fmt.Sprintf("/api/channels/logos/%d/cache/", logoID), nil, nil)
	if err != nil {
		return nil, err
	}
	if resp.StatusCode >= 400 {
		defer resp.Body.Close()
		return nil, parseUpstreamError(resp, "logo")
	}
	return resp, nil
}
