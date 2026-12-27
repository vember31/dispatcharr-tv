# Deploying Dispatch TV

These are the pieces that need to exist in the [home-ops](https://github.com/vember31/home-ops) cluster. They are already applied there; this directory is the reference copy for the app repo.

## Summary of cluster changes

| Path (home-ops) | What it does |
| --- | --- |
| `kubernetes/apps/media/tv/` | Flux Kustomization + HelmRelease for `tv-bff` (2 replicas, internal service, public DNS-only ingress `tv.${SECRET_DOMAIN}`) |
| `kubernetes/apps/security/pocket-id-operator/groups/tv-users.yaml` | Pocket ID group of household viewers allowed to use the Android TV / mobile app |
| `kubernetes/apps/media/dispatcharr/app/helmrelease.yaml` | Mounts `nfs-omv-media-recordings` at `/data/recordings` so DVR files land on the shared media share |
| `kubernetes/apps/networking/blocky/app/config/config.yml` | `tv.${SECRET_DOMAIN}: ${TRAEFIK_IP}` so LAN/VPN clients reach the BFF without hairpinning through the WAN |
| `kubernetes/apps/networking/traefik/middlewares/external-direct-api.yaml` | CrowdSec bouncer/AppSec without HTML error-pages, so JSON API errors survive |
| GitLab CI/CD variable `tv` (project 52307911) | `TV_POSTGRES_USER`, `TV_POSTGRES_PASS`, `TV_SESSION_SECRET`, `TV_WEBHOOK_TOKEN` |

Dispatcharr stays on its internal-only ingress (`dispatcharr.local.${SECRET_DOMAIN}`); nothing in this change exposes Dispatcharr publicly.

## 1. GitLab CI/CD variable

Create a project variable named `tv` (masked, single-line JSON) in the `home-ops` GitLab project:

```bash
TV_POSTGRES_USER=tv
TV_POSTGRES_PASS=$(openssl rand -hex 24)
TV_SESSION_SECRET=$(openssl rand -base64 48 | tr -d '\n')
TV_WEBHOOK_TOKEN=$(openssl rand -hex 24)
printf '{"TV_POSTGRES_USER":"tv","TV_POSTGRES_PASS":"%s","TV_SESSION_SECRET":"%s","TV_WEBHOOK_TOKEN":"%s"}' \
  "$TV_POSTGRES_PASS" "$TV_SESSION_SECRET" "$TV_WEBHOOK_TOKEN"
```

`external-secrets` combines this with the existing `dispatcharr` variable (`DISPATCHARR_API_TOKEN` is used as the BFF's Dispatcharr API key) and `cloudnativepg` (`POSTGRES_SUPER_PASS` for the `postgres-init` container).

The existing `dispatcharr` API token belongs to an admin account (`duke`), which has DVR manage access. For tighter scoping later, create a standard Dispatcharr user with `dvr_access: manage`, generate an API key for it, and store that as `DISPATCHARR_API_TOKEN` in the `dispatcharr` variable or as a separate `TV_DISPATCHARR_API_KEY`.

## 2. Pocket ID

`tv-users` group (same members as `silo-users`, or adjust as needed) plus the `tv-android` public OIDC client live in the manifests:

- `isPublic: true` — the Android TV / mobile app cannot keep a client secret.
- `deviceCodeEnabled: true`, `skipConsent: false` — OAuth 2.0 Device Authorization Grant with a confirmation screen on the phone.
- `accessTokenDurationMinutes: 60`, `refreshTokenDurationMinutes: 43200` — refresh tokens last 30 days of inactivity and rotate on every use.
- `allowedUserGroups: [tv-users]` — only that group can approve a sign-in.
- No callback URLs are needed; device flow has no redirect.
- The operator writes the `tv-android-oidc-credentials` Secret in `media`; the BFF reads `client_id` from it. No client secret is used.
- **Do not put Traefik `error-pages` on the Pocket ID IngressRoute.** RFC 8628 device-flow polling expects `400 {"error":"authorization_pending"}` / `"slow_down"` JSON; the HTML error-pages middleware rewrites those responses and the app fails with a bare `400` after approving. Use the CrowdSec + Cloudflare allowlist chain without error-pages (`networking-external-api` in home-ops) instead of `external-with-errors`.

## 3. Dispatcharr

1. **Recordings mount**: add to `spec.values.persistence` in `kubernetes/apps/media/dispatcharr/app/helmrelease.yaml`:

   ```yaml
   recordings:
     type: persistentVolumeClaim
     existingClaim: nfs-omv-media-recordings
     advancedMounts:
       dispatcharr:
         web:
           - path: /data/recordings
         celery:
           - path: /data/recordings
   ```

   The NFS export must be writable by the Dispatcharr container UID. Plex already mounts this claim at `/media/recordings`; Silo sees it under `/media/recordings` through `nfs-omv-media`.

   In modular mode the celery container runs FFmpeg against a hardcoded compose hostname `web:9191`, which does not resolve in Kubernetes and fails with `rc=251` / `no_stream_data`. Set `DISPATCHARR_INTERNAL_TS_BASE_URL: http://127.0.0.1:9191` on the Dispatcharr containers (web and celery share the pod network namespace). Also run celery as UID/GID 1000 (the same UID as the web container's `dispatch` user) so files created on the NFS recordings share are owned by 1000 and can be deleted/cleaned up by the web container; otherwise NFS root squash writes them as `nobody` and deletes fail with `Permission denied`.

2. **DVR settings** (Dispatcharr UI → Settings → DVR):
   - Enable **Comskip**. Use **Mark** mode so the original file is preserved and an `.edl` is written beside it. The BFF reads that `.edl` and the app skips the breaks; if you prefer permanent removal, **Cut** mode also works (no markers will exist).
   - Set **Start early** / **End late** padding (e.g. 1 / 5 minutes).
   - Set TV path template, e.g. `TV/{show}/Season {season:02d}/{show} - S{season:02d}E{episode:02d} - {sub_title}` and movie template `Movies/{title} ({year})/{title} ({year})` so Plex/Silo parse recordings.
   - Optionally upload a custom `comskip.ini` (the DVR page has a button).
   - Leave **DVR Output Profile** unset to record the source as-is.

3. **Webhooks** (Dispatcharr → Connect → New Connection → Webhook) so cache invalidation is instant. One connection per event, URL `http://tv.media.svc.cluster.local:8080/internal/dispatcharr/events`, header `X-Auth-Token: <TV_WEBHOOK_TOKEN>`, plus header `X-Dispatcharr-Event: epg_refresh` (or `m3u_refresh`, `recording_start`, `recording_end`). Without webhooks everything still works using the BFF's short TTLs.

4. Ensure Dispatcharr's Network Access policy allows pod traffic (`10.42.0.0/16`) for the API and `STREAMS` / `M3U_EPG` endpoints if you have restricted them from "all networks".

5. Remove the Dispatcharr HDHomeRun tuner and Plex DVR schedules from Plex once the Android TV / mobile app is working, so both don't record or consume provider connections.

## 4. Blocky and DNS

In `kubernetes/apps/networking/blocky/app/config/config.yml`, under `customDNS.mapping`:

```yaml
    # Public BFF hostname; every internal client resolves it to Traefik so
    # TV traffic to the BFF stays on the LAN. External clients use the
    # DNS-only Cloudflare record (not proxied).
    tv.${SECRET_DOMAIN}: ${TRAEFIK_IP}
```

The ingress uses the same DNS-only pattern as Silo: `external-dns.kubernetes.io/target: "ipv4.${SECRET_DOMAIN}"` and `external-dns.kubernetes.io/cloudflare-proxied: "false"` with `networking-external-direct-api` (CrowdSec bouncer/AppSec; no HTML error-pages so JSON error bodies reach the app) and a Let's Encrypt certificate via the existing DNS-01 issuer. Only Traefik's WAN 443 is reachable; Dispatcharr remains private.

## 5. GitOps

Copy `kubernetes/apps/media/tv/` and `kubernetes/apps/networking/traefik/middlewares/external-direct-api.yaml` (plus its kustomization entry) into home-ops and add `- ./tv/ks.yaml` to `kubernetes/apps/media/kustomization.yaml`, add `tv-users` to `kubernetes/apps/security/pocket-id-operator/groups/kustomization.yaml`, apply the Blocky line and Dispatcharr persistence snippet, commit and push. Flux reconciles:

- `tv` Kustomization depends on `dispatcharr`, `cloudnative-pg-cluster`, `dragonfly-cluster`, `external-secrets-stores`, `pocket-id-groups`, `pocket-id-operator`.
- The `tv-android` OIDC client needs the `tv-users` group CR first (handled by the dependency).
- After reconcile, verify:

*(The BFF runs its Postgres migrations automatically on startup, including `0002_comskip_runs.sql`.)*

```bash
kubectl -n media get pods,svc,ingress,externalsecret,secret -l app.kubernetes.io/name=tv
kubectl -n flux-system get kustomization tv
kubectl -n media logs deploy/tv -f
curl -sS https://tv.${SECRET_DOMAIN}/healthz
curl -sS https://tv.${SECRET_DOMAIN}/readyz
curl -sS https://tv.${SECRET_DOMAIN}/api/v1/auth/config
curl -sS -o /dev/null -w '%{http_code}\n' https://tv.${SECRET_DOMAIN}/api/v1/me   # expect 401
kubectl -n security get pocketidoidcclient -A | grep tv-android
```

## 6. Sign-in and device install

1. Install the latest signed APK from [GitHub Releases](https://github.com/vember31/dispatcharr-tv/releases) on the Google TV / Chromecast (ADB, Downloader, or Obtainium). The default server is `https://tv.vember31.xyz`.
2. On first launch press **Sign in with Pocket ID**. The TV shows a QR code and an 8-character code; scan/open `https://id.${SECRET_DOMAIN}/device` on a phone, confirm the code matches, approve with the passkey.
3. Add other viewers from the profile picker or Settings → Add profile. Each viewer signs in with their own Pocket ID account (must be in `tv-users`).
4. Admin rights follow the Pocket ID `Administrators` group (`role: admin` custom claim on the group is also honored).
