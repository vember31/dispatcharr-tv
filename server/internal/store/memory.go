package store

import (
	"context"
	"fmt"
	"sort"
	"sync"
	"time"
)

// MemoryStore is a non-durable implementation used for local development and
// tests. Production always uses PostgresStore.
type MemoryStore struct {
	mu           sync.RWMutex
	profiles     map[string]Profile
	prefs        map[string]map[int]ChannelPref
	progress     map[string]map[int]WatchProgress
	recOwners    map[int]string
	comskipRuns  map[int]ComskipRun
	ruleOwners   map[string]string
	audit        []AuditEntry
	auditCounter int
}

func NewMemory() *MemoryStore {
	return &MemoryStore{
		profiles:    make(map[string]Profile),
		prefs:       make(map[string]map[int]ChannelPref),
		progress:    make(map[string]map[int]WatchProgress),
		recOwners:   make(map[int]string),
		comskipRuns: make(map[int]ComskipRun),
		ruleOwners:  make(map[string]string),
	}
}

func (m *MemoryStore) UpsertProfile(_ context.Context, in ProfileInput) (Profile, error) {
	if in.Sub == "" {
		return Profile{}, fmt.Errorf("empty sub")
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	now := time.Now().UTC()
	p, ok := m.profiles[in.Sub]
	if !ok {
		p = Profile{Sub: in.Sub, CreatedAt: now}
	}
	if in.DisplayName != "" {
		p.DisplayName = in.DisplayName
	}
	if in.Username != "" {
		p.Username = in.Username
	}
	if in.Email != "" {
		p.Email = in.Email
	}
	p.Groups = append([]string(nil), in.Groups...)
	p.IsAdmin = in.IsAdmin
	p.LastSeenAt = now
	p.UpdatedAt = now
	m.profiles[in.Sub] = p
	return p, nil
}

func (m *MemoryStore) GetProfile(_ context.Context, sub string) (Profile, bool, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	p, ok := m.profiles[sub]
	return p, ok, nil
}

func (m *MemoryStore) ListProfiles(_ context.Context) ([]Profile, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make([]Profile, 0, len(m.profiles))
	for _, p := range m.profiles {
		out = append(out, p)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].CreatedAt.Before(out[j].CreatedAt) })
	return out, nil
}

func (m *MemoryStore) GetChannelPrefs(_ context.Context, sub string) (map[int]ChannelPref, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make(map[int]ChannelPref, len(m.prefs[sub]))
	for k, v := range m.prefs[sub] {
		out[k] = v
	}
	return out, nil
}

func (m *MemoryStore) SetChannelPref(_ context.Context, sub string, channelID int, favorite, hidden *bool) (ChannelPref, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.prefs[sub] == nil {
		m.prefs[sub] = make(map[int]ChannelPref)
	}
	pref := m.prefs[sub][channelID]
	if favorite != nil {
		pref.Favorite = *favorite
	}
	if hidden != nil {
		pref.Hidden = *hidden
	}
	pref.UpdatedAt = time.Now().UTC()
	m.prefs[sub][channelID] = pref
	return pref, nil
}

func (m *MemoryStore) GetWatchProgress(_ context.Context, sub string) (map[int]WatchProgress, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make(map[int]WatchProgress, len(m.progress[sub]))
	for k, v := range m.progress[sub] {
		out[k] = v
	}
	return out, nil
}

func (m *MemoryStore) SetWatchProgress(_ context.Context, sub string, p WatchProgress) (WatchProgress, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.progress[sub] == nil {
		m.progress[sub] = make(map[int]WatchProgress)
	}
	p.UpdatedAt = time.Now().UTC()
	m.progress[sub][p.RecordingID] = p
	return p, nil
}

func (m *MemoryStore) DeleteWatchProgressForRecording(_ context.Context, recordingID int) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	for _, byRec := range m.progress {
		delete(byRec, recordingID)
	}
	return nil
}

func (m *MemoryStore) SetRecordingOwner(_ context.Context, recordingID int, sub string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.recOwners[recordingID] = sub
	return nil
}

func (m *MemoryStore) GetRecordingOwners(_ context.Context, ids []int) (map[int]string, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make(map[int]string, len(ids))
	for _, id := range ids {
		if sub, ok := m.recOwners[id]; ok {
			out[id] = sub
		}
	}
	return out, nil
}

func (m *MemoryStore) DeleteRecordingOwner(_ context.Context, recordingID int) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.recOwners, recordingID)
	return nil
}

func cloneDetail(in map[string]any) map[string]any {
	if in == nil {
		return map[string]any{}
	}
	out := make(map[string]any, len(in))
	for k, v := range in {
		out[k] = v
	}
	return out
}

func (m *MemoryStore) GetComskipRuns(_ context.Context, ids []int) (map[int]ComskipRun, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make(map[int]ComskipRun, len(ids))
	for _, id := range ids {
		if run, ok := m.comskipRuns[id]; ok {
			run.Detail = cloneDetail(run.Detail)
			out[id] = run
		}
	}
	return out, nil
}

func (m *MemoryStore) GetComskipRun(_ context.Context, id int) (ComskipRun, bool, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	run, ok := m.comskipRuns[id]
	if ok {
		run.Detail = cloneDetail(run.Detail)
	}
	return run, ok, nil
}

func (m *MemoryStore) UpsertComskipRun(_ context.Context, run ComskipRun) (ComskipRun, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if run.Detail == nil {
		run.Detail = map[string]any{}
	} else {
		run.Detail = cloneDetail(run.Detail)
	}
	if run.QueuedAt.IsZero() {
		run.QueuedAt = time.Now().UTC()
	}
	run.UpdatedAt = time.Now().UTC()
	m.comskipRuns[run.RecordingID] = run
	return run, nil
}

func (m *MemoryStore) DeleteComskipRun(_ context.Context, recordingID int) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.comskipRuns, recordingID)
	return nil
}

func (m *MemoryStore) SetSeriesRuleOwner(_ context.Context, key, sub string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.ruleOwners[key] = sub
	return nil
}

func (m *MemoryStore) GetSeriesRuleOwners(_ context.Context) (map[string]string, error) {
	m.mu.RLock()
	defer m.mu.RUnlock()
	out := make(map[string]string, len(m.ruleOwners))
	for k, v := range m.ruleOwners {
		out[k] = v
	}
	return out, nil
}

func (m *MemoryStore) DeleteSeriesRuleOwner(_ context.Context, key string) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	delete(m.ruleOwners, key)
	return nil
}

func (m *MemoryStore) AddAudit(_ context.Context, e AuditEntry) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.auditCounter++
	m.audit = append(m.audit, e)
	if len(m.audit) > 1000 {
		m.audit = m.audit[len(m.audit)-1000:]
	}
	return nil
}

func (m *MemoryStore) Ping(context.Context) error { return nil }
func (m *MemoryStore) Close()                     {}
