# Dispatch TV

A native Android TV / Google TV **and phone/tablet** client for [Dispatcharr](https://github.com/Dispatcharr/Dispatcharr) with a small, OIDC-secured Backend-For-Frontend (BFF) that lives inside your Kubernetes cluster.

- **Live TV & full EPG** directly from Dispatcharr — no second guide pipeline.
- **Shared cloud DVR** with one-off and series recordings; **comskip** runs in Dispatcharr in `mark` mode and the app auto-skips commercial breaks, with Back-to-undo.
- **Multi-user with Pocket ID** — each person signs in once via OIDC device flow, gets their own profile, favorites, resume positions and playback settings on the TV; the DVR library is shared with owner-or-admin controls.
- **Dispatcharr never leaves the cluster.** The TV only talks to the BFF. Dispatcharr API keys, stream URLs and health data never reach the device.
- **Works at home and away** through one DNS-only public hostname for the BFF (no Cloudflare proxy required); Blocky resolves it locally on the LAN. Dispatcharr itself stays on its internal-only ingress / ClusterIP service.

```
Android TV / phone / tablet app ── HTTPS (OIDC bearer) ──▶ Traefik ──▶ tv-bff (media ns, stateless)
   │  device flow sign-in to Pocket ID                  ├─ Postgres `tv` db  (profiles, favorites, progress, ownership)
   │  signed play tokens for media                      ├─ Dragonfly DB 5   (EPG/recording cache, live HLS sessions)
   │                                                    └─ read-only recordings mount (EDL markers)
   │                                                              │  X-API-Key + cluster DNS
   │                                                              ▼
   └─ Pocket ID (id.<domain>)                           Dispatcharr (built-in DVR + comskip)
                                                          ├─ Postgres `dispatcharr` + Dragonfly DB 4
                                                          └─ /data/recordings ── NFS ──▶ Plex/Silo libraries
```

## Repository layout

```
android/              Kotlin + Jetpack Compose adaptive TV/mobile app (single :app module)
server/               Go BFF (`cmd/tv-bff`, `internal/...`)
deploy/kubernetes/    Flux manifests to drop into home-ops (also kept in sync there)
docs/                 Design notes and API reference
.github/workflows/    CI: Go tests + image publish, Android tests + signed APK releases
```

## How the pieces work

### Dispatcharr stays the DVR

The BFF does **not** schedule, record or run comskip itself. It fronts Dispatcharr's built-in DVR, EPG grid/search, series rules and stream proxy:

- **Recordings** are written by Dispatcharr to `/data/recordings`. We mount the existing `nfs-omv-media-recordings` share read-write into the Dispatcharr pod and read-only into `tv-bff` (for `.edl` markers). Plex and Silo already mount the same share.
- **Comskip** is configured in Dispatcharr DVR settings. Use **Mark** mode (default recommendation here): Dispatcharr leaves the recording untouched and writes an `.edl` next to it. `tv-bff` parses that EDL and the app draws commercial-break blocks on the seek bar and auto-skips those ranges (Back to undo). `Cut` mode also works — Dispatcharr removes the segments and there are no markers to skip.
- **Comskip runs and status:** the BFF tracks manual and automatic comskip runs in Postgres (`comskip_runs`) and reconciles them with Dispatcharr state + EDL/file mtimes. The API exposes phase (`not_run` / `queued` / `running` / `completed` / `skipped` / `error`), timestamps (`queued_at`, `started_at`, `finished_at`, `last_run_at`) and trigger (`manual` / `auto`). Recording-end webhooks pre-create automatic runs; polling sees Dispatcharr completion quickly. The DVR detail screen shows an evaluating card with elapsed time and last-run/trigger info, and the player shows markers/legend while evaluating.
- **Guide data** comes from `/api/epg/grid/`, channels/groups/EPG mappings from the channels API, and recording/rule badges are merged server-side so the TV only makes one guide request per 6-hour window.
- **Live streams** are initialized via Dispatcharr's native HLS output (`output_format=hls`). The BFF mints its own signed play token so the TV never sees a Dispatcharr URL or credential. Tuning a new channel stops the previous upstream HLS session first (important with single-connection providers).

### The BFF (`server/`)

Go 1.27, standard `net/http` router, `pgx`, `go-redis`, `go-oidc`, Prometheus.

**Identity & permissions**

- Validates Pocket ID **access token JWTs** against the issuer's JWKS (`TV_OIDC_ISSUER`, `TV_OIDC_CLIENT_ID`) and reads names/groups/`role` from the **userinfo** endpoint (Pocket ID releases `groups` there, not in the access token by default). Userinfo is cached briefly in Dragonfly.
- Admin = any of `TV_ADMIN_GROUPS` (default `Administrators,admins,admin`) or a `role`/`roles` claim containing `admin` (default `TV_ADMIN_ROLES`).
- **DVR permissions:** every signed-in viewer can browse, play and schedule recordings. Deleting, stopping or extending an existing recording/rule is allowed for its **creator** or a Pocket ID **admin**. Items created outside the app (e.g. Dispatcharr UI) have no owner and can only be changed by an admin.
- Profiles, favorites/hidden channels, watch progress, DVR ownership, comskip run tracking and an audit log live in the `tv` Postgres database; all are keyed by Pocket ID `sub`.

**Caching (`Dragonfly` DB 5)**

- Catalog snapshot (channels, groups, EPG data -> `tvg_id` mapping) cached 5 min, invalidated by a webhook version bump.
- EPG grid windows cached 2 min; recordings 4 s; series rules 5 s; output profiles 10 min.
- Live HLS session mapping and per-device active session in Dragonfly so any BFF replica can serve playlist/segment requests and release the previous stream on tune.
- Webhook `POST /internal/dispatcharr/events` (header `X-Auth-Token`, `X-Dispatcharr-Event: epg_refresh | m3u_refresh | recording_start | recording_end ...`) bumps cache versions immediately. TTLs are the fallback if webhooks are not configured.

**Media proxy**

- Play tokens are HMAC-signed (`TV_SESSION_SECRET`), scoped to one channel or recording, and expire (`TV_MAX_STREAM_AGE`, `TV_MAX_RECORDING_PLAY_AGE`). Media URLs need no Authorization header, so ExoPlayer behaves like any IPTV player.
- Live HLS: `POST /api/v1/channels/{id}/play` pre-initializes the upstream session synchronously so provider connection-limit errors surface immediately (HTTP 503 with Dispatcharr's message). Playlists are streamed and rewritten line-by-line, which also survives Dispatcharr's long cold-start `# dispatcharr: waiting N` comments without hitting player read timeouts.
- Live MPEG-TS: `format=mpegts` proxies the upstream stream directly (fallback).
- Recordings: completed files are proxied with HTTP Range passthrough; in-progress recordings use Dispatcharr's HLS playlist (rewritten so every segment stays on the BFF) and automatically redirect if the recording finalizes mid-play.
- EDL markers are read from the read-only recordings mount (`TV_RECORDINGS_ROOT`, default `/recordings`; Dispatcharr paths under `TV_RECORDINGS_PREFIX`, default `/data/recordings`).

### Android app — TV & phone/tablet (`android/`)

Kotlin 2.4, Compose (BOM 2026.12.00), Media3 ExoPlayer 1.11, OkHttp 5, Coil 3, kotlinx.serialization. `minSdk 26`, `compileSdk 37.2`. One universal APK adapts automatically:

- **Android TV / Google TV:** the original 10-foot D-pad UI tuned for 1080p (960×540 dp) and up, with the same focus glow/scale, rail navigation and remote shortcuts.
- **Phones & tablets:** touch layout with bottom navigation, compact responsive cards/dialogs, safe-area/notch handling, native Android keyboard for search and server entry, share/open-in-browser device sign-in, and touch-first players (tap to toggle controls, double-tap sides to seek −10 s/+30 s, scrub the timeline, tap channels to zap). Players rotate to landscape on phones and restore on exit.

- **Sign-in:** Pocket ID OAuth 2.0 Device Authorization Grant (RFC 8628) directly from the device: QR code + 8-character code on TV, or an “Open Pocket ID”/copy-code flow on phones, polling with `slow_down`/expiry handling. Public client, scopes `openid profile email groups offline_access`. Tokens are stored encrypted with an AES-256-GCM key in **Android Keystore** (no plaintext fallback). Refresh tokens rotate; refresh is single-flight per profile and persisted atomically; `invalid_grant` marks the profile for sign-in again.
- **Multi-user:** multiple Pocket ID accounts can be signed in on one TV. Cold start with more than one profile shows **Who's watching?**; each profile has its own favorites, resume points, auto-skip preference and DVR playlist. Profiles are added from the picker or Settings.
- **Home:** richer live hero with progress %, next programme and Watch now CTA; time-of-day greeting with profile avatar switch on mobile; shelves for Continue watching (with resume position/time left), Live TV (with Guide link), Coming up and Recently recorded (with DVR shortcuts); live cards show time remaining.
- **Guide:** virtualized 6-hour grid starting at the current half-hour, pinned channel column, shared focus-driven timeline pan on TV and horizontal drag-to-pan on touch, Now marker, recording/series badges, Earlier/Now/Later navigation on TV (Now reloads the current half-hour window if stale and jumps to the Now line; mobile shows Now + Refresh and relies on touch panning), native smooth touch drag/fling panning via a shared horizontal ScrollState (vertical LazyColumn scroll is never intercepted), tap a channel logo/name to tune it, long-press any programme for details/record/watch, channels without EPG data in the window are hidden, and clipped programme times align to the visible window (Watch live, Record this episode, Record new episodes/all, change/remove series rule, remove/stop recording).
- **Recordings:** In progress / Upcoming / Completed / Series rules tabs, polling refresh (fast while comskip evaluates), detail screen with Play/Resume, Play from beginning, +15/+30 min, Stop, comskip status card (evaluating progress/elapsed, last run, automatic vs manual trigger, result), Run/Retry comskip, Delete (owner/admin only), and comskip marker count.
- **Live player:** ExoPlayer HLS with tuned buffering, visible Back button (including a persistent touch back chip), D-pad channel up/down zapping on TV, tap-to-open controls and channel strip zapping on touch, channel toast, overlay with Record/Cancel, Favourite toggle, buffering/retry states, and clear messages for provider connection limits.
- **Recording player:** resume from progress, progress saving every 5 s and on exit, D-pad seeking on TV and double-tap/scrubber seeking on touch, seek bar with prominent commercial-break blocks (legend + auto-skip state, active break highlighted), automatic comskip jump, “Commercials skipped · Back undoes it” with per-break suppression, auto-skip toggle, live polling/status if comskip is still evaluating, in-progress HLS playback.
- **Search:** on-screen keyboard dialog plus Android TV voice recognition intent on TV; inline native search field with IME search on touch; results across channels, EPG programmes and recordings with the same action dialog.

## Local development

### BFF

```bash
cd server
go test ./...
go run ./cmd/tv-bff
```

For local work without a cluster, point it at a port-forwarded Dispatcharr and use the explicit dev bearer token (development only, logs a loud warning):

```bash
kubectl -n media port-forward svc/dispatcharr 19191:9191 &
export TV_DISPATCHARR_URL=http://127.0.0.1:19191
export TV_DISPATCHARR_API_KEY=<dispatcharr api key>
export TV_SESSION_SECRET=dev-session-secret-change-me
export TV_DEV_AUTH_SUB=dev          # adds the only dev identity; don't set in production
export TV_DEV_AUTH_ADMIN=true
go run ./cmd/tv-bff
curl -H 'Authorization: Bearer dev' http://127.0.0.1:8080/api/v1/channels
```

With no `TV_DATABASE_URL` / `TV_REDIS_URL` the BFF uses in-memory fallbacks. In production both are required (`TV_OIDC_ISSUER` / `TV_OIDC_CLIENT_ID` replace dev auth).

### Android

```bash
cd android
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`DEFAULT_SERVER_URL` defaults to `https://tv.vember31.xyz`; override with `-PserverUrl=https://your-host` (and the debug build allows `http://` for local BFFs, editable under **Change server** on the welcome screen). Release builds use R8 and must be signed with the repository signing secrets (see `.github/workflows/android.yml`).

## Deployment

Production manifests live in `deploy/kubernetes/apps/media/tv/` and are also applied in the [home-ops](https://github.com/vember31/home-ops) repository. See [`deploy/README.md`](deploy/README.md) for the full checklist: Pocket ID client + group, GitLab CI/CD variable `tv`, Dispatcharr recordings mount, Blocky split-horizon entry, webhooks, and release/signing.

Required runtime configuration for `tv-bff`:

| Variable | Purpose |
| --- | --- |
| `TV_DATABASE_URL` | Postgres DSN for the `tv` DB on `postgres-18-rw` |
| `TV_REDIS_URL` | Dragonfly URL, DB 5 (`redis://dragonfly.database.svc.cluster.local:6379/5`) |
| `TV_DISPATCHARR_URL` / `TV_DISPATCHARR_API_KEY` | Internal Dispatcharr URL and API key (dedicated service user) |
| `TV_OIDC_ISSUER` / `TV_OIDC_CLIENT_ID` | Pocket ID issuer and the public `tv-android` client id |
| `TV_SESSION_SECRET` | HMAC secret for play tokens |
| `TV_PUBLIC_URL` | Canonical public URL of the BFF (`https://tv.vember31.xyz`) |
| `TV_RECORDINGS_ROOT` / `TV_RECORDINGS_PREFIX` | Read-only mount root and Dispatcharr path prefix for EDL parsing |
| `TV_WEBHOOK_TOKEN` | Shared secret expected in `X-Auth-Token` on Dispatcharr webhooks |
| `TV_ADMIN_GROUPS` / `TV_ADMIN_ROLES` | Admin detection (defaults `Administrators,admins,admin` / `admin`) |
| `TV_DEV_AUTH_SUB` / `TV_DEV_AUTH_ADMIN` | Local development only |
| `TV_ADDR` / `TV_METRICS_ADDR` | Listen addresses (`:8080`, `:9090`) |

## API overview

All API routes except `/healthz`, `/readyz`, `/internal/dispatcharr/events` and `/api/v1/auth/config` require `Authorization: Bearer <Pocket ID access token>`. Media routes are authorized by scoped play tokens in the URL.

| Method & path | Description |
| --- | --- |
| `GET /api/v1/auth/config` | Public OIDC issuer/client id/scopes for the app |
| `GET /api/v1/me` | Upsert + return the current profile |
| `GET /api/v1/config` | Feature flags, output profiles, server version |
| `GET /api/v1/home` | Continue watching, live channels (with now/next), upcoming, recent |
| `GET /api/v1/channels` | Channels with prefs + now/next (`?include_hidden=true`) |
| `PUT /api/v1/channels/{id}/preference` | Set favorite/hidden |
| `GET /api/v1/channels/{id}/logo` | Proxied channel logo (auth required) |
| `GET /api/v1/guide?start=&end=` | 6h+ guide window with recording/rule badges |
| `GET /api/v1/search?q=` | Channels, EPG programmes and recordings |
| `POST /api/v1/channels/{id}/play` | Mint a live play token (`format=hls|mpegts`, optional `output_profile_id`, `device_id`) |
| `POST /api/v1/streams/{session}/stop` | Stop a live session (owner or admin) |
| `GET /api/v1/recordings` | Categorized recordings + series rules with ownership flags |
| `POST /api/v1/recordings` | Schedule one-off (`{channel_id, program}` or `{channel_id, start, end}`) |
| `GET /api/v1/recordings/{id}` | Recording detail |
| `POST /api/v1/recordings/{id}/play` | Mint a recording play token (file or HLS) |
| `PUT /api/v1/recordings/{id}/progress` | Save resume position (auto-completes at 95% / last 20s) |
| `POST /api/v1/recordings/{id}/stop` / `extend` / `comskip` | Owner/admin actions |
| `DELETE /api/v1/recordings/{id}` | Delete recording (owner/admin) |
| `GET/POST /api/v1/series-rules`, `POST .../preview`, `DELETE /series-rules/{key}` | Series rules with ownership + preview |
| `GET /stream/live/{token}`, `/index.m3u8`, `/{seq}.ts` | Live MPEG-TS / HLS proxy (play token) |
| `GET /stream/rec/{token}/file`, `/index.m3u8`, `/{seg}` | Recording proxy (play token) |
| `GET /healthz`, `GET /readyz`, `GET :9090/metrics` | Health and Prometheus metrics |

## Notes and limitations

- Comskip quality is whatever Dispatcharr/comskip produces; the app never modifies the original recording in mark mode.
- The BFF keeps no DVR state of its own — if Dispatcharr resets a rule/recording, the BFF follows on the next refresh.
- Live HLS session handoff is stored in Dragonfly; if Dragonfly is down, playback still works but the immediate pre-tune stop of the previous stream degrades to Dispatcharr's own reaper.
- The app is distributed as a signed APK on GitHub Releases (sideload via ADB, Downloader, or Obtainium); no Play Store listing is required.
- The TV UI is tuned for Google TV / Chromecast 1080p (960×540 dp) and scales up to 4K. The same APK detects TV vs. phone/tablet from the platform (`UiModeManager`/Leanback) and switches to the touch layout with no server-side changes.

## License

MIT — see [LICENSE](LICENSE).
