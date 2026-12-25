package xyz.vember31.tv.ui.player

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.vember31.tv.TvApplication
import xyz.vember31.tv.ui.DeviceMode
import xyz.vember31.tv.data.ApiException
import xyz.vember31.tv.data.ChannelDto
import xyz.vember31.tv.data.CreateRecordingRequest
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.epochMs
import xyz.vember31.tv.data.isAiringAt
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.toInput
import xyz.vember31.tv.data.userMessage

data class LivePlayerUiState(
    val loading: Boolean = true,
    val tuning: Boolean = true,
    val error: String? = null,
    val buffering: Boolean = false,
    val playing: Boolean = false,
    val channels: List<ChannelDto> = emptyList(),
    val currentChannelId: Int? = null,
    val recordingBusy: Boolean = false,
    val recording: RecordingDto? = null,
    val message: String? = null,
) {
    val currentChannel: ChannelDto? get() = channels.firstOrNull { it.id == currentChannelId }
    val currentIndex: Int get() = channels.indexOfFirst { it.id == currentChannelId }
}

class LivePlayerViewModel(
    application: Application,
    private val initialChannelId: Int,
) : AndroidViewModel(application) {
    private val container = (application as TvApplication).container
    private val api = container.api
    private val session = container.session
    private val settings = container.settings
    private val sub: String get() = session.state.value.activeSub ?: ""
    private val deviceId: String get() = settings.settings.value.deviceId

    private val _state = MutableStateFlow(LivePlayerUiState())
    val state: StateFlow<LivePlayerUiState> = _state.asStateFlow()

    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(12_000, 40_000, 1_500, 2_500)
        .build()

    private val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent("DispatchTV/${xyz.vember31.tv.BuildConfig.APP_VERSION}")
        .setConnectTimeoutMs(10_000)
        .setReadTimeoutMs(30_000)
        .setAllowCrossProtocolRedirects(false)

    val player: ExoPlayer = ExoPlayer.Builder(application)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
        .build()
        .also { exo ->
            exo.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            exo.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> _state.update { it.copy(buffering = true) }
                        Player.STATE_READY -> _state.update { it.copy(buffering = false, tuning = false, loading = false, error = null) }
                        Player.STATE_ENDED -> _state.update { it.copy(buffering = false, playing = false) }
                        Player.STATE_IDLE -> _state.update { it.copy(buffering = false) }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { it.copy(playing = isPlaying) }
                }

                override fun onPlayerError(error: PlaybackException) {
                    _state.update {
                        it.copy(
                            loading = false,
                            tuning = false,
                            buffering = false,
                            error = playbackErrorMessage(error),
                        )
                    }
                }
            })
        }

    private var tuneJob: Job? = null
    private var currentSessionId: String = ""
    private var currentRecording: RecordingDto? = null
    private var recordingRefreshJob: Job? = null

    init {
        viewModelScope.launch { loadChannelsAndTune(initialChannelId) }
        // Keep now/next and recording indicators fresh during long viewing sessions.
        viewModelScope.launch {
            while (isActive) {
                delay(45_000)
                refreshChannelsSilently()
            }
        }
    }

    private fun playbackErrorMessage(error: PlaybackException): String {
        val name = error.errorCodeName
        val cause = error.cause?.message
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The stream couldn't be played (server returned an error). The channel may be busy or offline."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Network problem while tuning this channel."
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> if (DeviceMode.isTv) "This channel uses a format this TV can't decode. Try selecting an output profile in Settings." else "This channel uses a format this device can't decode. Try selecting an output profile in Settings."
            else -> "Playback failed ($name)${cause?.let { ": $it" } ?: ""}"
        }
    }

    private suspend fun loadChannelsAndTune(targetChannelId: Int) {
        if (_state.value.channels.isEmpty()) {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val resp = api.channels(sub)
                _state.update { it.copy(channels = resp.channels) }
                val exists = resp.channels.any { it.id == targetChannelId }
                val id = if (exists) targetChannelId else resp.channels.firstOrNull()?.id
                if (id == null) {
                    _state.update { it.copy(loading = false, tuning = false, error = "No channels are available. Add channels in Dispatcharr first.") }
                    return
                }
                tune(id)
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, tuning = false, error = e.userMessage()) }
            }
        } else {
            tune(targetChannelId)
        }
    }

    fun retry() {
        val id = _state.value.currentChannelId ?: initialChannelId
        viewModelScope.launch {
            if (_state.value.channels.isEmpty()) loadChannelsAndTune(id) else tune(id)
        }
    }

    fun tune(channelId: Int) {
        tuneJob?.cancel()
        recordingRefreshJob?.cancel()
        val oldSession = currentSessionId
        currentSessionId = ""
        currentRecording = null
        tuneJob = viewModelScope.launch {
            // Break-before-make: drop the old player stream and upstream session
            // before asking Dispatcharr for the new channel. Providers with a single
            // connection otherwise reject the new tune while the old one lingers.
            player.stop()
            player.clearMediaItems()
            if (oldSession.isNotBlank()) {
                container.appScope.launch { runCatching { api.stopStream(sub, oldSession) } }
            }
            _state.update {
                it.copy(
                    currentChannelId = channelId,
                    tuning = true,
                    loading = false,
                    error = null,
                    buffering = true,
                    playing = false,
                    recording = null,
                    message = null,
                )
            }
            val fmt = settings.settings.value.liveFormat
            val profile = settings.settings.value.outputProfileId
            try {
                val play = api.playChannel(sub, channelId, fmt, profile, deviceId)
                currentSessionId = play.sessionId
                val item = MediaItem.Builder()
                    .setUri(play.url)
                    .setMediaId(channelId.toString())
                    .build()
                player.setMediaItem(item)
                player.prepare()
                player.playWhenReady = true
                refreshRecordingForCurrent()
            } catch (e: ApiException) {
                _state.update {
                    it.copy(
                        tuning = false,
                        loading = false,
                        buffering = false,
                        error = when {
                            e.status == 503 || e.code == "upstream_unavailable" -> e.message
                            else -> e.message.ifBlank { "Couldn't start this channel." }
                        },
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(tuning = false, loading = false, buffering = false, error = e.userMessage()) }
            }
        }
    }

    fun zap(delta: Int) {
        val st = _state.value
        if (st.channels.isEmpty()) return
        val idx = st.currentIndex
        if (idx < 0) return
        val next = st.channels.getOrNull((idx + delta).coerceIn(0, st.channels.lastIndex)) ?: return
        if (next.id != st.currentChannelId) tune(next.id)
    }

    fun tuneByIndex(index: Int) {
        val ch = _state.value.channels.getOrNull(index) ?: return
        if (ch.id != _state.value.currentChannelId) tune(ch.id)
    }

    fun toggleFavorite() {
        val ch = _state.value.currentChannel ?: return
        viewModelScope.launch {
            try {
                api.setChannelPref(sub, ch.id, favorite = !ch.favorite)
                _state.update { st ->
                    st.copy(
                        channels = st.channels.map { if (it.id == ch.id) it.copy(favorite = !ch.favorite) else it },
                        message = if (!ch.favorite) "Added to favourites" else "Removed from favourites",
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(message = e.userMessage()) }
            }
        }
    }

    fun recordOrCancelCurrentProgram() {
        val st = _state.value
        val ch = st.currentChannel ?: return
        val prog = ch.now ?: run {
            _state.update { it.copy(message = "No programme information is available for this channel.") }
            return
        }
        if (!prog.isAiringAt(nowMs())) return
        if (st.recordingBusy) return
        val existing = st.recording
        if (existing != null) {
            if (!existing.canManage) {
                _state.update { it.copy(message = "Already scheduled by ${existing.owner?.name ?: "another viewer"}") }
                return
            }
            _state.update { it.copy(recordingBusy = true) }
            viewModelScope.launch {
                try {
                    api.deleteRecording(sub, existing.id)
                    currentRecording = null
                    _state.update { it.copy(recordingBusy = false, recording = null, message = "Recording cancelled") }
                } catch (e: Exception) {
                    _state.update { it.copy(recordingBusy = false, message = e.userMessage()) }
                }
            }
        } else {
            _state.update { it.copy(recordingBusy = true) }
            viewModelScope.launch {
                try {
                    val rec = api.createRecording(
                        sub,
                        CreateRecordingRequest(channelId = ch.id, program = prog.toInput()),
                    )
                    currentRecording = rec
                    _state.update { it.copy(recordingBusy = false, recording = rec, message = "Recording scheduled") }
                    refreshRecordingForCurrent()
                } catch (e: Exception) {
                    _state.update { it.copy(recordingBusy = false, message = e.userMessage()) }
                }
            }
        }
    }

    private fun refreshRecordingForCurrent() {
        recordingRefreshJob?.cancel()
        recordingRefreshJob = viewModelScope.launch {
            val st = _state.value
            val ch = st.currentChannel ?: return@launch
            val prog = ch.now ?: return@launch
            try {
                val recs = api.recordings(sub)
                val match = (recs.inProgress + recs.upcoming).firstOrNull { rec ->
                    rec.channelId == ch.id && overlapping(rec.start, rec.end, prog.start, prog.end, prog.id)
                }
                currentRecording = match
                _state.update { it.copy(recording = match) }
            } catch (_: Exception) {
            }
        }
    }

    private fun overlapping(recStart: String, recEnd: String, progStart: String, progEnd: String, programId: String): Boolean {
        val rs = recStart.epochMs()
        val re = recEnd.epochMs()
        val ps = progStart.epochMs()
        val pe = progEnd.epochMs()
        val overlap = minOf(re, pe) - maxOf(rs, ps)
        val dur = (pe - ps).coerceAtLeast(1)
        return overlap > dur / 2
    }

    private suspend fun refreshChannelsSilently() {
        if (sub.isBlank()) return
        try {
            val resp = api.channels(sub)
            _state.update { st -> st.copy(channels = resp.channels) }
            refreshRecordingForCurrent()
        } catch (_: Exception) {
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    private var released = false

    /** Explicit teardown used when the player composable leaves composition. */
    fun release() {
        if (released) return
        released = true
        val sid = currentSessionId
        currentSessionId = ""
        val subSnapshot = sub
        tuneJob?.cancel()
        recordingRefreshJob?.cancel()
        viewModelScope.cancel()
        player.release()
        if (sid.isNotBlank() && subSnapshot.isNotBlank()) {
            container.appScope.launch { runCatching { api.stopStream(subSnapshot, sid) } }
        }
    }

    override fun onCleared() {
        super.onCleared()
        release()
    }
}
