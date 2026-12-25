package api

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/stream"
)

type LivePlayRequest struct {
	Format          string `json:"format"`
	OutputProfileID *int   `json:"output_profile_id,omitempty"`
	DeviceID        string `json:"device_id,omitempty"`
}

func (s *Server) liveSessionKey(sessionID string) string { return "tv:livesession:" + sessionID }
func (s *Server) liveDeviceKey(sub, device string) string {
	return "tv:livedevice:" + sub + ":" + device
}

// liveSession is stored in Dragonfly so every BFF replica can resolve an HLS
// play token's upstream Dispatcharr HLS capability token, and so a new tune
// from the same TV can stop the previous upstream session immediately.
type liveSession struct {
	SessionID   string    `json:"session_id"`
	Sub         string    `json:"sub"`
	DeviceID    string    `json:"device_id"`
	ChannelID   int       `json:"channel_id"`
	ChannelUUID string    `json:"channel_uuid"`
	Format      string    `json:"format"`
	ProfileID   *int      `json:"profile_id,omitempty"`
	HLSToken    string    `json:"hls_token,omitempty"`
	ExpiresAt   time.Time `json:"expires_at"`
}

type liveDeviceSession struct {
	SessionID string `json:"session_id"`
	Kind      string `json:"kind"`
	HLSToken  string `json:"hls_token,omitempty"`
}

func sanitizeDeviceID(v string) string {
	var b strings.Builder
	for _, r := range v {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '-' || r == '_' {
			b.WriteRune(r)
		}
		if b.Len() >= 64 {
			break
		}
	}
	if b.Len() == 0 {
		return "default"
	}
	return b.String()
}

func (s *Server) loadLiveSession(ctx context.Context, sessionID string) (liveSession, bool) {
	var ls liveSession
	if s.getCachedJSON(ctx, s.liveSessionKey(sessionID), &ls) {
		return ls, true
	}
	return ls, false
}

func (s *Server) saveLiveSession(ctx context.Context, ls liveSession) {
	ttl := time.Until(ls.ExpiresAt)
	if ttl <= 0 {
		ttl = time.Minute
	}
	s.setCachedJSON(ctx, s.liveSessionKey(ls.SessionID), ls, ttl)
	dev := liveDeviceSession{SessionID: ls.SessionID, Kind: ls.Format, HLSToken: ls.HLSToken}
	s.setCachedJSON(ctx, s.liveDeviceKey(ls.Sub, ls.DeviceID), dev, ttl)
}

func (s *Server) deleteLiveSession(ctx context.Context, sessionID string) {
	ls, ok := s.loadLiveSession(ctx, sessionID)
	if ok {
		devKey := s.liveDeviceKey(ls.Sub, ls.DeviceID)
		var dev liveDeviceSession
		if s.getCachedJSON(ctx, devKey, &dev) && dev.SessionID == sessionID {
			s.cache.Del(ctx, devKey)
		}
	}
	s.cache.Del(ctx, s.liveSessionKey(sessionID))
}

func (s *Server) cancelLocalLive(sessionID string) {
	s.liveMu.Lock()
	cancel := s.liveConns[sessionID]
	s.liveMu.Unlock()
	if cancel != nil {
		cancel()
	}
}

// stopPreviousLive tears down the previous upstream live client for this
// viewer/device before a new channel is tuned. For HLS this is important on
// providers with a low connection limit: closing the old client frees the
// provider slot immediately instead of waiting for Dispatcharr's ghost reaper.
func (s *Server) stopPreviousLive(ctx context.Context, sub, device string) {
	key := s.liveDeviceKey(sub, device)
	var dev liveDeviceSession
	if !s.getCachedJSON(ctx, key, &dev) {
		return
	}
	if dev.Kind == "hls" && dev.HLSToken != "" {
		stopCtx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
		if err := s.ds.StopHLSSession(stopCtx, dev.HLSToken); err != nil {
			s.logger.Debug("stop previous hls session", "error", err)
		}
		cancel()
	} else if dev.Kind == "mpegts" {
		s.cancelLocalLive(dev.SessionID)
	}
	s.cache.Del(ctx, key, s.liveSessionKey(dev.SessionID))
}

func (s *Server) handleLivePlay(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	channelID, ok := s.parseChannelID(r)
	if !ok {
		writeError(w, http.StatusBadRequest, "invalid_channel", "invalid channel id")
		return
	}
	var req LivePlayRequest
	if r.ContentLength != 0 {
		if err := decodeJSON(w, r, &req); err != nil && !errors.Is(err, io.EOF) {
			writeError(w, http.StatusBadRequest, "invalid_request", err.Error())
			return
		}
	}
	format := strings.ToLower(strings.TrimSpace(req.Format))
	if format == "" {
		format = "hls"
	}
	if format == "ts" {
		format = "mpegts"
	}
	if format != "hls" && format != "mpegts" {
		writeError(w, http.StatusBadRequest, "invalid_format", "format must be hls or mpegts")
		return
	}
	deviceID := sanitizeDeviceID(firstNonEmpty(req.DeviceID, r.Header.Get("X-Device-Id")))
	if req.OutputProfileID != nil {
		profiles, err := s.OutputProfiles(r.Context())
		if err == nil {
			valid := false
			for _, p := range profiles {
				if p.ID == *req.OutputProfileID {
					valid = true
					break
				}
			}
			if !valid {
				writeError(w, http.StatusBadRequest, "invalid_output_profile", "output profile is not active")
				return
			}
		}
	}
	cat, err := s.Catalog(r.Context())
	if err != nil {
		s.internalError(w, err, "load catalog")
		return
	}
	ch, ok := cat.ByID[channelID]
	if !ok {
		writeError(w, http.StatusNotFound, "not_found", "channel not found")
		return
	}

	s.stopPreviousLive(r.Context(), viewer.Sub, deviceID)

	exp := time.Now().UTC().Add(s.cfg.MaxStreamAge)
	ls := liveSession{
		SessionID:   stream.NewSessionID(),
		Sub:         viewer.Sub,
		DeviceID:    deviceID,
		ChannelID:   ch.ID,
		ChannelUUID: ch.UUID,
		Format:      format,
		ProfileID:   req.OutputProfileID,
		ExpiresAt:   exp,
	}
	if format == "hls" {
		// Pre-initialize the upstream HLS session so connection-limit or
		// upstream failures surface immediately as a clear API error instead
		// of a silent player failure.
		token, err := s.ds.InitLiveHLS(r.Context(), ch.UUID, req.OutputProfileID)
		if err != nil {
			s.upstreamHTTPError(w, err, "init live hls")
			return
		}
		ls.HLSToken = token
	}
	s.saveLiveSession(r.Context(), ls)

	claims := stream.LiveClaims{
		SessionID:   ls.SessionID,
		Sub:         viewer.Sub,
		DeviceID:    deviceID,
		ChannelID:   ch.ID,
		ChannelUUID: ch.UUID,
		Format:      format,
		ProfileID:   req.OutputProfileID,
		ExpiresAt:   exp.Unix(),
	}
	token := s.signer.SignLive(claims)
	base := s.baseURL(r)
	url := base + "/stream/live/" + token
	if format == "hls" {
		url += "/index.m3u8"
	}
	writeJSON(w, http.StatusOK, PlayResponse{
		SessionID: claims.SessionID,
		URL:       url,
		Kind:      format,
		ExpiresAt: exp,
		ChannelID: ch.ID,
	})
}

func (s *Server) handleStopLiveSession(w http.ResponseWriter, r *http.Request) {
	viewer, _ := profileFrom(r.Context())
	sessionID := r.PathValue("session")
	ls, found := s.loadLiveSession(r.Context(), sessionID)
	if found && ls.Sub != viewer.Sub && !viewer.IsAdmin {
		writeError(w, http.StatusForbidden, "forbidden", "stream session belongs to another viewer")
		return
	}
	if found && ls.Format == "hls" && ls.HLSToken != "" {
		stopCtx, cancel := context.WithTimeout(r.Context(), 4*time.Second)
		if err := s.ds.StopHLSSession(stopCtx, ls.HLSToken); err != nil {
			s.logger.Debug("stop live hls session", "error", err)
		}
		cancel()
	}
	s.cancelLocalLive(sessionID)
	s.deleteLiveSession(r.Context(), sessionID)
	writeJSON(w, http.StatusOK, map[string]any{"success": true})
}

// ---------- Live stream proxy ----------

func (s *Server) liveClaimsFromPath(w http.ResponseWriter, r *http.Request) (stream.LiveClaims, bool) {
	claims, err := s.signer.ParseLive(r.PathValue("token"))
	if err != nil {
		writeError(w, http.StatusUnauthorized, "invalid_stream_token", "stream token is invalid or expired")
		return claims, false
	}
	return claims, true
}

func (s *Server) ensureLiveHLS(ctx context.Context, claims stream.LiveClaims, forceNew bool) (liveSession, error) {
	ls, ok := s.loadLiveSession(ctx, claims.SessionID)
	if ok && ls.HLSToken != "" && !forceNew {
		return ls, nil
	}
	token, err := s.ds.InitLiveHLS(ctx, claims.ChannelUUID, claims.ProfileID)
	if err != nil {
		return liveSession{}, err
	}
	ls = liveSession{
		SessionID:   claims.SessionID,
		Sub:         claims.Sub,
		DeviceID:    claims.DeviceID,
		ChannelID:   claims.ChannelID,
		ChannelUUID: claims.ChannelUUID,
		Format:      "hls",
		ProfileID:   claims.ProfileID,
		HLSToken:    token,
		ExpiresAt:   time.Unix(claims.ExpiresAt, 0).UTC(),
	}
	s.saveLiveSession(ctx, ls)
	return ls, nil
}

func (s *Server) handleLiveHLSPlaylist(w http.ResponseWriter, r *http.Request) {
	claims, ok := s.liveClaimsFromPath(w, r)
	if !ok {
		return
	}
	if claims.Format != "hls" {
		writeError(w, http.StatusBadRequest, "wrong_format", "this token is not an HLS token")
		return
	}
	for attempt := 0; attempt < 2; attempt++ {
		ls, err := s.ensureLiveHLS(r.Context(), claims, attempt == 1)
		if err != nil {
			s.writeMediaUpstreamError(w, err)
			return
		}
		resp, err := s.ds.HLSPlaylist(r.Context(), ls.HLSToken)
		if err != nil {
			s.writeMediaUpstreamError(w, err)
			return
		}
		if resp.StatusCode == http.StatusOK {
			// Stream the playlist line-by-line. Dispatcharr streams "waiting"
			// comment lines while a live buffer cold-starts; flushing each line
			// keeps the player's HTTP read alive until real segments appear.
			w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
			w.Header().Set("Cache-Control", "no-store")
			w.WriteHeader(http.StatusOK)
			streamPlaylist(w, resp.Body, "/stream/live/"+r.PathValue("token"))
			resp.Body.Close()
			return
		}
		status := resp.StatusCode
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 64*1024))
		resp.Body.Close()
		if status == http.StatusGone || status == http.StatusNotFound {
			// The upstream HLS session expired or ended; drop the mapping. A
			// 410 gets one immediate re-init attempt, a 404 (e.g. transient
			// stale playlist) is returned so the player retries.
			s.cache.Del(r.Context(), s.liveSessionKey(claims.SessionID))
			if status == http.StatusGone && attempt == 0 {
				continue
			}
			writeError(w, status, "stream_unavailable", "live stream is no longer available")
			return
		}
		s.metrics.upstreamErrors.WithLabelValues(strconv.Itoa(status)).Inc()
		writeError(w, http.StatusServiceUnavailable, "stream_unavailable", "live stream temporarily unavailable")
		return
	}
}

func (s *Server) handleLiveHLSSegment(w http.ResponseWriter, r *http.Request) {
	claims, ok := s.liveClaimsFromPath(w, r)
	if !ok {
		return
	}
	if claims.Format != "hls" {
		writeError(w, http.StatusBadRequest, "wrong_format", "this token is not an HLS token")
		return
	}
	seg := r.PathValue("seg")
	num := strings.TrimSuffix(seg, ".ts")
	if num == seg || num == "" || !allDigits(num) {
		writeError(w, http.StatusNotFound, "not_found", "invalid segment")
		return
	}
	ls, ok := s.loadLiveSession(r.Context(), claims.SessionID)
	if !ok || ls.HLSToken == "" {
		writeError(w, http.StatusNotFound, "segment_not_found", "stream session expired; reload playlist")
		return
	}
	resp, err := s.ds.HLSSegment(r.Context(), ls.HLSToken, num)
	if err != nil {
		s.writeMediaUpstreamError(w, err)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		status := resp.StatusCode
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 64*1024))
		if status == http.StatusGone {
			s.cache.Del(r.Context(), s.liveSessionKey(claims.SessionID))
			status = http.StatusNotFound
		}
		writeError(w, status, "segment_unavailable", "stream segment unavailable")
		return
	}
	w.Header().Set("Content-Type", "video/mp2t")
	w.Header().Set("Cache-Control", "no-store")
	if cl := resp.Header.Get("Content-Length"); cl != "" {
		w.Header().Set("Content-Length", cl)
	}
	w.WriteHeader(http.StatusOK)
	_, _ = copyFlushing(w, resp.Body)
}

func (s *Server) handleLiveMPEGTS(w http.ResponseWriter, r *http.Request) {
	claims, ok := s.liveClaimsFromPath(w, r)
	if !ok {
		return
	}
	if claims.Format != "mpegts" {
		writeError(w, http.StatusBadRequest, "wrong_format", "this token is not an MPEG-TS token")
		return
	}
	ctx, cancel := context.WithCancel(r.Context())
	defer cancel()
	s.liveMu.Lock()
	s.liveConns[claims.SessionID] = cancel
	s.liveMu.Unlock()
	defer func() {
		s.liveMu.Lock()
		delete(s.liveConns, claims.SessionID)
		s.liveMu.Unlock()
	}()

	ls := liveSession{
		SessionID:   claims.SessionID,
		Sub:         claims.Sub,
		DeviceID:    claims.DeviceID,
		ChannelID:   claims.ChannelID,
		ChannelUUID: claims.ChannelUUID,
		Format:      "mpegts",
		ProfileID:   claims.ProfileID,
		ExpiresAt:   time.Unix(claims.ExpiresAt, 0).UTC(),
	}
	s.saveLiveSession(r.Context(), ls)

	resp, err := s.ds.OpenLiveMPEGTS(ctx, claims.ChannelUUID, claims.ProfileID)
	if err != nil {
		s.writeMediaUpstreamError(w, err)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		status := resp.StatusCode
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 16*1024))
		message := dispatcharrErrorMessage(body, "upstream stream error")
		if status == http.StatusServiceUnavailable || status == http.StatusNotFound || status == http.StatusConflict || status == http.StatusTooManyRequests {
			writeError(w, status, "stream_unavailable", message)
			return
		}
		s.metrics.upstreamErrors.WithLabelValues(strconv.Itoa(status)).Inc()
		writeError(w, http.StatusBadGateway, "upstream_error", message)
		return
	}
	ct := resp.Header.Get("Content-Type")
	if ct == "" {
		ct = "video/mp2t"
	}
	w.Header().Set("Content-Type", ct)
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	if f, ok := w.(http.Flusher); ok {
		f.Flush()
	}
	s.metrics.activeStreams.Inc()
	defer s.metrics.activeStreams.Dec()
	_, _ = copyFlushing(w, resp.Body)
}

func (s *Server) writeMediaUpstreamError(w http.ResponseWriter, err error) {
	var ue *dispatcharr.UpstreamError
	if errors.As(err, &ue) {
		s.metrics.upstreamErrors.WithLabelValues(strconv.Itoa(ue.Status)).Inc()
		if ue.Status == http.StatusServiceUnavailable || ue.Status == http.StatusNotFound || ue.Status == http.StatusConflict || ue.Status == http.StatusTooManyRequests {
			writeError(w, ue.Status, "stream_unavailable", ue.Message)
			return
		}
	}
	s.logger.Warn("media upstream error", "error", err)
	writeError(w, http.StatusBadGateway, "upstream_error", "upstream stream unavailable")
}

func dispatcharrErrorMessage(body []byte, fallback string) string {
	var parsed map[string]any
	if err := json.Unmarshal(body, &parsed); err == nil {
		if s, ok := parsed["error"].(string); ok && s != "" {
			return s
		}
		if s, ok := parsed["detail"].(string); ok && s != "" {
			return s
		}
	}
	msg := strings.TrimSpace(string(body))
	if msg == "" {
		return fallback
	}
	if len(msg) > 300 {
		msg = msg[:300]
	}
	return msg
}

// streamPlaylist copies an upstream HLS playlist through the BFF, rewriting
// every media URI to a BFF path and flushing each line so long cold-start
// playlists never stall behind a proxy buffer.
func streamPlaylist(w http.ResponseWriter, r io.Reader, basePath string) {
	flusher, _ := w.(http.Flusher)
	sc := bufio.NewScanner(r)
	sc.Buffer(make([]byte, 0, 64*1024), 1024*1024)
	for sc.Scan() {
		line := stream.RewritePlaylistLine(sc.Text(), basePath)
		if line == "" {
			continue
		}
		if _, err := io.WriteString(w, line+"\n"); err != nil {
			return
		}
		if flusher != nil {
			flusher.Flush()
		}
	}
}

func copyFlushing(w http.ResponseWriter, r io.Reader) (int64, error) {
	buf := make([]byte, 32*1024)
	var total int64
	flusher, _ := w.(http.Flusher)
	for {
		n, err := r.Read(buf)
		if n > 0 {
			wn, werr := w.Write(buf[:n])
			total += int64(wn)
			if flusher != nil {
				flusher.Flush()
			}
			if werr != nil {
				return total, werr
			}
		}
		if err != nil {
			if errors.Is(err, io.EOF) {
				return total, nil
			}
			return total, err
		}
	}
}

// ---------- Recording playback proxy ----------

func (s *Server) recordingClaimsFromPath(w http.ResponseWriter, r *http.Request) (stream.RecordingClaims, bool) {
	claims, err := s.signer.ParseRecording(r.PathValue("token"))
	if err != nil {
		writeError(w, http.StatusUnauthorized, "invalid_stream_token", "playback token is invalid or expired")
		return claims, false
	}
	return claims, true
}

func (s *Server) handleRecordingFile(w http.ResponseWriter, r *http.Request) {
	claims, ok := s.recordingClaimsFromPath(w, r)
	if !ok {
		return
	}
	resp, err := s.ds.OpenRecordingFile(r.Context(), claims.RecordingID, r.Header.Get("Range"))
	if err != nil {
		s.writeMediaUpstreamError(w, err)
		return
	}
	defer resp.Body.Close()
	switch {
	case resp.StatusCode == http.StatusOK || resp.StatusCode == http.StatusPartialContent:
		for _, h := range []string{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "Content-Disposition"} {
			if v := resp.Header.Get(h); v != "" {
				w.Header().Set(h, v)
			}
		}
		w.Header().Set("Cache-Control", "no-store")
		w.WriteHeader(resp.StatusCode)
		_, _ = copyFlushing(w, resp.Body)
	case resp.StatusCode >= 300 && resp.StatusCode < 400:
		// Dispatcharr redirects to the HLS playlist while a recording is still
		// in progress. Keep the redirect on the BFF.
		loc := resp.Header.Get("Location")
		if strings.Contains(loc, "/hls/") || strings.Contains(loc, ".m3u8") {
			w.Header().Set("Location", "/stream/rec/"+r.PathValue("token")+"/index.m3u8")
			w.WriteHeader(http.StatusFound)
			return
		}
		writeError(w, http.StatusBadGateway, "upstream_error", "unexpected upstream redirect")
	default:
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 32*1024))
		writeJSON(w, resp.StatusCode, apiErrorBody{Error: apiError{Code: "recording_unavailable", Message: dispatcharrErrorMessage(body, "recording file unavailable")}})
	}
}

func (s *Server) handleRecordingHLSPlaylist(w http.ResponseWriter, r *http.Request) {
	claims, ok := s.recordingClaimsFromPath(w, r)
	if !ok {
		return
	}
	resp, err := s.ds.OpenRecordingHLS(r.Context(), claims.RecordingID, "index.m3u8")
	if err != nil {
		s.writeMediaUpstreamError(w, err)
		return
	}
	defer resp.Body.Close()
	switch {
	case resp.StatusCode == http.StatusOK:
		w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
		w.Header().Set("Cache-Control", "no-store")
		w.WriteHeader(http.StatusOK)
		streamPlaylist(w, resp.Body, "/stream/rec/"+r.PathValue("token"))
	case resp.StatusCode >= 300 && resp.StatusCode < 400:
		// Recording finalized while playing; Dispatcharr redirects the old
		// playlist URL to the permanent file endpoint.
		w.Header().Set("Location", "/stream/rec/"+r.PathValue("token")+"/file")
		w.WriteHeader(http.StatusFound)
	default:
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 32*1024))
		writeJSON(w, resp.StatusCode, apiErrorBody{Error: apiError{Code: "recording_unavailable", Message: dispatcharrErrorMessage(body, "recording HLS unavailable")}})
	}
}

func (s *Server) handleRecordingHLSSegment(w http.ResponseWriter, r *http.Request) {
	claims, ok := s.recordingClaimsFromPath(w, r)
	if !ok {
		return
	}
	seg := r.PathValue("seg")
	if !validSegmentName(seg) {
		writeError(w, http.StatusNotFound, "not_found", "invalid segment")
		return
	}
	resp, err := s.ds.OpenRecordingHLS(r.Context(), claims.RecordingID, seg)
	if err != nil {
		s.writeMediaUpstreamError(w, err)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusOK {
		ct := resp.Header.Get("Content-Type")
		if ct == "" {
			ct = "video/mp2t"
		}
		w.Header().Set("Content-Type", ct)
		w.Header().Set("Cache-Control", "no-store")
		if cl := resp.Header.Get("Content-Length"); cl != "" {
			w.Header().Set("Content-Length", cl)
		}
		w.WriteHeader(http.StatusOK)
		_, _ = copyFlushing(w, resp.Body)
		return
	}
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 16*1024))
	writeJSON(w, resp.StatusCode, apiErrorBody{Error: apiError{Code: "segment_unavailable", Message: dispatcharrErrorMessage(body, "recording segment unavailable")}})
}

// ---------- Artwork proxies ----------

func (s *Server) proxyLogo(w http.ResponseWriter, r *http.Request, logoID int) {
	if logoID <= 0 {
		writeError(w, http.StatusNotFound, "not_found", "logo not found")
		return
	}
	resp, err := s.ds.Logo(r.Context(), logoID)
	if err != nil {
		var ue *dispatcharr.UpstreamError
		if errors.As(err, &ue) && ue.Status == http.StatusNotFound {
			writeError(w, http.StatusNotFound, "not_found", "logo not found")
			return
		}
		s.upstreamHTTPError(w, err, "load logo")
		return
	}
	defer resp.Body.Close()
	for _, h := range []string{"Content-Type", "Cache-Control", "Last-Modified", "Content-Length", "ETag", "Content-Disposition"} {
		if v := resp.Header.Get(h); v != "" {
			w.Header().Set(h, v)
		}
	}
	if w.Header().Get("Cache-Control") == "" {
		w.Header().Set("Cache-Control", "public, max-age=86400")
	}
	w.WriteHeader(http.StatusOK)
	_, _ = io.Copy(w, resp.Body)
}

func (s *Server) handleChannelLogo(w http.ResponseWriter, r *http.Request) {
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
	ch, ok := cat.ByID[channelID]
	if !ok || ch.Logo() <= 0 {
		writeError(w, http.StatusNotFound, "not_found", "logo not found")
		return
	}
	s.proxyLogo(w, r, ch.Logo())
}

func (s *Server) handleArtworkLogo(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.Atoi(r.PathValue("id"))
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "invalid_logo", "invalid logo id")
		return
	}
	s.proxyLogo(w, r, id)
}

func allDigits(v string) bool {
	if v == "" {
		return false
	}
	for _, r := range v {
		if r < '0' || r > '9' {
			return false
		}
	}
	return true
}

func validSegmentName(v string) bool {
	if v == "" || len(v) > 128 || strings.Contains(v, "..") || strings.ContainsAny(v, `/\`) {
		return false
	}
	ext := ""
	if i := strings.LastIndexByte(v, '.'); i >= 0 {
		ext = v[i:]
	}
	if ext != ".ts" && ext != ".m4s" && ext != ".mp4" {
		return false
	}
	for _, r := range v {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '_' || r == '-' || r == '.' {
			continue
		}
		return false
	}
	return true
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if v = strings.TrimSpace(v); v != "" {
			return v
		}
	}
	return ""
}

var _ = fmt.Sprintf
