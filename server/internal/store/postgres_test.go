package store

import (
	"context"
	"os"
	"testing"
)

// TestPostgresStore runs against a throwaway database supplied through
// TEST_DATABASE_URL (the CI workflow provides a postgres service container).
func TestPostgresStore(t *testing.T) {
	dsn := os.Getenv("TEST_DATABASE_URL")
	if dsn == "" {
		t.Skip("TEST_DATABASE_URL not set")
	}
	ctx := context.Background()
	s, err := NewPostgres(ctx, dsn)
	if err != nil {
		t.Fatalf("connect/migrate: %v", err)
	}
	defer s.Close()
	// Migrations must be idempotent.
	if _, err := NewPostgres(ctx, dsn); err != nil {
		t.Fatalf("second connect/migrate: %v", err)
	}

	// Clean slate for repeat runs.
	_, _ = s.pool.Exec(ctx, `TRUNCATE audit_log, series_rule_owners, recording_owners, watch_progress, channel_prefs, profiles RESTART IDENTITY CASCADE`)

	p, err := s.UpsertProfile(ctx, ProfileInput{Sub: "u1", DisplayName: "Alice", Username: "alice", Email: "a@example.com", Groups: []string{"tv-users", "Administrators"}, IsAdmin: true})
	if err != nil {
		t.Fatal(err)
	}
	if p.Sub != "u1" || !p.IsAdmin || len(p.Groups) != 2 || p.DisplayName != "Alice" {
		t.Fatalf("unexpected profile: %+v", p)
	}
	// Updating with blank display name keeps the old name; admin flag follows the input.
	p2, err := s.UpsertProfile(ctx, ProfileInput{Sub: "u1", Email: "new@example.com", IsAdmin: false})
	if err != nil {
		t.Fatal(err)
	}
	if p2.DisplayName != "Alice" || p2.Email != "new@example.com" || p2.IsAdmin {
		t.Fatalf("unexpected profile update: %+v", p2)
	}
	if _, err := s.UpsertProfile(ctx, ProfileInput{Sub: "u2", DisplayName: "Bob"}); err != nil {
		t.Fatal(err)
	}
	profiles, err := s.ListProfiles(ctx)
	if err != nil || len(profiles) != 2 {
		t.Fatalf("list profiles: %v %+v", err, profiles)
	}

	// Channel prefs: only the non-nil field changes on update.
	fav := true
	pref, err := s.SetChannelPref(ctx, "u1", 10, &fav, nil)
	if err != nil || !pref.Favorite || pref.Hidden {
		t.Fatalf("set pref fav: %v %+v", err, pref)
	}
	hidden := true
	pref, err = s.SetChannelPref(ctx, "u1", 10, nil, &hidden)
	if err != nil || !pref.Favorite || !pref.Hidden {
		t.Fatalf("set pref hidden should preserve favorite: %v %+v", err, pref)
	}
	prefs, err := s.GetChannelPrefs(ctx, "u1")
	if err != nil || len(prefs) != 1 || !prefs[10].Favorite || !prefs[10].Hidden {
		t.Fatalf("get prefs: %v %+v", err, prefs)
	}

	// Watch progress upsert.
	if _, err := s.SetWatchProgress(ctx, "u1", WatchProgress{RecordingID: 7, PositionMs: 1000, DurationMs: 5000}); err != nil {
		t.Fatal(err)
	}
	if _, err := s.SetWatchProgress(ctx, "u1", WatchProgress{RecordingID: 7, PositionMs: 4900, DurationMs: 5000, Completed: true}); err != nil {
		t.Fatal(err)
	}
	progress, err := s.GetWatchProgress(ctx, "u1")
	if err != nil || progress[7].PositionMs != 4900 || !progress[7].Completed {
		t.Fatalf("progress: %v %+v", err, progress)
	}
	if err := s.DeleteWatchProgressForRecording(ctx, 7); err != nil {
		t.Fatal(err)
	}
	progress, _ = s.GetWatchProgress(ctx, "u1")
	if len(progress) != 0 {
		t.Fatalf("progress not deleted: %+v", progress)
	}

	// Recording/rule ownership.
	if err := s.SetRecordingOwner(ctx, 7, "u1"); err != nil {
		t.Fatal(err)
	}
	owners, err := s.GetRecordingOwners(ctx, []int{7, 99})
	if err != nil || owners[7] != "u1" || len(owners) != 1 {
		t.Fatalf("recording owners: %v %+v", err, owners)
	}
	if err := s.DeleteRecordingOwner(ctx, 7); err != nil {
		t.Fatal(err)
	}
	owners, _ = s.GetRecordingOwners(ctx, []int{7})
	if len(owners) != 0 {
		t.Fatalf("owner not deleted: %+v", owners)
	}
	if err := s.SetSeriesRuleOwner(ctx, "key1", "u2"); err != nil {
		t.Fatal(err)
	}
	ruleOwners, err := s.GetSeriesRuleOwners(ctx)
	if err != nil || ruleOwners["key1"] != "u2" {
		t.Fatalf("rule owners: %v %+v", err, ruleOwners)
	}
	if err := s.DeleteSeriesRuleOwner(ctx, "key1"); err != nil {
		t.Fatal(err)
	}
	ruleOwners, _ = s.GetSeriesRuleOwners(ctx)
	if len(ruleOwners) != 0 {
		t.Fatalf("rule owner not deleted: %+v", ruleOwners)
	}

	if err := s.AddAudit(ctx, AuditEntry{Sub: "u1", Action: "recording_create", Resource: "recording", ResourceID: "8", Detail: map[string]any{"x": 1}}); err != nil {
		t.Fatal(err)
	}
	var auditCount int
	if err := s.pool.QueryRow(ctx, `SELECT count(*) FROM audit_log`).Scan(&auditCount); err != nil || auditCount != 1 {
		t.Fatalf("audit count=%d err=%v", auditCount, err)
	}
	if err := s.Ping(ctx); err != nil {
		t.Fatal(err)
	}
}
