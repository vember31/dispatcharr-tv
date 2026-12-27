package media

import (
	"bufio"
	"io"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
)

// Marker is a commercial break in milliseconds, as produced from a comskip
// EDL sidecar (which stores start/end in seconds).
type Marker struct {
	StartMs int64 `json:"start_ms"`
	EndMs   int64 `json:"end_ms"`
}

// ParseEDL parses comskip's EDL format: one break per line as
// "<start_seconds> <end_seconds> [action]".
func ParseEDL(r io.Reader) ([]Marker, error) {
	markers := make([]Marker, 0)
	sc := bufio.NewScanner(r)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		start, err1 := strconv.ParseFloat(fields[0], 64)
		end, err2 := strconv.ParseFloat(fields[1], 64)
		if err1 != nil || err2 != nil || start < 0 || end <= start {
			continue
		}
		markers = append(markers, Marker{
			StartMs: int64(start * 1000),
			EndMs:   int64(end * 1000),
		})
	}
	if err := sc.Err(); err != nil {
		return nil, err
	}
	sort.Slice(markers, func(i, j int) bool { return markers[i].StartMs < markers[j].StartMs })
	merged := make([]Marker, 0, len(markers))
	for _, m := range markers {
		if len(merged) > 0 && m.StartMs <= merged[len(merged)-1].EndMs+50 {
			if m.EndMs > merged[len(merged)-1].EndMs {
				merged[len(merged)-1].EndMs = m.EndMs
			}
			continue
		}
		merged = append(merged, m)
	}
	return merged, nil
}

// MarkersFromRecording resolves the comskip EDL sidecar for a Dispatcharr
// recording custom_properties blob using the read-only recordings mount.
//
// Dispatcharr writes recordings under /data/recordings (the prefix) and we
// mount the same NFS share at root. custom_properties.file_path is the
// server-side path and custom_properties.comskip.edl is the EDL basename
// next to the final recording file. Only mark-mode recordings have an EDL.
func MarkersFromRecording(root, prefix string, cp map[string]any) []Marker {
	markers, _ := MarkersAndModTime(root, prefix, cp)
	return markers
}

// MarkersAndModTime parses the comskip EDL sidecar and returns its modification
// time (when available), which is the closest Dispatcharr exposes to a comskip
// completion timestamp.
func MarkersAndModTime(root, prefix string, cp map[string]any) ([]Marker, time.Time) {
	comskip, _ := cp["comskip"].(map[string]any)
	if comskip == nil {
		return []Marker{}, time.Time{}
	}
	edlName, _ := comskip["edl"].(string)
	if edlName == "" || strings.ContainsAny(edlName, `/\`) {
		return []Marker{}, time.Time{}
	}
	filePath, _ := cp["file_path"].(string)
	if filePath == "" {
		return []Marker{}, time.Time{}
	}
	candidate, ok := resolveRecordingPath(root, prefix, filePath, edlName)
	if !ok {
		return []Marker{}, time.Time{}
	}
	f, err := os.Open(candidate)
	if err != nil {
		return []Marker{}, time.Time{}
	}
	defer f.Close()
	var mod time.Time
	if st, statErr := f.Stat(); statErr == nil {
		mod = st.ModTime().UTC()
	}
	markers, err := ParseEDL(f)
	if err != nil {
		return []Marker{}, mod
	}
	return markers, mod
}

// FileModTime returns the modification time of the recording file resolved from
// custom_properties.file_path, if it exists under the mounted recordings root.
func FileModTime(root, prefix string, cp map[string]any) time.Time {
	filePath, _ := cp["file_path"].(string)
	if filePath == "" {
		return time.Time{}
	}
	candidate, ok := resolveRecordingPath(root, prefix, filePath, "")
	if !ok {
		return time.Time{}
	}
	st, err := os.Stat(candidate)
	if err != nil {
		return time.Time{}
	}
	return st.ModTime().UTC()
}

func resolveRecordingPath(root, prefix, filePath, sibling string) (string, bool) {
	prefix = strings.TrimRight(prefix, "/")
	if filePath == "" || !strings.HasPrefix(filePath, prefix+"/") {
		return "", false
	}
	rel := strings.TrimPrefix(filePath, prefix+"/")
	relDir := path.Dir(rel)
	candidate := filepath.Join(root, filepath.FromSlash(relDir))
	if sibling != "" {
		candidate = filepath.Join(candidate, sibling)
	} else {
		candidate = filepath.Join(root, filepath.FromSlash(rel))
	}
	absRoot, err := filepath.Abs(root)
	if err != nil {
		return "", false
	}
	absCandidate, err := filepath.Abs(candidate)
	if err != nil {
		return "", false
	}
	if absCandidate != absRoot && !strings.HasPrefix(absCandidate, absRoot+string(os.PathSeparator)) {
		return "", false
	}
	return absCandidate, true
}
