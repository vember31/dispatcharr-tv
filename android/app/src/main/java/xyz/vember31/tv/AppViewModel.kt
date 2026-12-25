package xyz.vember31.tv

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.AppContainer
import xyz.vember31.tv.data.StoredProfile

enum class DeviceLoginPurpose { Initial, AddProfile, Reauth }

sealed interface AppScreen {
    data object Loading : AppScreen
    data object Onboarding : AppScreen
    data class DeviceLogin(val purpose: DeviceLoginPurpose) : AppScreen
    data object Picker : AppScreen
    data object Main : AppScreen
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    val container: AppContainer = (application as TvApplication).container
    private val session = container.session

    private val _screen = MutableStateFlow<AppScreen>(AppScreen.Loading)
    val screen: StateFlow<AppScreen> = _screen.asStateFlow()

    init {
        val st = session.state.value
        _screen.value = when {
            st.profiles.isEmpty() -> AppScreen.Onboarding
            st.activeSub != null -> AppScreen.Main
            else -> AppScreen.Picker
        }
    }

    fun startInitialLogin() {
        _screen.value = AppScreen.DeviceLogin(DeviceLoginPurpose.Initial)
    }

    fun addProfile() {
        _screen.value = AppScreen.DeviceLogin(DeviceLoginPurpose.AddProfile)
    }

    fun cancelDeviceLogin() {
        val st = session.state.value
        _screen.value = when {
            st.profiles.isEmpty() -> AppScreen.Onboarding
            st.activeSub != null -> AppScreen.Main
            else -> AppScreen.Picker
        }
    }

    fun onDeviceLoginCompleted(profile: StoredProfile) {
        viewModelScope.launch {
            session.setActive(profile.sub)
            _screen.value = AppScreen.Main
        }
    }

    fun selectProfile(sub: String) {
        val profile = session.profile(sub)
        if (profile == null || profile.needsLogin) {
            if (profile != null) {
                viewModelScope.launch { session.removeProfile(sub) }
            }
            _screen.value = AppScreen.DeviceLogin(DeviceLoginPurpose.Reauth)
            return
        }
        viewModelScope.launch {
            session.setActive(sub)
            _screen.value = AppScreen.Main
        }
    }

    fun switchProfile() {
        viewModelScope.launch {
            session.setActive(null)
            _screen.value = AppScreen.Picker
        }
    }

    fun signOutActive() {
        val active = session.activeProfile()?.sub
        viewModelScope.launch {
            if (active != null) session.removeProfile(active)
            session.setActive(null)
            val st = session.state.value
            _screen.value = if (st.profiles.isEmpty()) AppScreen.Onboarding else AppScreen.Picker
        }
    }

    fun signOutProfile(sub: String) {
        viewModelScope.launch {
            session.removeProfile(sub)
            if (session.state.value.profiles.isEmpty()) _screen.value = AppScreen.Onboarding
        }
    }

    fun updateServerUrl(url: String) {
        container.settings.setServerUrl(url)
    }

    fun goToOnboarding() {
        _screen.value = AppScreen.Onboarding
    }
}
