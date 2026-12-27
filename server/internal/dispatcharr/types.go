package dispatcharr

import (
	"bytes"
	"encoding/json"
	"strconv"
	"strings"
	"time"
)

type Channel struct {
	ID                       int        `json:"id"`
	UUID                     string     `json:"uuid"`
	Name                     string     `json:"name"`
	ChannelNumber            *float64   `json:"channel_number"`
	ChannelGroupID           *int       `json:"channel_group_id"`
	TvgID                    *string    `json:"tvg_id"`
	EpgDataID                *int       `json:"epg_data_id"`
	LogoID                   *int       `json:"logo_id"`
	UserLevel                int        `json:"user_level"`
	IsAdult                  bool       `json:"is_adult"`
	IsCatchup                bool       `json:"is_catchup"`
	CatchupDays              int        `json:"catchup_days"`
	IsRadio                  bool       `json:"is_radio"`
	HiddenFromOutput         bool       `json:"hidden_from_output"`
	Streams                  []int      `json:"streams"`
	StreamProfileID          *int       `json:"stream_profile_id"`
	EffectiveName            FlexString `json:"effective_name"`
	EffectiveChannelNumber   FlexString `json:"effective_channel_number"`
	EffectiveChannelGroupID  FlexString `json:"effective_channel_group_id"`
	EffectiveLogoID          FlexString `json:"effective_logo_id"`
	EffectiveTvgID           FlexString `json:"effective_tvg_id"`
	EffectiveEpgDataID       FlexString `json:"effective_epg_data_id"`
	EffectiveStreamProfileID FlexString `json:"effective_stream_profile_id"`
}

// FlexString decodes values that Dispatcharr serializes inconsistently as a
// string, number, or null depending on whether the field is overridden.
type FlexString string

func (f *FlexString) UnmarshalJSON(b []byte) error {
	trimmed := bytes.TrimSpace(b)
	if len(trimmed) == 0 || bytes.Equal(trimmed, []byte("null")) {
		*f = ""
		return nil
	}
	var s string
	if err := json.Unmarshal(trimmed, &s); err == nil {
		*f = FlexString(s)
		return nil
	}
	var n json.Number
	dec := json.NewDecoder(bytes.NewReader(trimmed))
	dec.UseNumber()
	if err := dec.Decode(&n); err == nil {
		*f = FlexString(n.String())
		return nil
	}
	*f = FlexString(strings.Trim(string(trimmed), `"`))
	return nil
}

func (f FlexString) String() string { return string(f) }

func (c Channel) DisplayName() string {
	if s := strings.TrimSpace(c.EffectiveName.String()); s != "" {
		return s
	}
	return c.Name
}

func (c Channel) DisplayNumber() string {
	if s := strings.TrimSpace(c.EffectiveChannelNumber.String()); s != "" && s != "None" {
		if v, err := strconv.ParseFloat(s, 64); err == nil {
			return strconv.FormatFloat(v, 'f', -1, 64)
		}
		return s
	}
	if c.ChannelNumber != nil {
		return strconv.FormatFloat(*c.ChannelNumber, 'f', -1, 64)
	}
	return ""
}

func (c Channel) GroupID() int {
	if c.ChannelGroupID != nil {
		return *c.ChannelGroupID
	}
	if v, err := strconv.Atoi(strings.TrimSpace(c.EffectiveChannelGroupID.String())); err == nil {
		return v
	}
	return 0
}

func (c Channel) Logo() int {
	if c.LogoID != nil {
		return *c.LogoID
	}
	if v, err := strconv.Atoi(strings.TrimSpace(c.EffectiveLogoID.String())); err == nil {
		return v
	}
	return 0
}

func (c Channel) EPGData() int {
	if c.EpgDataID != nil {
		return *c.EpgDataID
	}
	if v, err := strconv.Atoi(strings.TrimSpace(c.EffectiveEpgDataID.String())); err == nil {
		return v
	}
	return 0
}

func (c Channel) TVGID() string {
	if c.TvgID != nil && strings.TrimSpace(*c.TvgID) != "" {
		return *c.TvgID
	}
	if s := strings.TrimSpace(c.EffectiveTvgID.String()); s != "" && s != "None" {
		return s
	}
	return ""
}

type ChannelGroup struct {
	ID           int    `json:"id"`
	Name         string `json:"name"`
	SortOrder    *int   `json:"sort_order"`
	ChannelCount int    `json:"channel_count"`
}

type EPGData struct {
	ID        int    `json:"id"`
	TvgID     string `json:"tvg_id"`
	Name      string `json:"name"`
	IconURL   string `json:"icon_url"`
	EPGSource int    `json:"epg_source"`
}

type EPGSource struct {
	ID         int    `json:"id"`
	Name       string `json:"name"`
	SourceType string `json:"source_type"`
	IsActive   bool   `json:"is_active"`
}

type GridProgram struct {
	ID               json.RawMessage `json:"id"`
	StartTime        time.Time       `json:"start_time"`
	EndTime          time.Time       `json:"end_time"`
	Title            *string         `json:"title"`
	SubTitle         *string         `json:"sub_title"`
	Description      *string         `json:"description"`
	TvgID            *string         `json:"tvg_id"`
	Season           *int            `json:"season"`
	Episode          *int            `json:"episode"`
	IsNew            bool            `json:"is_new"`
	IsLive           bool            `json:"is_live"`
	IsPremiere       bool            `json:"is_premiere"`
	IsFinale         bool            `json:"is_finale"`
	CustomProperties map[string]any  `json:"custom_properties,omitempty"`
}

// IDString returns the program primary key as a string. Real programs use an
// integer id; dummy guide programs use a synthetic "prefix-channelId-..."
// string, so the JSON number must not be assumed.
func (p GridProgram) IDString() string {
	raw := bytes.TrimSpace(p.ID)
	if len(raw) == 0 || bytes.Equal(raw, []byte("null")) {
		return ""
	}
	var s string
	if err := json.Unmarshal(raw, &s); err == nil {
		return s
	}
	return string(raw)
}

func (p GridProgram) TitleString() string {
	if p.Title == nil {
		return ""
	}
	return *p.Title
}

func (p GridProgram) TvgIDString() string {
	if p.TvgID == nil {
		return ""
	}
	return *p.TvgID
}

type gridResponse struct {
	Data []GridProgram `json:"data"`
}

type ProgramSearchResponse struct {
	Count    int                   `json:"count"`
	Next     *string               `json:"next"`
	Previous *string               `json:"previous"`
	Results  []ProgramSearchResult `json:"results"`
}

type ProgramSearchResult struct {
	ID          int             `json:"id"`
	Title       string          `json:"title"`
	SubTitle    *string         `json:"sub_title"`
	Description *string         `json:"description"`
	StartTime   time.Time       `json:"start_time"`
	EndTime     time.Time       `json:"end_time"`
	TvgID       *string         `json:"tvg_id"`
	EPGSource   string          `json:"epg_source"`
	EPGName     string          `json:"epg_name"`
	EPGIconURL  string          `json:"epg_icon_url"`
	Channels    []SearchChannel `json:"channels"`
	Streams     json.RawMessage `json:"streams"`
}

type SearchChannel struct {
	ID            int     `json:"id"`
	Name          string  `json:"name"`
	ChannelNumber float64 `json:"channel_number"`
	ChannelGroup  string  `json:"channel_group"`
	TvgID         string  `json:"tvg_id"`
}

type Recording struct {
	ID               int            `json:"id"`
	Channel          int            `json:"channel"`
	StartTime        time.Time      `json:"start_time"`
	EndTime          time.Time      `json:"end_time"`
	TaskID           *string        `json:"task_id"`
	CustomProperties map[string]any `json:"custom_properties"`
}

type RecordingList []Recording

type SeriesRule struct {
	TvgID           string `json:"tvg_id"`
	Mode            string `json:"mode,omitempty"`
	UntaggedIsNew   bool   `json:"untagged_is_new,omitempty"`
	Title           string `json:"title,omitempty"`
	TitleMode       string `json:"title_mode,omitempty"`
	Description     string `json:"description,omitempty"`
	DescriptionMode string `json:"description_mode,omitempty"`
	ChannelID       *int   `json:"channel_id,omitempty"`
	EPGSourceID     *int   `json:"epg_source_id,omitempty"`
}

type seriesRulesResponse struct {
	Rules []SeriesRule `json:"rules"`
}

type SeriesRulePreviewResponse struct {
	Matches  []PreviewMatch `json:"matches"`
	Total    int            `json:"total"`
	Limit    int            `json:"limit"`
	EPGFound bool           `json:"epg_found"`
	Warn     bool           `json:"warn"`
}

type PreviewMatch struct {
	ID          int       `json:"id"`
	TvgID       string    `json:"tvg_id"`
	Title       string    `json:"title"`
	SubTitle    *string   `json:"sub_title"`
	Description *string   `json:"description"`
	StartTime   time.Time `json:"start_time"`
	EndTime     time.Time `json:"end_time"`
	Season      *int      `json:"season"`
	Episode     *int      `json:"episode"`
	IsNew       bool      `json:"is_new"`
}

type OutputProfile struct {
	ID         int    `json:"id"`
	Name       string `json:"name"`
	Command    string `json:"command"`
	Parameters string `json:"parameters"`
	IsActive   bool   `json:"is_active"`
	Locked     bool   `json:"locked"`
}

type RecordingPayload struct {
	Channel          any            `json:"channel"`
	StartTime        time.Time      `json:"start_time"`
	EndTime          time.Time      `json:"end_time"`
	CustomProperties map[string]any `json:"custom_properties,omitempty"`
}

// DVRSettings mirrors the comskip-relevant subset of Dispatcharr's DVR settings.
type DVRSettings struct {
	ComskipEnabled bool   `json:"comskip_enabled"`
	ComskipMode    string `json:"comskip_mode"`
	ComskipHWAccel string `json:"comskip_hw_accel"`
}

type coreSetting struct {
	Key   string          `json:"key"`
	Value json.RawMessage `json:"value"`
}
