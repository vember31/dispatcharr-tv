package xyz.vember31.tv.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.ApiClient
import xyz.vember31.tv.data.CreateRecordingRequest
import xyz.vember31.tv.data.GuideChannelDto
import xyz.vember31.tv.data.ProgramDto
import xyz.vember31.tv.data.SeriesRuleRequest
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.toInput
import xyz.vember31.tv.data.userMessage
import java.util.concurrent.atomic.AtomicInteger

data class GuideUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val startMs: Long = 0,
    val endMs: Long = 0,
    val channels: List<GuideChannelDto> = emptyList(),
    val programsByChannel: Map<Int, List<ProgramDto>> = emptyMap(),
)

class GuideViewModel(private val api: ApiClient, private val sub: String) : ViewModel() {
    private val _state = MutableStateFlow(GuideUiState())
    val state: StateFlow<GuideUiState> = _state.asStateFlow()
    private var job: Job? = null
    private val requestEpoch = AtomicInteger(0)

    init {
        loadWindow(defaultStart(nowMs()), initial = true)
    }

    fun loadWindow(startMs: Long, initial: Boolean = false) {
        val endMs = startMs + WINDOW_MS
        val epoch = requestEpoch.incrementAndGet()
        job?.cancel()
        val current = _state.value
        _state.value = current.copy(
            loading = true,
            error = null,
            startMs = startMs,
            endMs = endMs,
            programsByChannel = emptyMap(),
        )
        job = viewModelScope.launch {
            try {
                val resp = api.guide(sub, startMs, endMs)
                if (epoch != requestEpoch.get()) return@launch
                val grouped = resp.programs
                    .filter { it.channelId != null }
                    .groupBy { it.channelId!! }
                    .mapValues { (_, list) -> list.sortedBy { it.startMs() } }
                _state.value = GuideUiState(
                    loading = false,
                    error = null,
                    startMs = startMs,
                    endMs = endMs,
                    channels = resp.channels,
                    programsByChannel = grouped,
                )
            } catch (e: Exception) {
                if (epoch != requestEpoch.get()) return@launch
                _state.value = _state.value.copy(loading = false, error = e.userMessage())
            }
        }
    }

    fun shiftWindow(hours: Int) {
        val now = nowMs()
        val currentStart = _state.value.startMs.takeIf { it > 0 } ?: defaultStart(now)
        var target = currentStart + hours * 60 * 60 * 1000L
        val minStart = defaultStart(now) - 6 * 60 * 60 * 1000L
        val maxStart = (now + 6 * 24 * 60 * 60 * 1000L)
        target = target.coerceIn(minStart, maxStart)
        loadWindow(target)
    }

    fun goToNow() = loadWindow(defaultStart(nowMs()))

    fun refresh(silent: Boolean = true) {
        val start = _state.value.startMs.takeIf { it > 0 } ?: defaultStart(nowMs())
        val endMs = start + WINDOW_MS
        val epoch = requestEpoch.incrementAndGet()
        job?.cancel()
        job = viewModelScope.launch {
            try {
                val resp = api.guide(sub, start, endMs)
                if (epoch != requestEpoch.get()) return@launch
                val grouped = resp.programs
                    .filter { it.channelId != null }
                    .groupBy { it.channelId!! }
                    .mapValues { (_, list) -> list.sortedBy { it.startMs() } }
                _state.value = GuideUiState(
                    loading = false,
                    error = null,
                    startMs = start,
                    endMs = endMs,
                    channels = resp.channels,
                    programsByChannel = grouped,
                )
            } catch (e: Exception) {
                if (epoch != requestEpoch.get()) return@launch
                if (!silent || _state.value.programsByChannel.isEmpty()) {
                    _state.value = _state.value.copy(loading = false, error = e.userMessage())
                }
            }
        }
    }

    suspend fun recordOne(channelId: Int, program: ProgramDto): Result<Unit> = runCatching {
        api.createRecording(sub, CreateRecordingRequest(channelId = channelId, program = program.toInput()))
        refresh()
    }

    suspend fun recordSeries(program: ProgramDto, mode: String, fallbackSourceId: Int?): Result<Unit> = runCatching {
        api.createSeriesRule(
            sub,
            SeriesRuleRequest(
                tvgId = program.tvgId,
                title = program.title,
                mode = mode,
                titleMode = "exact",
                epgSourceId = program.epgSourceId ?: fallbackSourceId,
            ),
        )
        refresh()
    }

    suspend fun deleteRecording(id: Int): Result<Unit> = runCatching {
        api.deleteRecording(sub, id)
        refresh()
    }

    suspend fun deleteSeriesRule(key: String): Result<Unit> = runCatching {
        api.deleteSeriesRule(sub, key)
        refresh()
    }

    companion object {
        const val WINDOW_MS = 6 * 60 * 60 * 1000L
        const val HALF_HOUR_MS = 30 * 60 * 1000L
        /** Start of the current half-hour: the live half hour is at the left, followed by upcoming hours. */
        fun defaultStart(now: Long): Long = (now / HALF_HOUR_MS) * HALF_HOUR_MS
    }
}
