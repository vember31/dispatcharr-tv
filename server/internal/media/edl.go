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
	comskip, _ := cp["comskip"].(map[string]any)
	if comskip == nil {
		return []Marker{}
	}
	edlName, _ := comskip["edl"].(string)
	if edlName == "" || strings.ContainsAny(edlName, `/\`) {
		return []Marker{}
	}
	filePath, _ := cp["file_path"].(string)
	if filePath == "" {
		return []Marker{}
	}
	prefix = strings.TrimRight(prefix, "/")
	if !strings.HasPrefix(filePath, prefix+"/") {
		return []Marker{}
	}
	rel := strings.TrimPrefix(filePath, prefix+"/")
	relDir := path.Dir(rel)
	candidate := filepath.Join(root, filepath.FromSlash(relDir), edlName)
	absRoot, err := filepath.Abs(root)
	if err != nil {
		return []Marker{}
	}
	absCandidate, err := filepath.Abs(candidate)
	if err != nil {
		return []Marker{}
	}
	if absCandidate != absRoot && !strings.HasPrefix(absCandidate, absRoot+string(os.PathSeparator)) {
		return []Marker{}
	}
	f, err := os.Open(absCandidate)
	if err != nil {
		return []Marker{}
	}
	defer f.Close()
	markers, err := ParseEDL(f)
	if err != nil {
		return []Marker{}
	}
	return markers
}
