package store

import (
	"context"
	"embed"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"sort"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

//go:embed migrations/*.sql
var migrationsFS embed.FS

type PostgresStore struct {
	pool *pgxpool.Pool
}

func NewPostgres(ctx context.Context, databaseURL string) (*PostgresStore, error) {
	cfg, err := pgxpool.ParseConfig(databaseURL)
	if err != nil {
		return nil, fmt.Errorf("parse database url: %w", err)
	}
	cfg.MaxConns = 8
	cfg.MinConns = 1
	pool, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		return nil, fmt.Errorf("connect database: %w", err)
	}
	s := &PostgresStore{pool: pool}
	if err := s.migrate(ctx); err != nil {
		pool.Close()
		return nil, err
	}
	return s, nil
}

func (s *PostgresStore) migrate(ctx context.Context) error {
	if _, err := s.pool.Exec(ctx, `CREATE TABLE IF NOT EXISTS schema_migrations (
		version text PRIMARY KEY,
		applied_at timestamptz NOT NULL DEFAULT now()
	)`); err != nil {
		return fmt.Errorf("create schema_migrations: %w", err)
	}
	entries, err := fs.ReadDir(migrationsFS, "migrations")
	if err != nil {
		return err
	}
	names := make([]string, 0, len(entries))
	for _, e := range entries {
		if !e.IsDir() {
			names = append(names, e.Name())
		}
	}
	sort.Strings(names)
	for _, name := range names {
		var exists bool
		if err := s.pool.QueryRow(ctx, `SELECT EXISTS(SELECT 1 FROM schema_migrations WHERE version=$1)`, name).Scan(&exists); err != nil {
			return err
		}
		if exists {
			continue
		}
		sqlBytes, err := migrationsFS.ReadFile("migrations/" + name)
		if err != nil {
			return err
		}
		tx, err := s.pool.Begin(ctx)
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, string(sqlBytes)); err != nil {
			_ = tx.Rollback(ctx)
			return fmt.Errorf("migration %s: %w", name, err)
		}
		if _, err := tx.Exec(ctx, `INSERT INTO schema_migrations(version) VALUES ($1)`, name); err != nil {
			_ = tx.Rollback(ctx)
			return err
		}
		if err := tx.Commit(ctx); err != nil {
			return err
		}
	}
	return nil
}

func (s *PostgresStore) Ping(ctx context.Context) error { return s.pool.Ping(ctx) }
func (s *PostgresStore) Close()                         { s.pool.Close() }

func (s *PostgresStore) UpsertProfile(ctx context.Context, in ProfileInput) (Profile, error) {
	if in.Sub == "" {
		return Profile{}, errors.New("empty sub")
	}
	groups, _ := json.Marshal(in.Groups)
	if in.Groups == nil {
		groups = []byte("[]")
	}
	row := s.pool.QueryRow(ctx, `
		INSERT INTO profiles (sub, display_name, username, email, group_names, is_admin, last_seen_at, created_at, updated_at)
		VALUES ($1, $2, $3, $4, $5, $6, now(), now(), now())
		ON CONFLICT (sub) DO UPDATE SET
			display_name = CASE WHEN EXCLUDED.display_name <> '' THEN EXCLUDED.display_name ELSE profiles.display_name END,
			username = CASE WHEN EXCLUDED.username <> '' THEN EXCLUDED.username ELSE profiles.username END,
			email = CASE WHEN EXCLUDED.email <> '' THEN EXCLUDED.email ELSE profiles.email END,
			group_names = EXCLUDED.group_names,
			is_admin = EXCLUDED.is_admin,
			last_seen_at = now(),
			updated_at = now()
		RETURNING sub, display_name, username, email, group_names, is_admin, last_seen_at, created_at, updated_at`,
		in.Sub, in.DisplayName, in.Username, in.Email, string(groups), in.IsAdmin)
	return scanProfile(row)
}

type rowScanner interface {
	Scan(dest ...any) error
}

func scanProfile(row rowScanner) (Profile, error) {
	var p Profile
	var groups []byte
	err := row.Scan(&p.Sub, &p.DisplayName, &p.Username, &p.Email, &groups, &p.IsAdmin, &p.LastSeenAt, &p.CreatedAt, &p.UpdatedAt)
	if err != nil {
		return Profile{}, err
	}
	if len(groups) > 0 {
		_ = json.Unmarshal(groups, &p.Groups)
	}
	if p.Groups == nil {
		p.Groups = []string{}
	}
	return p, nil
}

func (s *PostgresStore) GetProfile(ctx context.Context, sub string) (Profile, bool, error) {
	row := s.pool.QueryRow(ctx, `SELECT sub, display_name, username, email, group_names, is_admin, last_seen_at, created_at, updated_at FROM profiles WHERE sub=$1`, sub)
	p, err := scanProfile(row)
	if errors.Is(err, pgx.ErrNoRows) {
		return Profile{}, false, nil
	}
	return p, err == nil, err
}

func (s *PostgresStore) ListProfiles(ctx context.Context) ([]Profile, error) {
	rows, err := s.pool.Query(ctx, `SELECT sub, display_name, username, email, group_names, is_admin, last_seen_at, created_at, updated_at FROM profiles ORDER BY created_at`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []Profile
	for rows.Next() {
		p, err := scanProfile(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, p)
	}
	return out, rows.Err()
}

func (s *PostgresStore) GetChannelPrefs(ctx context.Context, sub string) (map[int]ChannelPref, error) {
	rows, err := s.pool.Query(ctx, `SELECT channel_id, favorite, hidden, updated_at FROM channel_prefs WHERE sub=$1`, sub)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[int]ChannelPref)
	for rows.Next() {
		var id int
		var p ChannelPref
		if err := rows.Scan(&id, &p.Favorite, &p.Hidden, &p.UpdatedAt); err != nil {
			return nil, err
		}
		out[id] = p
	}
	return out, rows.Err()
}

func (s *PostgresStore) SetChannelPref(ctx context.Context, sub string, channelID int, favorite, hidden *bool) (ChannelPref, error) {
	p := ChannelPref{}
	err := s.pool.QueryRow(ctx, `
		INSERT INTO channel_prefs (sub, channel_id, favorite, hidden, updated_at)
		VALUES ($1, $2, COALESCE($3::boolean, false), COALESCE($4::boolean, false), now())
		ON CONFLICT (sub, channel_id) DO UPDATE SET
			favorite = COALESCE($3::boolean, channel_prefs.favorite),
			hidden = COALESCE($4::boolean, channel_prefs.hidden),
			updated_at = now()
		RETURNING favorite, hidden, updated_at`, sub, channelID, favorite, hidden).Scan(&p.Favorite, &p.Hidden, &p.UpdatedAt)
	return p, err
}

func (s *PostgresStore) GetWatchProgress(ctx context.Context, sub string) (map[int]WatchProgress, error) {
	rows, err := s.pool.Query(ctx, `SELECT recording_id, position_ms, duration_ms, completed, updated_at FROM watch_progress WHERE sub=$1`, sub)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[int]WatchProgress)
	for rows.Next() {
		var p WatchProgress
		if err := rows.Scan(&p.RecordingID, &p.PositionMs, &p.DurationMs, &p.Completed, &p.UpdatedAt); err != nil {
			return nil, err
		}
		out[p.RecordingID] = p
	}
	return out, rows.Err()
}

func (s *PostgresStore) SetWatchProgress(ctx context.Context, sub string, p WatchProgress) (WatchProgress, error) {
	err := s.pool.QueryRow(ctx, `
		INSERT INTO watch_progress (sub, recording_id, position_ms, duration_ms, completed, updated_at)
		VALUES ($1, $2, $3, $4, $5, now())
		ON CONFLICT (sub, recording_id) DO UPDATE SET
			position_ms = EXCLUDED.position_ms,
			duration_ms = EXCLUDED.duration_ms,
			completed = EXCLUDED.completed,
			updated_at = now()
		RETURNING updated_at`, sub, p.RecordingID, p.PositionMs, p.DurationMs, p.Completed).Scan(&p.UpdatedAt)
	return p, err
}

func (s *PostgresStore) DeleteWatchProgressForRecording(ctx context.Context, recordingID int) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM watch_progress WHERE recording_id=$1`, recordingID)
	return err
}

func (s *PostgresStore) SetRecordingOwner(ctx context.Context, recordingID int, sub string) error {
	_, err := s.pool.Exec(ctx, `INSERT INTO recording_owners (recording_id, owner_sub, created_at) VALUES ($1, $2, now())
		ON CONFLICT (recording_id) DO UPDATE SET owner_sub=EXCLUDED.owner_sub`, recordingID, sub)
	return err
}

func (s *PostgresStore) GetRecordingOwners(ctx context.Context, ids []int) (map[int]string, error) {
	out := make(map[int]string)
	if len(ids) == 0 {
		return out, nil
	}
	rows, err := s.pool.Query(ctx, `SELECT recording_id, owner_sub FROM recording_owners WHERE recording_id = ANY($1)`, ids)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var id int
		var sub string
		if err := rows.Scan(&id, &sub); err != nil {
			return nil, err
		}
		out[id] = sub
	}
	return out, rows.Err()
}

func (s *PostgresStore) DeleteRecordingOwner(ctx context.Context, recordingID int) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM recording_owners WHERE recording_id=$1`, recordingID)
	return err
}

func (s *PostgresStore) GetComskipRuns(ctx context.Context, ids []int) (map[int]ComskipRun, error) {
	out := make(map[int]ComskipRun)
	if len(ids) == 0 {
		return out, nil
	}
	rows, err := s.pool.Query(ctx, `SELECT recording_id, trigger, status, requested_by, queued_at, started_at, finished_at, detail, updated_at FROM comskip_runs WHERE recording_id = ANY($1)`, ids)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var r ComskipRun
		var detailBytes []byte
		if err := rows.Scan(&r.RecordingID, &r.Trigger, &r.Status, &r.RequestedBy, &r.QueuedAt, &r.StartedAt, &r.FinishedAt, &detailBytes, &r.UpdatedAt); err != nil {
			return nil, err
		}
		if len(detailBytes) > 0 {
			_ = json.Unmarshal(detailBytes, &r.Detail)
		}
		if r.Detail == nil {
			r.Detail = map[string]any{}
		}
		out[r.RecordingID] = r
	}
	return out, rows.Err()
}

func (s *PostgresStore) GetComskipRun(ctx context.Context, id int) (ComskipRun, bool, error) {
	var r ComskipRun
	var detailBytes []byte
	err := s.pool.QueryRow(ctx, `SELECT recording_id, trigger, status, requested_by, queued_at, started_at, finished_at, detail, updated_at FROM comskip_runs WHERE recording_id=$1`, id).
		Scan(&r.RecordingID, &r.Trigger, &r.Status, &r.RequestedBy, &r.QueuedAt, &r.StartedAt, &r.FinishedAt, &detailBytes, &r.UpdatedAt)
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return ComskipRun{}, false, nil
		}
		return ComskipRun{}, false, err
	}
	if len(detailBytes) > 0 {
		_ = json.Unmarshal(detailBytes, &r.Detail)
	}
	if r.Detail == nil {
		r.Detail = map[string]any{}
	}
	return r, true, nil
}

func (s *PostgresStore) UpsertComskipRun(ctx context.Context, run ComskipRun) (ComskipRun, error) {
	detail, _ := json.Marshal(cloneDetail(run.Detail))
	if run.QueuedAt.IsZero() {
		run.QueuedAt = time.Now().UTC()
	}
	if run.Trigger == "" {
		run.Trigger = "manual"
	}
	if run.Status == "" {
		run.Status = "queued"
	}
	err := s.pool.QueryRow(ctx, `
		INSERT INTO comskip_runs (recording_id, trigger, status, requested_by, queued_at, started_at, finished_at, detail, updated_at)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, now())
		ON CONFLICT (recording_id) DO UPDATE SET
			trigger = EXCLUDED.trigger,
			status = EXCLUDED.status,
			requested_by = EXCLUDED.requested_by,
			queued_at = EXCLUDED.queued_at,
			started_at = EXCLUDED.started_at,
			finished_at = EXCLUDED.finished_at,
			detail = EXCLUDED.detail,
			updated_at = now()
		RETURNING updated_at`, run.RecordingID, run.Trigger, run.Status, run.RequestedBy, run.QueuedAt, run.StartedAt, run.FinishedAt, string(detail)).Scan(&run.UpdatedAt)
	if err != nil {
		return ComskipRun{}, err
	}
	run.Detail = cloneDetail(run.Detail)
	return run, nil
}

func (s *PostgresStore) DeleteComskipRun(ctx context.Context, recordingID int) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM comskip_runs WHERE recording_id=$1`, recordingID)
	return err
}

func (s *PostgresStore) SetSeriesRuleOwner(ctx context.Context, key, sub string) error {
	_, err := s.pool.Exec(ctx, `INSERT INTO series_rule_owners (rule_key, owner_sub, created_at) VALUES ($1, $2, now())
		ON CONFLICT (rule_key) DO UPDATE SET owner_sub=EXCLUDED.owner_sub`, key, sub)
	return err
}

func (s *PostgresStore) GetSeriesRuleOwners(ctx context.Context) (map[string]string, error) {
	rows, err := s.pool.Query(ctx, `SELECT rule_key, owner_sub FROM series_rule_owners`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make(map[string]string)
	for rows.Next() {
		var k, sub string
		if err := rows.Scan(&k, &sub); err != nil {
			return nil, err
		}
		out[k] = sub
	}
	return out, rows.Err()
}

func (s *PostgresStore) DeleteSeriesRuleOwner(ctx context.Context, key string) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM series_rule_owners WHERE rule_key=$1`, key)
	return err
}

func (s *PostgresStore) AddAudit(ctx context.Context, e AuditEntry) error {
	detail, _ := json.Marshal(e.Detail)
	if e.Detail == nil {
		detail = []byte("{}")
	}
	_, err := s.pool.Exec(ctx, `INSERT INTO audit_log (sub, action, resource, resource_id, detail) VALUES ($1, $2, $3, $4, $5)`, e.Sub, e.Action, e.Resource, e.ResourceID, string(detail))
	return err
}

var _ = time.Now
