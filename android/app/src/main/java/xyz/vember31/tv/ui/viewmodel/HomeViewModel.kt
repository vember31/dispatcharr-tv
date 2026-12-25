package xyz.vember31.tv.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.ApiClient
import xyz.vember31.tv.data.ChannelDto
import xyz.vember31.tv.data.HomeResponse
import xyz.vember31.tv.data.userMessage

data class HomeUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val data: HomeResponse? = null,
)

class HomeViewModel(private val api: ApiClient, private val sub: String) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun load(silent: Boolean = false) {
        if (job?.isActive == true) return
        val current = _state.value
        if (!silent || current.data == null) {
            _state.value = current.copy(loading = current.data == null, error = null)
        }
        job = viewModelScope.launch {
            try {
                val data = api.home(sub)
                _state.value = HomeUiState(loading = false, error = null, data = data)
            } catch (e: Exception) {
                val existing = _state.value.data
                _state.value = HomeUiState(loading = false, error = if (existing == null) e.userMessage() else null, data = existing)
            }
        }
    }

    suspend fun toggleFavorite(channel: ChannelDto): Result<Unit> = runCatching {
        api.setChannelPref(sub, channel.id, favorite = !channel.favorite)
        load(silent = true)
        // Give the refresh a moment to update the list so the star reflects immediately.
        val deadline = System.currentTimeMillis() + 1500
        while (System.currentTimeMillis() < deadline) {
            val updated = _state.value.data?.live?.firstOrNull { it.id == channel.id }
            if (updated == null || updated.favorite != channel.favorite) break
            kotlinx.coroutines.delay(80)
        }
    }
}
