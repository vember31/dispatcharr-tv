package api

import (
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/media"
)

type AuthConfigDTO struct {
	Issuer   string   `json:"issuer"`
	ClientID string   `json:"client_id"`
	Scopes   []string `json:"scopes"`
}

type ProfileDTO struct {
	Sub         string    `json:"sub"`
	DisplayName string    `json:"display_name"`
	Username    string    `json:"username"`
	Email       string    `json:"email"`
	Groups      []string  `json:"groups"`
	IsAdmin     bool      `json:"is_admin"`
	LastSeenAt  time.Time `json:"last_seen_at"`
	CreatedAt   time.Time `json:"created_at"`
}

type OutputProfileDTO struct {
	ID   int    `json:"id"`
	Name string `json:"name"`
}

type ConfigDTO struct {
	ServerTime     time.Time          `json:"server_time"`
	Timezone       string             `json:"timezone"`
	Features       map[string]bool    `json:"features"`
	OutputProfiles []OutputProfileDTO `json:"output_profiles"`
	ServerVersion  string             `json:"server_version"`
}

type ProgramRecordingDTO struct {
	ID        int    `json:"id"`
	Status    string `json:"status"`
	CanManage bool   `json:"can_manage"`
}

type ProgramSeriesRuleDTO struct {
	Key       string `json:"key"`
	Mode      string `json:"mode"`
	CanManage bool   `json:"can_manage"`
}

type ProgramDTO struct {
	ID          string                `json:"id"`
	ChannelID   int                   `json:"channel_id,omitempty"`
	Title       string                `json:"title"`
	Subtitle    *string               `json:"subtitle,omitempty"`
	Description *string               `json:"description,omitempty"`
	Start       time.Time             `json:"start"`
	End         time.Time             `json:"end"`
	Season      *int                  `json:"season,omitempty"`
	Episode     *int                  `json:"episode,omitempty"`
	IsNew       bool                  `json:"is_new"`
	IsLive      bool                  `json:"is_live"`
	IsPremiere  bool                  `json:"is_premiere"`
	IsFinale    bool                  `json:"is_finale"`
	TvgID       string                `json:"tvg_id,omitempty"`
	EPGSourceID *int                  `json:"epg_source_id,omitempty"`
	Recording   *ProgramRecordingDTO  `json:"recording,omitempty"`
	SeriesRule  *ProgramSeriesRuleDTO `json:"series_rule,omitempty"`
}

type ChannelDTO struct {
	ID           int         `json:"id"`
	UUID         string      `json:"uuid"`
	Number       string      `json:"number"`
	Name         string      `json:"name"`
	GroupID      int         `json:"group_id"`
	GroupName    string      `json:"group_name"`
	LogoURL      string      `json:"logo_url,omitempty"`
	IsRadio      bool        `json:"is_radio"`
	IsAdult      bool        `json:"is_adult"`
	EpgAvailable bool        `json:"epg_available"`
	Favorite     bool        `json:"favorite"`
	Hidden       bool        `json:"hidden"`
	Now          *ProgramDTO `json:"now,omitempty"`
	Next         *ProgramDTO `json:"next,omitempty"`
}

type ChannelsResponse struct {
	ServerTime time.Time         `json:"server_time"`
	Channels   []ChannelDTO      `json:"channels"`
	Groups     []ChannelGroupDTO `json:"groups"`
}

type ChannelGroupDTO struct {
	ID   int    `json:"id"`
	Name string `json:"name"`
}

type GuideChannelDTO struct {
	ID          int    `json:"id"`
	UUID        string `json:"uuid"`
	Number      string `json:"number"`
	Name        string `json:"name"`
	GroupName   string `json:"group_name"`
	LogoURL     string `json:"logo_url,omitempty"`
	EPGSourceID *int   `json:"epg_source_id,omitempty"`
	Favorite    bool   `json:"favorite"`
	Hidden      bool   `json:"hidden"`
}

type GuideResponse struct {
	Start    time.Time         `json:"start"`
	End      time.Time         `json:"end"`
	Channels []GuideChannelDTO `json:"channels"`
	Programs []ProgramDTO      `json:"programs"`
}

type HomeResponse struct {
	ServerTime       time.Time      `json:"server_time"`
	ContinueWatching []RecordingDTO `json:"continue_watching"`
	Live             []ChannelDTO   `json:"live"`
	Upcoming         []RecordingDTO `json:"upcoming"`
	Recent           []RecordingDTO `json:"recent"`
}

type SearchChannelDTO struct {
	ID     int    `json:"id"`
	Name   string `json:"name"`
	Number string `json:"number"`
}

type SearchProgramDTO struct {
	ProgramDTO
	EPGName  string             `json:"epg_name,omitempty"`
	Channels []SearchChannelDTO `json:"channels"`
}

type SearchResponse struct {
	Query      string             `json:"query"`
	Channels   []ChannelDTO       `json:"channels"`
	Programs   []SearchProgramDTO `json:"programs"`
	Recordings []RecordingDTO     `json:"recordings"`
}

type OwnerDTO struct {
	Sub  string `json:"sub,omitempty"`
	Name string `json:"name"`
}

type WatchProgressDTO struct {
	PositionMs int64     `json:"position_ms"`
	DurationMs int64     `json:"duration_ms"`
	Completed  bool      `json:"completed"`
	UpdatedAt  time.Time `json:"updated_at"`
}

type ComskipDTO struct {
	Status      string         `json:"status,omitempty"`
	Mode        string         `json:"mode,omitempty"`
	Commercials int            `json:"commercials"`
	Markers     []media.Marker `json:"markers"`
	Skipped     bool           `json:"skipped,omitempty"`
	Reason      string         `json:"reason,omitempty"`
	Phase       string         `json:"phase,omitempty"`
	Trigger     string         `json:"trigger,omitempty"`
	QueuedAt    *time.Time     `json:"queued_at,omitempty"`
	StartedAt   *time.Time     `json:"started_at,omitempty"`
	FinishedAt  *time.Time     `json:"finished_at,omitempty"`
	LastRunAt   *time.Time     `json:"last_run_at,omitempty"`
}

type RecordingDTO struct {
	ID             int               `json:"id"`
	ChannelID      int               `json:"channel_id"`
	ChannelName    string            `json:"channel_name"`
	ChannelNumber  string            `json:"channel_number"`
	Title          string            `json:"title"`
	Subtitle       *string           `json:"subtitle,omitempty"`
	Description    *string           `json:"description,omitempty"`
	Season         *int              `json:"season,omitempty"`
	Episode        *int              `json:"episode,omitempty"`
	Start          time.Time         `json:"start"`
	End            time.Time         `json:"end"`
	Status         string            `json:"status"`
	IsInProgress   bool              `json:"is_in_progress"`
	Playable       bool              `json:"playable"`
	ArtworkURL     string            `json:"artwork_url,omitempty"`
	ChannelLogoURL string            `json:"channel_logo_url,omitempty"`
	Progress       *WatchProgressDTO `json:"progress,omitempty"`
	Owner          *OwnerDTO         `json:"owner,omitempty"`
	OwnedByMe      bool              `json:"owned_by_me"`
	CanManage      bool              `json:"can_manage"`
	Comskip        *ComskipDTO       `json:"comskip,omitempty"`
}

type RecordingsResponse struct {
	ServerTime  time.Time       `json:"server_time"`
	InProgress  []RecordingDTO  `json:"in_progress"`
	Upcoming    []RecordingDTO  `json:"upcoming"`
	Completed   []RecordingDTO  `json:"completed"`
	SeriesRules []SeriesRuleDTO `json:"series_rules"`
}

type SeriesRuleDTO struct {
	Key             string    `json:"key"`
	TvgID           string    `json:"tvg_id"`
	Title           string    `json:"title"`
	Mode            string    `json:"mode"`
	TitleMode       string    `json:"title_mode"`
	Description     string    `json:"description"`
	DescriptionMode string    `json:"description_mode"`
	UntaggedIsNew   bool      `json:"untagged_is_new"`
	ChannelID       *int      `json:"channel_id,omitempty"`
	ChannelName     string    `json:"channel_name,omitempty"`
	EPGSourceID     *int      `json:"epg_source_id,omitempty"`
	Owner           *OwnerDTO `json:"owner,omitempty"`
	OwnedByMe       bool      `json:"owned_by_me"`
	CanManage       bool      `json:"can_manage"`
}

type SeriesRulesResponse struct {
	Rules []SeriesRuleDTO `json:"rules"`
}

type PreviewMatchDTO struct {
	ID          string    `json:"id"`
	TvgID       string    `json:"tvg_id"`
	Title       string    `json:"title"`
	Subtitle    *string   `json:"subtitle,omitempty"`
	Description *string   `json:"description,omitempty"`
	Start       time.Time `json:"start"`
	End         time.Time `json:"end"`
	Season      *int      `json:"season,omitempty"`
	Episode     *int      `json:"episode,omitempty"`
	IsNew       bool      `json:"is_new"`
	ChannelIDs  []int     `json:"channel_ids"`
}

type PreviewResponse struct {
	Matches []PreviewMatchDTO `json:"matches"`
	Total   int               `json:"total"`
	Limit   int               `json:"limit"`
	Warn    bool              `json:"warn"`
}

type PlayResponse struct {
	SessionID   string    `json:"session_id"`
	URL         string    `json:"url"`
	Kind        string    `json:"kind"`
	ExpiresAt   time.Time `json:"expires_at"`
	ChannelID   int       `json:"channel_id,omitempty"`
	RecordingID int       `json:"recording_id,omitempty"`
}

type ChannelPreferenceRequest struct {
	Favorite *bool `json:"favorite"`
	Hidden   *bool `json:"hidden"`
}

type ProgramInput struct {
	ID          string    `json:"id"`
	Title       string    `json:"title"`
	Subtitle    *string   `json:"subtitle,omitempty"`
	Description *string   `json:"description,omitempty"`
	Start       time.Time `json:"start"`
	End         time.Time `json:"end"`
	Season      *int      `json:"season,omitempty"`
	Episode     *int      `json:"episode,omitempty"`
	IsNew       bool      `json:"is_new,omitempty"`
	IsLive      bool      `json:"is_live,omitempty"`
	IsPremiere  bool      `json:"is_premiere,omitempty"`
	IsFinale    bool      `json:"is_finale,omitempty"`
	TvgID       string    `json:"tvg_id,omitempty"`
	EPGSourceID *int      `json:"epg_source_id,omitempty"`
}

type CreateRecordingRequest struct {
	ChannelID int           `json:"channel_id"`
	Program   *ProgramInput `json:"program,omitempty"`
	Start     *time.Time    `json:"start,omitempty"`
	End       *time.Time    `json:"end,omitempty"`
}

type ExtendRecordingRequest struct {
	ExtraMinutes int `json:"extra_minutes"`
}

type SetProgressRequest struct {
	PositionMs int64 `json:"position_ms"`
	DurationMs int64 `json:"duration_ms"`
	Completed  *bool `json:"completed,omitempty"`
}

type SeriesRuleRequest struct {
	TvgID           string `json:"tvg_id"`
	Title           string `json:"title"`
	Mode            string `json:"mode"`
	TitleMode       string `json:"title_mode"`
	Description     string `json:"description"`
	DescriptionMode string `json:"description_mode"`
	UntaggedIsNew   bool   `json:"untagged_is_new"`
	ChannelID       *int   `json:"channel_id,omitempty"`
	EPGSourceID     *int   `json:"epg_source_id,omitempty"`
	Limit           int    `json:"limit,omitempty"`
}
