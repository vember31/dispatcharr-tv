package version

// Version and Commit are overridden at build time with -ldflags.
var (
	Version = "0.1.0-dev"
	Commit  = "unknown"
)
