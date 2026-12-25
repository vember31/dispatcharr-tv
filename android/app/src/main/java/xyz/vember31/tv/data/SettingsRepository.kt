package xyz.vember31.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class AppSettings(
    val serverUrl: String,
    val autoSkipCommercials: Boolean = true,
    val showSkipNotice: Boolean = true,
    val liveFormat: String = "hls",
    val outputProfileId: Int? = null,
    val deviceId: String = "",
)

class SettingsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        if (_settings.value.deviceId.isBlank()) {
            val id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, id).apply()
            _settings.value = _settings.value.copy(deviceId = id)
        }
    }

    private fun read(): AppSettings = AppSettings(
        serverUrl = normalizeUrl(prefs.getString(KEY_SERVER_URL, null) ?: BuildConfigDefaults.serverUrl),
        autoSkipCommercials = prefs.getBoolean(KEY_AUTO_SKIP, true),
        showSkipNotice = prefs.getBoolean(KEY_SKIP_NOTICE, true),
        liveFormat = prefs.getString(KEY_LIVE_FORMAT, "hls") ?: "hls",
        outputProfileId = prefs.getInt(KEY_OUTPUT_PROFILE, -1).takeIf { it > 0 },
        deviceId = prefs.getString(KEY_DEVICE_ID, "") ?: "",
    )

    fun setServerUrl(url: String) {
        val normalized = normalizeUrl(url)
        prefs.edit().putString(KEY_SERVER_URL, normalized).apply()
        _settings.value = _settings.value.copy(serverUrl = normalized)
    }

    fun setAutoSkip(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SKIP, enabled).apply()
        _settings.value = _settings.value.copy(autoSkipCommercials = enabled)
    }

    fun setShowSkipNotice(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SKIP_NOTICE, enabled).apply()
        _settings.value = _settings.value.copy(showSkipNotice = enabled)
    }

    fun setLiveFormat(format: String) {
        val normalized = if (format == "mpegts") "mpegts" else "hls"
        prefs.edit().putString(KEY_LIVE_FORMAT, normalized).apply()
        _settings.value = _settings.value.copy(liveFormat = normalized)
    }

    fun setOutputProfileId(id: Int?) {
        prefs.edit().putInt(KEY_OUTPUT_PROFILE, id ?: -1).apply()
        _settings.value = _settings.value.copy(outputProfileId = id)
    }

    companion object {
        fun normalizeUrl(raw: String): String {
            var url = raw.trim()
            if (url.isEmpty()) return BuildConfigDefaults.serverUrl
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
            return url.trimEnd('/')
        }

        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_AUTO_SKIP = "auto_skip"
        private const val KEY_SKIP_NOTICE = "show_skip_notice"
        private const val KEY_LIVE_FORMAT = "live_format"
        private const val KEY_OUTPUT_PROFILE = "output_profile_id"
        private const val KEY_DEVICE_ID = "device_id"
    }
}

object BuildConfigDefaults {
    val serverUrl: String = xyz.vember31.tv.BuildConfig.DEFAULT_SERVER_URL
    val appVersion: String = xyz.vember31.tv.BuildConfig.APP_VERSION
}
