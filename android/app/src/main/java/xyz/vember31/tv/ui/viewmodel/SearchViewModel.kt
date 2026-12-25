package xyz.vember31.tv.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.ApiClient
import xyz.vember31.tv.data.CreateRecordingRequest
import xyz.vember31.tv.data.ProgramDto
import xyz.vember31.tv.data.SearchResponse
import xyz.vember31.tv.data.SeriesRuleRequest
import xyz.vember31.tv.data.toInput
import xyz.vember31.tv.data.userMessage

data class SearchUiState(
    val query: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val results: SearchResponse? = null,
)

class SearchViewModel(private val api: ApiClient, private val sub: String) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var searchJob: Job? = null

    fun onQueryChange(query: String, immediate: Boolean = false) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _state.value = SearchUiState(query = query, results = null)
            return
        }
        _state.value = _state.value.copy(query = query, loading = true, error = null)
        searchJob = viewModelScope.launch {
            if (!immediate) delay(350)
            runSearch(query)
        }
    }

    fun submit(query: String) = onQueryChange(query.trim(), immediate = true)

    fun clear() {
        searchJob?.cancel()
        _state.value = SearchUiState()
    }

    fun refresh() {
        val q = _state.value.query
        if (q.isNotBlank()) onQueryChange(q, immediate = true)
    }

    private suspend fun runSearch(query: String) {
        try {
            val results = api.search(sub, query)
            if (_state.value.query == query) {
                _state.value = SearchUiState(query = query, loading = false, error = null, results = results)
            }
        } catch (e: Exception) {
            if (_state.value.query == query) {
                _state.value = _state.value.copy(loading = false, error = e.userMessage())
            }
        }
    }

    suspend fun recordOne(channelId: Int, program: ProgramDto): Result<Unit> = runCatching {
        api.createRecording(sub, CreateRecordingRequest(channelId = channelId, program = program.toInput()))
        refresh()
    }

    suspend fun recordSeries(program: ProgramDto, mode: String, sourceId: Int?): Result<Unit> = runCatching {
        api.createSeriesRule(
            sub,
            SeriesRuleRequest(
                tvgId = program.tvgId,
                title = program.title,
                mode = mode,
                titleMode = "exact",
                epgSourceId = program.epgSourceId ?: sourceId,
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
}
