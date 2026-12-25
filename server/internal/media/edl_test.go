package media

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestParseEDL(t *testing.T) {
	edl := "# comment\n10.0 20.5 0\n20.4 25.0 0\n30.0 30.0 0\nbad line\n\n40.0 45.0 0\n"
	markers, err := ParseEDL(strings.NewReader(edl))
	if err != nil {
		t.Fatal(err)
	}
	if len(markers) != 2 {
		t.Fatalf("expected 2 merged markers, got %d: %+v", len(markers), markers)
	}
	if markers[0].StartMs != 10000 || markers[0].EndMs != 25000 {
		t.Fatalf("unexpected first marker: %+v", markers[0])
	}
	if markers[1].StartMs != 40000 || markers[1].EndMs != 45000 {
		t.Fatalf("unexpected second marker: %+v", markers[1])
	}
}

func TestMarkersFromRecording(t *testing.T) {
	root := t.TempDir()
	dir := filepath.Join(root, "Shows", "Season 01")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "Show - S01E01.edl"), []byte("5.0 15.0 0\n60.0 90.0 0\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	cp := map[string]any{
		"file_path": "/data/recordings/Shows/Season 01/Show - S01E01.mkv",
		"comskip":   map[string]any{"status": "completed", "mode": "mark", "edl": "Show - S01E01.edl", "commercials": float64(2)},
	}
	markers := MarkersFromRecording(root, "/data/recordings", cp)
	if len(markers) != 2 || markers[0].StartMs != 5000 || markers[1].EndMs != 90000 {
		t.Fatalf("unexpected markers: %+v", markers)
	}

	// Traversal in the EDL name or server path must never escape the root.
	bad := map[string]any{
		"file_path": "/data/recordings/../../etc/passwd",
		"comskip":   map[string]any{"edl": "passwd"},
	}
	if got := MarkersFromRecording(root, "/data/recordings", bad); len(got) != 0 {
		t.Fatalf("expected no markers for traversal path, got %+v", got)
	}
	bad2 := map[string]any{
		"file_path": "/data/recordings/Shows/Season 01/Show - S01E01.mkv",
		"comskip":   map[string]any{"edl": "../Shows/Season 01/Show - S01E01.edl"},
	}
	if got := MarkersFromRecording(root, "/data/recordings", bad2); len(got) != 0 {
		t.Fatalf("expected no markers for traversal EDL name, got %+v", got)
	}

	// Missing comskip section -> no markers.
	if got := MarkersFromRecording(root, "/data/recordings", map[string]any{"file_path": "/data/recordings/x.mkv"}); len(got) != 0 {
		t.Fatalf("expected no markers without comskip, got %+v", got)
	}
}
