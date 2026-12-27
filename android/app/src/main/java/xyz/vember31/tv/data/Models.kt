package xyz.vember31.tv.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AuthConfigDto(
    val issuer: String = "",
    @SerialName("client_id") val clientId: String = "",
    val scopes: List<String> = emptyList(),
)

@Serializable
data class ProfileDto(
    val sub: String = "",
    @SerialName("display_name") val displayName: String = "",
    val username: String = "",
    val email: String = "",
    val groups: List<String> = emptyList(),
    @SerialName("is_admin") val isAdmin: Boolean = false,
)

@Serializable
data class OutputProfileDto(val id: Int = 0, val name: String = "")

@Serializable
data class ConfigDto(
    @SerialName("server_time") val serverTime: String = "",
    val timezone: String = "",
    val features: Map<String, Boolean> = emptyMap(),
    @SerialName("output_profiles") val outputProfiles: List<OutputProfileDto> = emptyList(),
    @SerialName("server_version") val serverVersion: String = "",
)

@Serializable
data class ProgramRecordingDto(
    val id: Int = 0,
    val status: String = "",
    @SerialName("can_manage") val canManage: Boolean = false,
)

@Serializable
data class ProgramSeriesRuleDto(
    val key: String = "",
    val mode: String = "",
    @SerialName("can_manage") val canManage: Boolean = false,
)

@Serializable
data class ProgramDto(
    val id: String = "",
    @SerialName("channel_id") val channelId: Int? = null,
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val start: String = "",
    val end: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("is_new") val isNew: Boolean = false,
    @SerialName("is_live") val isLive: Boolean = false,
    @SerialName("is_premiere") val isPremiere: Boolean = false,
    @SerialName("is_finale") val isFinale: Boolean = false,
    @SerialName("tvg_id") val tvgId: String = "",
    @SerialName("epg_source_id") val epgSourceId: Int? = null,
    val recording: ProgramRecordingDto? = null,
    @SerialName("series_rule") val seriesRule: ProgramSeriesRuleDto? = null,
)

@Serializable
data class ChannelDto(
    val id: Int = 0,
    val uuid: String = "",
    val number: String = "",
    val name: String = "",
    @SerialName("group_id") val groupId: Int = 0,
    @SerialName("group_name") val groupName: String = "",
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("is_radio") val isRadio: Boolean = false,
    @SerialName("is_adult") val isAdult: Boolean = false,
    @SerialName("epg_available") val epgAvailable: Boolean = false,
    val favorite: Boolean = false,
    val hidden: Boolean = false,
    val now: ProgramDto? = null,
    val next: ProgramDto? = null,
)

@Serializable
data class ChannelGroupDto(val id: Int = 0, val name: String = "")

@Serializable
data class ChannelsResponse(
    @SerialName("server_time") val serverTime: String = "",
    val channels: List<ChannelDto> = emptyList(),
    val groups: List<ChannelGroupDto> = emptyList(),
)

@Serializable
data class GuideChannelDto(
    val id: Int = 0,
    val uuid: String = "",
    val number: String = "",
    val name: String = "",
    @SerialName("group_name") val groupName: String = "",
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("epg_source_id") val epgSourceId: Int? = null,
    val favorite: Boolean = false,
    val hidden: Boolean = false,
)

@Serializable
data class GuideResponse(
    val start: String = "",
    val end: String = "",
    val channels: List<GuideChannelDto> = emptyList(),
    val programs: List<ProgramDto> = emptyList(),
)

@Serializable
data class HomeResponse(
    @SerialName("server_time") val serverTime: String = "",
    @SerialName("continue_watching") val continueWatching: List<RecordingDto> = emptyList(),
    val live: List<ChannelDto> = emptyList(),
    val upcoming: List<RecordingDto> = emptyList(),
    val recent: List<RecordingDto> = emptyList(),
)

@Serializable
data class OwnerDto(val sub: String = "", val name: String = "")

@Serializable
data class WatchProgressDto(
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("duration_ms") val durationMs: Long = 0,
    val completed: Boolean = false,
    @SerialName("updated_at") val updatedAt: String = "",
)

@Serializable
data class MarkerDto(
    @SerialName("start_ms") val startMs: Long = 0,
    @SerialName("end_ms") val endMs: Long = 0,
)

@Serializable
data class ComskipDto(
    val status: String = "",
    val mode: String = "",
    val commercials: Int = 0,
    val markers: List<MarkerDto> = emptyList(),
    val skipped: Boolean = false,
    val reason: String = "",
    val phase: String = "",
    val trigger: String = "",
    @SerialName("queued_at") val queuedAt: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("finished_at") val finishedAt: String? = null,
    @SerialName("last_run_at") val lastRunAt: String? = null,
)

@Serializable
data class RecordingDto(
    val id: Int = 0,
    @SerialName("channel_id") val channelId: Int = 0,
    @SerialName("channel_name") val channelName: String = "",
    @SerialName("channel_number") val channelNumber: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val start: String = "",
    val end: String = "",
    val status: String = "",
    @SerialName("is_in_progress") val isInProgress: Boolean = false,
    val playable: Boolean = false,
    @SerialName("artwork_url") val artworkUrl: String? = null,
    @SerialName("channel_logo_url") val channelLogoUrl: String? = null,
    val progress: WatchProgressDto? = null,
    val owner: OwnerDto? = null,
    @SerialName("owned_by_me") val ownedByMe: Boolean = false,
    @SerialName("can_manage") val canManage: Boolean = false,
    val comskip: ComskipDto? = null,
)

@Serializable
data class SeriesRuleDto(
    val key: String = "",
    @SerialName("tvg_id") val tvgId: String = "",
    val title: String = "",
    val mode: String = "all",
    @SerialName("title_mode") val titleMode: String = "exact",
    val description: String = "",
    @SerialName("description_mode") val descriptionMode: String = "contains",
    @SerialName("untagged_is_new") val untaggedIsNew: Boolean = false,
    @SerialName("channel_id") val channelId: Int? = null,
    @SerialName("channel_name") val channelName: String = "",
    @SerialName("epg_source_id") val epgSourceId: Int? = null,
    val owner: OwnerDto? = null,
    @SerialName("owned_by_me") val ownedByMe: Boolean = false,
    @SerialName("can_manage") val canManage: Boolean = false,
)

@Serializable
data class SeriesRulesResponse(val rules: List<SeriesRuleDto> = emptyList())

@Serializable
data class RecordingsResponse(
    @SerialName("server_time") val serverTime: String = "",
    @SerialName("in_progress") val inProgress: List<RecordingDto> = emptyList(),
    val upcoming: List<RecordingDto> = emptyList(),
    val completed: List<RecordingDto> = emptyList(),
    @SerialName("series_rules") val seriesRules: List<SeriesRuleDto> = emptyList(),
)

@Serializable
data class SearchChannelDto(val id: Int = 0, val name: String = "", val number: String = "")

@Serializable
data class SearchProgramDto(
    val id: String = "",
    @SerialName("channel_id") val channelId: Int? = null,
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val start: String = "",
    val end: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("is_new") val isNew: Boolean = false,
    @SerialName("is_live") val isLive: Boolean = false,
    @SerialName("is_premiere") val isPremiere: Boolean = false,
    @SerialName("is_finale") val isFinale: Boolean = false,
    @SerialName("tvg_id") val tvgId: String = "",
    @SerialName("epg_source_id") val epgSourceId: Int? = null,
    val recording: ProgramRecordingDto? = null,
    @SerialName("series_rule") val seriesRule: ProgramSeriesRuleDto? = null,
    @SerialName("epg_name") val epgName: String = "",
    val channels: List<SearchChannelDto> = emptyList(),
) {
    fun toProgramDto(): ProgramDto = ProgramDto(
        id = id, channelId = channelId, title = title, subtitle = subtitle, description = description,
        start = start, end = end, season = season, episode = episode, isNew = isNew, isLive = isLive,
        isPremiere = isPremiere, isFinale = isFinale, tvgId = tvgId, epgSourceId = epgSourceId,
        recording = recording, seriesRule = seriesRule,
    )
}

@Serializable
data class SearchResponse(
    val query: String = "",
    val channels: List<ChannelDto> = emptyList(),
    val programs: List<SearchProgramDto> = emptyList(),
    val recordings: List<RecordingDto> = emptyList(),
)

@Serializable
data class PreviewMatchDto(
    val id: String = "",
    @SerialName("tvg_id") val tvgId: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val start: String = "",
    val end: String = "",
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("is_new") val isNew: Boolean = false,
    @SerialName("channel_ids") val channelIds: List<Int> = emptyList(),
)

@Serializable
data class PreviewResponse(
    val matches: List<PreviewMatchDto> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val warn: Boolean = false,
)

@Serializable
data class PlayResponse(
    @SerialName("session_id") val sessionId: String = "",
    val url: String = "",
    val kind: String = "",
    @SerialName("expires_at") val expiresAt: String = "",
    @SerialName("channel_id") val channelId: Int? = null,
    @SerialName("recording_id") val recordingId: Int? = null,
)

// ---- requests ----

@Serializable
data class ChannelPrefRequest(val favorite: Boolean? = null, val hidden: Boolean? = null)

@Serializable
data class LivePlayRequest(
    val format: String = "hls",
    @SerialName("output_profile_id") val outputProfileId: Int? = null,
    @SerialName("device_id") val deviceId: String? = null,
)

@Serializable
data class ProgramInput(
    val id: String = "",
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val start: String,
    val end: String,
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("is_new") val isNew: Boolean = false,
    @SerialName("is_live") val isLive: Boolean = false,
    @SerialName("is_premiere") val isPremiere: Boolean = false,
    @SerialName("is_finale") val isFinale: Boolean = false,
    @SerialName("tvg_id") val tvgId: String = "",
    @SerialName("epg_source_id") val epgSourceId: Int? = null,
)

fun ProgramDto.toInput(): ProgramInput = ProgramInput(
    id = id, title = title, subtitle = subtitle, description = description, start = start, end = end,
    season = season, episode = episode, isNew = isNew, isLive = isLive, isPremiere = isPremiere,
    isFinale = isFinale, tvgId = tvgId, epgSourceId = epgSourceId,
)

@Serializable
data class CreateRecordingRequest(
    @SerialName("channel_id") val channelId: Int,
    val program: ProgramInput? = null,
    val start: String? = null,
    val end: String? = null,
)

@Serializable
data class ExtendRecordingRequest(@SerialName("extra_minutes") val extraMinutes: Int)

@Serializable
data class SetProgressRequest(
    @SerialName("position_ms") val positionMs: Long,
    @SerialName("duration_ms") val durationMs: Long,
    val completed: Boolean? = null,
)

@Serializable
data class SeriesRuleRequest(
    @SerialName("tvg_id") val tvgId: String = "",
    val title: String = "",
    val mode: String = "all",
    @SerialName("title_mode") val titleMode: String = "exact",
    val description: String = "",
    @SerialName("description_mode") val descriptionMode: String = "contains",
    @SerialName("untagged_is_new") val untaggedIsNew: Boolean = false,
    @SerialName("channel_id") val channelId: Int? = null,
    @SerialName("epg_source_id") val epgSourceId: Int? = null,
    val limit: Int? = null,
)

@Serializable
data class CreateSeriesRuleResponse(
    val rule: SeriesRuleDto? = null,
    val rules: List<SeriesRuleDto> = emptyList(),
)
