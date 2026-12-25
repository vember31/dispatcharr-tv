package xyz.vember31.tv.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ModelsTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; isLenient = true }

    @Test
    fun `decodes home response with channels, recordings and comskip markers`() {
        val payload = """
            {
              "server_time": "2026-12-25T20:00:00.123456Z",
              "continue_watching": [
                {
                  "id": 9, "channel_id": 1, "channel_name": "News One", "channel_number": "2",
                  "title": "Evening News", "subtitle": "Top stories", "description": "Daily news",
                  "start": "2026-12-25T18:00:00Z", "end": "2026-12-25T19:00:00Z",
                  "status": "completed", "is_in_progress": false, "playable": true,
                  "artwork_url": "https://tv.vember31.xyz/api/v1/artwork/logo/4",
                  "progress": {"position_ms": 1234000, "duration_ms": 3600000, "completed": false, "updated_at": "2026-12-25T20:00:00Z"},
                  "owner": {"sub": "u1", "name": "Alice"}, "owned_by_me": true, "can_manage": true,
                  "comskip": {"status": "completed", "mode": "mark", "commercials": 2, "markers": [{"start_ms": 10000, "end_ms": 30000}, {"start_ms": 60000, "end_ms": 90000}]}
                }
              ],
              "live": [
                {"id": 1, "uuid": "ch-1", "number": "2", "name": "News One", "group_id": 5, "group_name": "General", "logo_url": "https://tv.vember31.xyz/api/v1/channels/1/logo", "epg_available": true, "favorite": true, "hidden": false,
                 "now": {"id": "501", "channel_id": 1, "title": "Evening News", "start": "2026-12-25T18:00:00Z", "end": "2026-12-25T19:00:00Z", "is_new": true},
                 "next": {"id": "502", "channel_id": 1, "title": "Late News", "start": "2026-12-25T19:00:00Z", "end": "2026-12-25T20:00:00Z"}}
              ],
              "upcoming": [], "recent": []
            }
        """.trimIndent()
        val home = json.decodeFromString(HomeResponse.serializer(), payload)
        assertEquals(1, home.continueWatching.size)
        assertEquals(1, home.live.size)
        val rec = home.continueWatching.first()
        assertEquals(9, rec.id)
        assertEquals(3_600_000L, rec.durationMs())
        assertTrue(rec.canManage)
        assertTrue(rec.hasSkipMarkers())
        assertEquals(2, rec.comskip?.markers?.size)
        assertEquals(30_000L, rec.comskip?.markers?.first()?.endMs)
        assertEquals(1_234_000L, rec.resumePositionMs())
        assertEquals(1_234_000f / 3_600_000f, rec.progressFraction()!!, 0.001f)

        val ch = home.live.first()
        assertEquals("2", ch.number)
        assertTrue(ch.favorite)
        assertEquals("Evening News", ch.now?.title)
        assertTrue(ch.now?.isNew == true)
        assertEquals("Late News", ch.next?.title)
        assertFalse(ch.hidden)
    }

    @Test
    fun `decodes search response and flattened search program`() {
        val payload = """
            {
              "query": "match",
              "channels": [],
              "programs": [
                {"id": "503", "channel_id": 2, "title": "Match", "subtitle": "Final", "description": "Big match",
                 "start": "2026-12-25T19:45:00Z", "end": "2026-12-25T20:45:00Z", "is_live": true, "tvg_id": "sports.us",
                 "epg_source_id": 1, "epg_name": "Sports",
                 "channels": [{"id": 2, "name": "Sports", "number": "1"}],
                 "recording": {"id": 44, "status": "scheduled", "can_manage": false},
                 "series_rule": {"key": "abc", "mode": "new", "can_manage": true}}
              ],
              "recordings": []
            }
        """.trimIndent()
        val sr = json.decodeFromString(SearchResponse.serializer(), payload)
        assertEquals(1, sr.programs.size)
        val p = sr.programs.first()
        assertEquals("Match", p.title)
        assertEquals("Sports", p.epgName)
        assertEquals(1, p.channels.size)
        assertTrue(p.isLive)
        val program = p.toProgramDto()
        assertEquals("503", program.id)
        assertEquals(2, program.channelId)
        assertEquals("Sports", p.channels.first().name)
        assertEquals(44, program.recording?.id)
        assertEquals("new", program.seriesRule?.mode)
    }

    @Test
    fun `decodes playback and error-relevant response shapes`() {
        val play = json.decodeFromString(
            PlayResponse.serializer(),
            """{"session_id":"sid","url":"https://tv.vember31.xyz/stream/live/a/b/index.m3u8","kind":"hls","expires_at":"2026-12-26T02:00:00Z","channel_id":1}""",
        )
        assertEquals("hls", play.kind)
        assertEquals(1, play.channelId)
        val config = json.decodeFromString(
            ConfigDto.serializer(),
            """{"server_time":"2026-12-25T20:00:00Z","timezone":"America/Chicago","features":{"dvr":true},"output_profiles":[{"id":1,"name":"Media Server (AC3 Audio)"}],"server_version":"0.1.0"}""",
        )
        assertEquals("Media Server (AC3 Audio)", config.outputProfiles.first().name)
        assertTrue(config.features["dvr"] == true)
    }

    @Test
    fun `decodes auth config and device authorization endpoints`() {
        val auth = json.decodeFromString(
            AuthConfigDto.serializer(),
            """{"issuer":"https://id.vember31.xyz","client_id":"tv-android","scopes":["openid","profile","email","groups","offline_access"]}""",
        )
        assertEquals("https://id.vember31.xyz", auth.issuer)
        assertEquals("tv-android", auth.clientId)
        assertTrue(auth.scopes.contains("offline_access"))
        val discovery = json.decodeFromString(
            OidcDiscovery.serializer(),
            """{"issuer":"https://id.vember31.xyz","device_authorization_endpoint":"https://id.vember31.xyz/api/oidc/device/authorize","token_endpoint":"https://id.vember31.xyz/api/oidc/token","userinfo_endpoint":"https://id.vember31.xyz/api/oidc/userinfo"}""",
        )
        assertTrue(discovery.deviceAuthorizationEndpoint.endsWith("/device/authorize"))
    }

    @Test
    fun `time and duration helpers format sensible labels`() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Chicago"))
            val ms = "2026-12-25T20:00:00Z".epochMs()
            assertEquals("2:00 PM", ms.clockLabel())
            assertEquals("Today", ms.dayLabel(nowMs = "2026-12-25T21:00:00Z".epochMs()))
            assertEquals("Tomorrow", "2026-12-26T15:00:00Z".epochMs().dayLabel(nowMs = ms))
            assertEquals("1h 30m", (0L).durationLabel(90 * 60 * 1000L))
            assertEquals("45m", (0L).durationLabel(45 * 60 * 1000L))
            assertEquals("1:02:03", 3_723_000L.positionLabel())
            assertEquals("4:05", 245_000L.positionLabel())
        } finally {
            TimeZone.setDefault(old)
        }
        assertEquals(0L, "not-a-date".epochMs())
        assertNotNull("2026-12-25T20:00:00+00:00".instantOrNull())
    }

    @Test
    fun `url normalisation adds https and trims trailing slash`() {
        assertEquals("https://tv.example.com", SettingsRepository.normalizeUrl("tv.example.com/"))
        assertEquals("http://10.0.0.5:8080", SettingsRepository.normalizeUrl("http://10.0.0.5:8080/"))
        assertEquals("https://tv.example.com/a", SettingsRepository.normalizeUrl(" https://tv.example.com/a/ "))
        assertTrue(isValidServerUrl("https://tv.example.com"))
        assertFalse(isValidServerUrl("not a url"))
    }
}
