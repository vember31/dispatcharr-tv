package stream

import (
	"strings"
	"testing"
	"time"
)

func TestLiveTokenRoundTripAndTamper(t *testing.T) {
	s := NewSigner("unit-test-secret")
	profile := 3
	claims := LiveClaims{
		SessionID:   NewSessionID(),
		Sub:         "user-a",
		DeviceID:    "tv-1",
		ChannelID:   7,
		ChannelUUID: "uuid-7",
		Format:      "hls",
		ProfileID:   &profile,
		ExpiresAt:   time.Now().Add(time.Hour).Unix(),
	}
	token := s.SignLive(claims)
	got, err := s.ParseLive(token)
	if err != nil {
		t.Fatalf("parse: %v", err)
	}
	if got.ChannelUUID != "uuid-7" || got.Sub != "user-a" || got.Format != "hls" || got.ProfileID == nil || *got.ProfileID != 3 {
		t.Fatalf("unexpected claims: %+v", got)
	}
	// A live token must not be accepted as a recording token.
	if _, err := s.ParseRecording(token); err == nil {
		t.Fatal("expected live token to fail recording parse")
	}
	// Tampering with the payload invalidates the signature.
	parts := strings.Split(token, ".")
	parts[0] = parts[0][:len(parts[0])-1] + "A"
	if _, err := s.ParseLive(strings.Join(parts, ".")); err == nil {
		t.Fatal("expected tampered token to fail")
	}
	// Expired token.
	expired := s.SignLive(LiveClaims{SessionID: "sid", Sub: "u", ChannelUUID: "uuid", Format: "mpegts", ExpiresAt: time.Now().Add(-time.Minute).Unix()})
	if _, err := s.ParseLive(expired); err != ErrExpiredToken {
		t.Fatalf("expected expired token error, got %v", err)
	}
	// Another signer must reject the token.
	if _, err := NewSigner("other-secret").ParseLive(token); err == nil {
		t.Fatal("expected token signed with another secret to fail")
	}
}

func TestRecordingTokenRoundTrip(t *testing.T) {
	s := NewSigner("unit-test-secret")
	token := s.SignRecording(RecordingClaims{SessionID: "sid", Sub: "u", RecordingID: 42, ExpiresAt: time.Now().Add(time.Hour).Unix()})
	got, err := s.ParseRecording(token)
	if err != nil {
		t.Fatal(err)
	}
	if got.RecordingID != 42 || got.Sub != "u" {
		t.Fatalf("unexpected claims: %+v", got)
	}
	if _, err := s.ParseLive(token); err == nil {
		t.Fatal("expected recording token to fail live parse")
	}
}

func TestRewriteHLSPlaylist(t *testing.T) {
	live := []byte("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXTINF:2.0,\n12.ts\n#EXTINF:2.0,\n13.ts\n")
	out := string(RewriteHLSPlaylist(live, "/stream/live/tok"))
	if !strings.Contains(out, "/stream/live/tok/12.ts\n") || !strings.Contains(out, "/stream/live/tok/13.ts\n") {
		t.Fatalf("live playlist not rewritten: %s", out)
	}
	if !strings.Contains(out, "#EXT-X-TARGETDURATION:2") {
		t.Fatalf("tags should be preserved: %s", out)
	}
	dvr := []byte("#EXTM3U\n#EXT-X-PLAYLIST-TYPE:EVENT\n#EXTINF:4.0,\nhttp://dispatcharr:9191/api/channels/recordings/9/hls/seg_00001.ts?token=abc\n")
	out = string(RewriteHLSPlaylist(dvr, "/stream/rec/tok/"))
	if !strings.Contains(out, "/stream/rec/tok/seg_00001.ts\n") {
		t.Fatalf("dvr playlist not rewritten: %s", out)
	}
	if strings.Contains(out, "dispatcharr") || strings.Contains(out, "token=") {
		t.Fatalf("upstream details leaked in rewritten playlist: %s", out)
	}
}
