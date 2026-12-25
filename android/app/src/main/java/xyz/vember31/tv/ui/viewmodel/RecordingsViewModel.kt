package xyz.vember31.tv.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.ApiClient
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.RecordingsResponse
import xyz.vember31.tv.data.userMessage

data class RecordingsUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val data: RecordingsResponse? = null,
)

class RecordingsViewModel(private val api: ApiClient, private val sub: String) : ViewModel() {
    private val _state = MutableStateFlow(RecordingsUiState())
    val state: StateFlow<RecordingsUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun load(silent: Boolean = false) {
        if (job?.isActive == true) return
        val current = _state.value
        if (!silent || current.data == null) {
            _state.value = current.copy(loading = current.data == null, error = null)
        }
        job = viewModelScope.launch { fetchIntoState(silent) }
    }

    private suspend fun fetchIntoState(silent: Boolean) {
        try {
            val data = api.recordings(sub)
            _state.value = RecordingsUiState(loading = false, error = null, data = data)
        } catch (e: Exception) {
            val existing = _state.value.data
            _state.value = RecordingsUiState(
                loading = false,
                error = if (existing == null || !silent) e.userMessage() else null,
                data = existing,
            )
        }
    }

    private suspend fun refreshNow() {
        try {
            val data = api.recordings(sub)
            _state.value = RecordingsUiState(loading = false, error = null, data = data)
        } catch (_: Exception) {
        }
    }

    fun recordingById(id: Int): RecordingDto? {
        val data = _state.value.data ?: return null
        return (data.inProgress + data.upcoming + data.completed).firstOrNull { it.id == id }
    }

    suspend fun deleteRecording(id: Int): Result<Unit> = runCatching {
        api.deleteRecording(sub, id)
        refreshNow()
    }

    suspend fun stopRecording(id: Int): Result<Unit> = runCatching {
        api.stopRecording(sub, id)
        refreshNow()
    }

    suspend fun extendRecording(id: Int, minutes: Int): Result<Unit> = runCatching {
        api.extendRecording(sub, id, minutes)
        refreshNow()
    }

    suspend fun runComskip(id: Int): Result<Unit> = runCatching {
        api.runComskip(sub, id)
        refreshNow()
    }

    suspend fun deleteSeriesRule(key: String): Result<Unit> = runCatching {
        api.deleteSeriesRule(sub, key)
        refreshNow()
    }

    suspend fun refreshAfterPlayer(): Result<Unit> = runCatching { refreshNow() }
}
