package api

import (
	"context"
	"strings"
	"time"

	"github.com/vember31/dispatcharr-tv/server/internal/dispatcharr"
	"github.com/vember31/dispatcharr-tv/server/internal/media"
	"github.com/vember31/dispatcharr-tv/server/internal/store"
)

const comskipQueuedGrace = 1500 * time.Millisecond
const comskipRunTimeout = 45 * time.Minute

// dvrSettings returns Dispatcharr's DVR settings, cached briefly so recordings
// and webhook handling don't hit Dispatcharr settings on every request.
func (s *Server) dvrSettings(ctx context.Context) dispatcharr.DVRSettings {
	var out dispatcharr.DVRSettings
	if s.getCachedJSON(ctx, "tv:dvrsettings:v1", &out) {
		if out.ComskipMode != "" || out.ComskipEnabled {
			return out
		}
	}
	fresh, err := s.ds.DVRSettings(ctx)
	if err != nil {
		return out
	}
	s.setCachedJSON(ctx, "tv:dvrsettings:v1", fresh, time.Minute)
	return fresh
}

func cpBool(m map[string]any, key string) bool {
	if m == nil {
		return false
	}
	switch v := m[key].(type) {
	case bool:
		return v
	case string:
		return strings.EqualFold(v, "true") || v == "1"
	case float64:
		return v != 0
	case int:
		return v != 0
	}
	return false
}

func parseCPTime(m map[string]any, key string) time.Time {
	raw := cpString(m, key)
	if raw == "" {
		return time.Time{}
	}
	if t, err := time.Parse(time.RFC3339Nano, raw); err == nil {
		return t.UTC()
	}
	if t, err := time.Parse(time.RFC3339, raw); err == nil {
		return t.UTC()
	}
	return time.Time{}
}

func normalizeComskipPhase(raw map[string]any) (phase, reason string, skipped bool) {
	if raw == nil {
		return "not_run", "", false
	}
	status := strings.ToLower(cpString(raw, "status"))
	reason = cpString(raw, "reason")
	skipped = cpBool(raw, "skipped")
	switch status {
	case "":
		return "not_run", reason, skipped
	case "completed":
		if skipped {
			return "skipped", reason, true
		}
		return "completed", reason, false
	case "skipped":
		return "skipped", reason, true
	case "error", "failed":
		return "error", reason, false
	default:
		return status, reason, skipped
	}
}

func comskipDetailFromRaw(raw map[string]any, phase, reason string, skipped bool) map[string]any {
	detail := map[string]any{}
	if reason != "" {
		detail["reason"] = reason
	}
	if skipped {
		detail["skipped"] = true
	}
	if raw != nil {
		if mode := cpString(raw, "mode"); mode != "" {
			detail["mode"] = mode
		}
		if n := cpIntPtr(raw, "commercials"); n != nil {
			detail["commercials"] = *n
		}
		if rc := cpIntPtr(raw, "returncode"); rc != nil {
			detail["returncode"] = *rc
		}
		if sig := cpString(raw, "signal"); sig != "" {
			detail["signal"] = sig
		}
	}
	if phase != "" {
		detail["phase"] = phase
	}
	return detail
}

// resolveComskip enriches Dispatcharr's comskip custom_properties + EDL
// markers with BFF-tracked run state (manual queue progress, last run time and
// whether it was automatic).
func (s *Server) resolveComskip(ctx context.Context, rec dispatcharr.Recording, run *store.ComskipRun, dto *RecordingDTO, dvr dispatcharr.DVRSettings, now time.Time) *ComskipDTO {
	if dto.IsInProgress {
		return nil
	}
	cp := cpMap(rec)
	raw := cpMapField(cp, "comskip")
	phase, reason, skipped := normalizeComskipPhase(raw)
	markers, edlMod := media.MarkersAndModTime(s.cfg.RecordingsRoot, s.cfg.RecordingsPrefix, cp)
	if raw == nil {
		markers = []media.Marker{}
	}
	if raw == nil || phase == "not_run" {
		// No Dispatcharr comskip state yet: unless a run is active (queued/running),
		// report not_run so the app can offer to run it.
		if run == nil || !run.Active() {
			return &ComskipDTO{Phase: "not_run", Markers: []media.Marker{}}
		}
	}
	fileMod := media.FileModTime(s.cfg.RecordingsRoot, s.cfg.RecordingsPrefix, cp)

	persist := func(r store.ComskipRun) *store.ComskipRun {
		saved, err := s.store.UpsertComskipRun(ctx, r)
		if err != nil {
			s.logger.Warn("persist comskip run", "error", err, "recording", rec.ID)
			return &r
		}
		return &saved
	}

	// Reconcile an active/manual or inferred automatic run with Dispatcharr state.
	if run != nil && run.Active() {
		if raw != nil && phase != "not_run" && phase != "queued" && phase != "running" {
			finished := now
			if !edlMod.IsZero() && !edlMod.Before(run.QueuedAt.Add(-5*time.Second)) {
				finished = edlMod.UTC()
			} else if !fileMod.IsZero() && !fileMod.Before(run.QueuedAt.Add(-5*time.Second)) {
				finished = fileMod.UTC()
			} else if ended := parseCPTime(cp, "ended_at"); !ended.IsZero() && !ended.Before(run.QueuedAt.Add(-5*time.Second)) {
				finished = ended
			}
			started := run.StartedAt
			if started == nil {
				t := run.QueuedAt
				started = &t
			}
			run.Status = phase
			run.StartedAt = started
			run.FinishedAt = &finished
			run.Detail = comskipDetailFromRaw(raw, phase, reason, skipped)
			run = persist(*run)
		} else if run.Status == "queued" && now.Sub(run.QueuedAt) >= comskipQueuedGrace {
			started := run.StartedAt
			if started == nil {
				t := run.QueuedAt
				started = &t
			}
			run.Status = "running"
			run.StartedAt = started
			run = persist(*run)
		} else if run.Status == "running" && now.Sub(run.QueuedAt) > comskipRunTimeout {
			finished := now
			run.Status = "error"
			run.FinishedAt = &finished
			run.Detail = map[string]any{"reason": "timed_out", "phase": "error"}
			run = persist(*run)
		}
	}

	// If Dispatcharr completed comskip outside the BFF (automatic post-recording
	// task, or Dispatcharr's own UI), record last-run metadata so the app can
	// show when it ran and that it was automatic.
	if raw != nil && phase != "not_run" && phase != "queued" && phase != "running" {
		if run == nil {
			finished := rec.EndTime.UTC()
			if !edlMod.IsZero() {
				finished = edlMod.UTC()
			} else if ended := parseCPTime(cp, "ended_at"); !ended.IsZero() {
				finished = ended
			} else if !fileMod.IsZero() {
				finished = fileMod.UTC()
			}
			created := store.ComskipRun{
				RecordingID: rec.ID,
				Trigger:     "auto",
				Status:      phase,
				QueuedAt:    finished,
				FinishedAt:  &finished,
				Detail:      comskipDetailFromRaw(raw, phase, reason, skipped),
			}
			run = persist(created)
		} else if !run.Active() && run.Trigger != "manual" && run.Status != phase {
			run.Status = phase
			if run.FinishedAt == nil {
				t := rec.EndTime.UTC()
				run.FinishedAt = &t
			}
			run.Detail = comskipDetailFromRaw(raw, phase, reason, skipped)
			run = persist(*run)
		}
	}

	// An active BFF-tracked run supersedes stale Dispatcharr fields (we clear
	// custom_properties.comskip before manual re-runs, and auto runs start before
	// Dispatcharr writes its result).
	if run != nil && run.Active() {
		return &ComskipDTO{
			Phase:     run.Status,
			Trigger:   run.Trigger,
			QueuedAt:  timePtr(run.QueuedAt),
			StartedAt: run.StartedAt,
			Markers:   []media.Marker{},
		}
	}

	if raw == nil || phase == "not_run" {
		return &ComskipDTO{Phase: "not_run", Markers: []media.Marker{}}
	}

	mode := cpString(raw, "mode")
	if mode == "" {
		if _, hasSegments := raw["segments_kept"]; hasSegments {
			mode = "cut"
		} else if strings.EqualFold(dvr.ComskipMode, "cut") && len(markers) == 0 {
			mode = "cut"
		} else if strings.EqualFold(dvr.ComskipMode, "mark") || len(markers) > 0 {
			mode = "mark"
		} else {
			mode = dvr.ComskipMode
		}
	}
	commercials := 0
	if n := cpIntPtr(raw, "commercials"); n != nil {
		commercials = *n
	}
	if commercials == 0 && len(markers) > 0 {
		commercials = len(markers)
	}
	trigger := ""
	var queuedAt, startedAt, finishedAt, lastRunAt *time.Time
	if run != nil {
		trigger = run.Trigger
		queuedAt = timePtrNonZero(run.QueuedAt)
		startedAt = run.StartedAt
		finishedAt = run.FinishedAt
		lastRunAt = run.FinishedAt
		if lastRunAt == nil {
			lastRunAt = timePtrNonZero(run.QueuedAt)
		}
	}
	return &ComskipDTO{
		Status:      cpString(raw, "status"),
		Mode:        mode,
		Commercials: commercials,
		Markers:     markers,
		Skipped:     skipped,
		Reason:      reason,
		Phase:       phase,
		Trigger:     trigger,
		QueuedAt:    queuedAt,
		StartedAt:   startedAt,
		FinishedAt:  finishedAt,
		LastRunAt:   lastRunAt,
	}
}

func timePtr(t time.Time) *time.Time {
	if t.IsZero() {
		return nil
	}
	return &t
}

func timePtrNonZero(t time.Time) *time.Time { return timePtr(t) }
