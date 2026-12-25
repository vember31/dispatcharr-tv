package stream

import (
	"bufio"
	"bytes"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/url"
	"path"
	"strings"
	"time"
)

var (
	ErrInvalidToken = errors.New("invalid stream token")
	ErrExpiredToken = errors.New("expired stream token")
)

// Signer issues and verifies stateless play tokens. A play token is scoped to
// one live channel or one recording and only ever reaches the TV via a media
// URL; it grants no Dispatcharr access and is not the Pocket ID token.
type Signer struct {
	secret []byte
}

func NewSigner(secret string) *Signer {
	return &Signer{secret: []byte(secret)}
}

type LiveClaims struct {
	Kind        string `json:"k"` // "live"
	SessionID   string `json:"sid"`
	Sub         string `json:"sub"`
	DeviceID    string `json:"dev,omitempty"`
	ChannelID   int    `json:"cid"`
	ChannelUUID string `json:"uuid"`
	Format      string `json:"fmt"` // "hls" or "mpegts"
	ProfileID   *int   `json:"pid,omitempty"`
	ExpiresAt   int64  `json:"exp"`
}

type RecordingClaims struct {
	Kind        string `json:"k"` // "rec"
	SessionID   string `json:"sid"`
	Sub         string `json:"sub"`
	RecordingID int    `json:"rid"`
	ExpiresAt   int64  `json:"exp"`
}

func (s *Signer) sign(payload any) string {
	body, _ := json.Marshal(payload)
	enc := base64.RawURLEncoding.EncodeToString(body)
	mac := hmac.New(sha256.New, s.secret)
	mac.Write([]byte(enc))
	return enc + "." + base64.RawURLEncoding.EncodeToString(mac.Sum(nil))
}

func (s *Signer) verify(token string, out any) error {
	parts := strings.Split(token, ".")
	if len(parts) != 2 {
		return ErrInvalidToken
	}
	sig, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return ErrInvalidToken
	}
	mac := hmac.New(sha256.New, s.secret)
	mac.Write([]byte(parts[0]))
	if !hmac.Equal(sig, mac.Sum(nil)) {
		return ErrInvalidToken
	}
	body, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return ErrInvalidToken
	}
	if err := json.Unmarshal(body, out); err != nil {
		return ErrInvalidToken
	}
	return nil
}

func (s *Signer) SignLive(c LiveClaims) string {
	c.Kind = "live"
	if c.ExpiresAt == 0 {
		c.ExpiresAt = time.Now().Add(6 * time.Hour).Unix()
	}
	return s.sign(c)
}

func (s *Signer) ParseLive(token string) (LiveClaims, error) {
	var c LiveClaims
	if err := s.verify(token, &c); err != nil {
		return c, err
	}
	if c.Kind != "live" || c.ChannelUUID == "" || c.SessionID == "" {
		return c, ErrInvalidToken
	}
	if time.Now().Unix() > c.ExpiresAt {
		return c, ErrExpiredToken
	}
	switch c.Format {
	case "hls", "mpegts":
	default:
		return c, ErrInvalidToken
	}
	return c, nil
}

func (s *Signer) SignRecording(c RecordingClaims) string {
	c.Kind = "rec"
	if c.ExpiresAt == 0 {
		c.ExpiresAt = time.Now().Add(12 * time.Hour).Unix()
	}
	return s.sign(c)
}

func (s *Signer) ParseRecording(token string) (RecordingClaims, error) {
	var c RecordingClaims
	if err := s.verify(token, &c); err != nil {
		return c, err
	}
	if c.Kind != "rec" || c.RecordingID <= 0 || c.SessionID == "" {
		return c, ErrInvalidToken
	}
	if time.Now().Unix() > c.ExpiresAt {
		return c, ErrExpiredToken
	}
	return c, nil
}

func NewSessionID() string {
	b := make([]byte, 16)
	if _, err := rand.Read(b); err != nil {
		return hex.EncodeToString([]byte(time.Now().Format("20060102150405.000000000")))
	}
	return hex.EncodeToString(b)
}

// RewritePlaylistLine rewrites a single HLS playlist line so segment requests
// stay on the BFF. Tags and comments pass through; blank lines return "".
func RewritePlaylistLine(line, basePath string) string {
	basePath = strings.TrimRight(basePath, "/")
	line = strings.TrimSpace(line)
	if line == "" {
		return ""
	}
	if strings.HasPrefix(line, "#") {
		return line
	}
	name := line
	if u, err := url.Parse(line); err == nil {
		name = u.Path
	}
	name = path.Base(strings.TrimRight(name, "/"))
	if name == "" || name == "." || name == "/" {
		return ""
	}
	return basePath + "/" + path.Base(name)
}

// RewriteHLSPlaylist rewrites segment URIs in an HLS media playlist so every
// request stays on the BFF. Dispatcharr emits relative segment names for live
// HLS ("3.ts") and absolute Dispatcharr URLs for in-progress DVR recordings;
// both become "<basePath>/<segment file name>".
func RewriteHLSPlaylist(body []byte, basePath string) []byte {
	var out bytes.Buffer
	sc := bufio.NewScanner(bytes.NewReader(body))
	sc.Buffer(make([]byte, 0, 64*1024), 1024*1024)
	for sc.Scan() {
		line := RewritePlaylistLine(sc.Text(), basePath)
		if line == "" {
			continue
		}
		out.WriteString(line)
		out.WriteByte('\n')
	}
	return out.Bytes()
}
