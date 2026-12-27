package store

import (
	"context"
	"time"
)

type ProfileInput struct {
	Sub         string
	DisplayName string
	Username    string
	Email       string
	Groups      []string
	IsAdmin     bool
}

type Profile struct {
	Sub         string    `json:"sub"`
	DisplayName string    `json:"display_name"`
	Username    string    `json:"username"`
	Email       string    `json:"email"`
	Groups      []string  `json:"groups"`
	IsAdmin     bool      `json:"is_admin"`
	LastSeenAt  time.Time `json:"last_seen_at"`
	CreatedAt   time.Time `json:"created_at"`
	UpdatedAt   time.Time `json:"updated_at"`
}

type ChannelPref struct {
	Favorite  bool      `json:"favorite"`
	Hidden    bool      `json:"hidden"`
	UpdatedAt time.Time `json:"updated_at"`
}

type WatchProgress struct {
	RecordingID int       `json:"recording_id"`
	PositionMs  int64     `json:"position_ms"`
	DurationMs  int64     `json:"duration_ms"`
	Completed   bool      `json:"completed"`
	UpdatedAt   time.Time `json:"updated_at"`
}

type ComskipRun struct {
	RecordingID int            `json:"recording_id"`
	Trigger     string         `json:"trigger"` // manual | auto
	Status      string         `json:"status"`  // queued | running | completed | skipped | error
	RequestedBy string         `json:"requested_by,omitempty"`
	QueuedAt    time.Time      `json:"queued_at"`
	StartedAt   *time.Time     `json:"started_at,omitempty"`
	FinishedAt  *time.Time     `json:"finished_at,omitempty"`
	Detail      map[string]any `json:"detail,omitempty"`
	UpdatedAt   time.Time      `json:"updated_at"`
}

func (r ComskipRun) Active() bool {
	return r.Status == "queued" || r.Status == "running"
}

type AuditEntry struct {
	Sub        string
	Action     string
	Resource   string
	ResourceID string
	Detail     map[string]any
}

// Store is the BFF's durable state. Dispatcharr remains the source of truth
// for channels, EPG, recordings, series rules and comskip; this database only
// holds app-specific state: profiles, favourites, resume positions, DVR
// ownership and an audit trail.
type Store interface {
	UpsertProfile(ctx context.Context, in ProfileInput) (Profile, error)
	GetProfile(ctx context.Context, sub string) (Profile, bool, error)
	ListProfiles(ctx context.Context) ([]Profile, error)

	GetChannelPrefs(ctx context.Context, sub string) (map[int]ChannelPref, error)
	SetChannelPref(ctx context.Context, sub string, channelID int, favorite, hidden *bool) (ChannelPref, error)

	GetWatchProgress(ctx context.Context, sub string) (map[int]WatchProgress, error)
	SetWatchProgress(ctx context.Context, sub string, p WatchProgress) (WatchProgress, error)
	DeleteWatchProgressForRecording(ctx context.Context, recordingID int) error

	SetRecordingOwner(ctx context.Context, recordingID int, sub string) error
	GetRecordingOwners(ctx context.Context, ids []int) (map[int]string, error)
	DeleteRecordingOwner(ctx context.Context, recordingID int) error

	GetComskipRuns(ctx context.Context, ids []int) (map[int]ComskipRun, error)
	GetComskipRun(ctx context.Context, id int) (ComskipRun, bool, error)
	UpsertComskipRun(ctx context.Context, run ComskipRun) (ComskipRun, error)
	DeleteComskipRun(ctx context.Context, recordingID int) error

	SetSeriesRuleOwner(ctx context.Context, key, sub string) error
	GetSeriesRuleOwners(ctx context.Context) (map[string]string, error)
	DeleteSeriesRuleOwner(ctx context.Context, key string) error

	AddAudit(ctx context.Context, e AuditEntry) error

	Ping(ctx context.Context) error
	Close()
}
