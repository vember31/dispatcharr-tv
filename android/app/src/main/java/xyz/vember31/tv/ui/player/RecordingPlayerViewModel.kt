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
import xyz.vember31.tv.data.MarkerDto
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.durationMs
import xyz.vember31.tv.data.effectivePhase
import xyz.vember31.tv.data.findCommercialSkip
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.resumePositionMs
import xyz.vember31.tv.data.userMessage

data class RecordingPlayerUiState(
    val loading: Boolean = true,
    val tuning: Boolean = true,
    val error: String? = null,
    val buffering: Boolean = false,
    val playing: Boolean = false,
    val recording: RecordingDto? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val autoSkip: Boolean = true,
    val activeSkip: MarkerDto? = null,
    val skipCount: Int = 0,
    val message: String? = null,
)

class RecordingPlayerViewModel(
    application: Application,
    private val recordingId: Int,
    private val restart: Boolean,
) : AndroidViewModel(application) {
    private val container = (application as TvApplication).container
    private val api = container.api
    private val session = container.session
    private val settings = container.settings
    private val sub: String get() = session.state.value.activeSub ?: ""

    private val _state = MutableStateFlow(RecordingPlayerUiState())
    val state: StateFlow<RecordingPlayerUiState> = _state.asStateFlow()

    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(15_000, 45_000, 2_000, 3_000)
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
                        Player.STATE_READY -> {
                            if (seekToBeginningOnReady) {
                                // Live HLS event playlists otherwise start near the live edge;
                                // in-progress recordings should open at the beginning.
                                seekToBeginningOnReady = false
                                exo.seekTo(0)
                            }
                            val d = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: _state.value.durationMs
                            _state.update {
                                it.copy(
                                    buffering = false,
                                    tuning = false,
                                    loading = false,
                                    error = null,
                                    durationMs = d,
                                    playing = exo.isPlaying,
                                )
                            }
                        }
                        Player.STATE_ENDED -> {
                            _state.update { it.copy(buffering = false, playing = false) }
                            saveProgressNow(forceCompleted = true)
                        }
                        Player.STATE_IDLE -> _state.update { it.copy(buffering = false) }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { it.copy(playing = isPlaying) }
                    if (!isPlaying) saveProgressNow()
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

    private var markers: List<MarkerDto> = emptyList()
    private val suppressedUntil = mutableMapOf<Int, Long>()
    private var skipNoticeJob: Job? = null
    private var monitorJob: Job? = null
    private var loadJob: Job? = null
    private var lastSavedPosition = -10_000L
    private var startPositionMs = 0L
    private var seekToBeginningOnReady = false
    private var comskipWatchJob: Job? = null

    init {
        _state.update { it.copy(autoSkip = settings.settings.value.autoSkipCommercials) }
        startPlayback()
    }

    private fun playbackErrorMessage(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The recording file couldn't be loaded from the server (it may still be finalizing)."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Network problem while loading this recording."
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> if (DeviceMode.isTv) "This recording uses a format this TV can't decode." else "This recording uses a format this device can't decode."
        else -> "Playback failed${error.cause?.message?.let { ": $it" } ?: ""}"
    }

    private fun comskipActive(rec: RecordingDto): Boolean {
        val cs = rec.comskip ?: return false
        return cs.phase == "queued" || cs.phase == "running" || cs.status == "queued" || cs.status == "running"
    }

    private fun startComskipWatch(rec: RecordingDto) {
        comskipWatchJob?.cancel()
        if (!comskipActive(rec)) return
        comskipWatchJob = viewModelScope.launch {
            while (isActive) {
                delay(2_000)
                val fresh = try {
                    api.recording(sub, recordingId)
                } catch (_: Exception) {
                    continue
                }
                markers = fresh.comskip?.markers.orEmpty().sortedBy { it.startMs }
                _state.update { it.copy(recording = fresh) }
                if (!comskipActive(fresh)) {
                    val cs = fresh.comskip
                    val msg = when {
                        cs?.markers?.isNotEmpty() == true -> "Commercial markers ready"
                        cs?.effectivePhase == "error" -> "Comskip failed"
                        else -> null
                    }
                    if (msg != null) _state.update { it.copy(message = msg) }
                    break
                }
            }
        }
    }

    private fun startPlayback() {
        loadJob?.cancel()
        monitorJob?.cancel()
        comskipWatchJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, tuning = true, error = null, buffering = true) }
            player.stop()
            player.clearMediaItems()
            val rec = try {
                api.recording(sub, recordingId)
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, tuning = false, buffering = false, error = e.userMessage()) }
                return@launch
            }
            markers = rec.comskip?.markers.orEmpty().sortedBy { it.startMs }
            val inProgress = rec.isInProgress
            seekToBeginningOnReady = inProgress
            startPositionMs = when {
                inProgress -> 0L
                restart -> 0L
                else -> rec.resumePositionMs() ?: 0L
            }
            _state.update {
                it.copy(
                    recording = rec,
                    durationMs = rec.progress?.durationMs?.takeIf { d -> d > 0 } ?: rec.durationMs(),
                    positionMs = startPositionMs,
                )
            }
            startComskipWatch(rec)
            try {
                val play = api.playRecording(sub, recordingId)
                val item = MediaItem.Builder()
                    .setUri(play.url)
                    .setMediaId(recordingId.toString())
                    .build()
                player.setMediaItem(item)
                if (startPositionMs > 0) player.seekTo(startPositionMs)
                player.prepare()
                player.playWhenReady = true
                startMonitor()
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, tuning = false, buffering = false, error = e.userMessage()) }
            }
        }
    }

    fun retry() {
        startPlayback()
    }

    private fun applyPendingStartSeek() {
        // Kept for clarity: initial seek is handled in the STATE_READY listener
        // for live event playlists and before prepare for stored files.
    }

    private fun startMonitor() {
        monitorJob?.cancel()
        monitorJob = viewModelScope.launch {
            while (isActive) {
                delay(200)
                val rec = _state.value.recording ?: continue
                val pos = player.currentPosition.coerceAtLeast(0)
                val reportedDuration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: _state.value.durationMs
                val now = nowMs()
                var skipped: MarkerDto? = null
                if (_state.value.autoSkip && !rec.isInProgress) {
                    val decision = findCommercialSkip(pos, reportedDuration, markers, suppressedUntil, now)
                    if (decision != null) {
                        val (idx, target) = decision
                        val m = markers[idx]
                        player.seekTo(target)
                        skipped = m
                        skipNoticeJob?.cancel()
                        skipNoticeJob = viewModelScope.launch {
                            delay(6000)
                            _state.update { st -> if (st.activeSkip == m) st.copy(activeSkip = null) else st }
                        }
                        _state.update { st ->
                            st.copy(
                                activeSkip = m,
                                skipCount = st.skipCount + 1,
                                positionMs = target,
                                message = null,
                            )
                        }
                    }
                }
                if (skipped == null) {
                    _state.update { st ->
                        if (st.positionMs != pos || st.durationMs != reportedDuration) st.copy(positionMs = pos, durationMs = reportedDuration) else st
                    }
                }
                if (!rec.isInProgress && player.isPlaying && kotlin.math.abs(pos - lastSavedPosition) >= 5000) {
                    saveProgressNow(positionOverride = pos, durationOverride = reportedDuration)
                }
            }
        }
    }

    fun undoLastSkip() {
        val rec = _state.value.recording ?: return
        val marker = _state.value.activeSkip ?: return
        val idx = markers.indexOfFirst { it.startMs == marker.startMs && it.endMs == marker.endMs }
        if (idx >= 0) suppressedUntil[idx] = nowMs() + 120_000
        val target = (marker.startMs + 100).coerceAtLeast(0)
        player.seekTo(target)
        skipNoticeJob?.cancel()
        _state.update { it.copy(activeSkip = null, positionMs = target, message = "Undid skip · auto-skip paused for this break") }
    }

    fun toggleAutoSkip() {
        val next = !_state.value.autoSkip
        settings.setAutoSkip(next)
        _state.update { it.copy(autoSkip = next, message = if (next) "Auto-skip on" else "Auto-skip off") }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
            saveProgressNow()
        } else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
    }

    fun seekBy(deltaMs: Long) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: _state.value.durationMs
        val cur = player.currentPosition
        var target = (cur + deltaMs).coerceAtLeast(0)
        if (dur > 0) target = target.coerceAtMost(dur - 500).coerceAtLeast(0)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target, message = null) }
    }

    fun seekTo(targetMs: Long) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: _state.value.durationMs
        var target = targetMs.coerceAtLeast(0)
        if (dur > 0) target = target.coerceAtMost(dur - 500).coerceAtLeast(0)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target, message = null) }
    }

    private fun saveProgressNow(forceCompleted: Boolean = false, positionOverride: Long? = null, durationOverride: Long? = null) {
        val rec = _state.value.recording ?: return
        if (rec.isInProgress) return
        val pos = positionOverride ?: player.currentPosition.coerceAtLeast(0)
        val dur = durationOverride ?: player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: _state.value.durationMs
        if (dur <= 0) return
        lastSavedPosition = pos
        val completed = forceCompleted || pos >= dur - 20_000 || pos * 100 >= dur * 95
        val subSnapshot = sub
        container.appScope.launch {
            runCatching { api.setProgress(subSnapshot, recordingId, pos, dur, completed) }
        }
    }

    fun currentPositionForExit(): Long = player.currentPosition.coerceAtLeast(0)

    private var released = false

    /** Explicit teardown used when the player composable leaves composition. */
    fun release() {
        if (released) return
        released = true
        saveProgressNow(positionOverride = currentPositionForExit())
        monitorJob?.cancel()
        skipNoticeJob?.cancel()
        loadJob?.cancel()
        comskipWatchJob?.cancel()
        viewModelScope.cancel()
        player.release()
    }

    override fun onCleared() {
        super.onCleared()
        release()
    }
}
