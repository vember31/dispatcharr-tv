package xyz.vember31.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.vember31.tv.AppScreen
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.DeviceLoginPurpose
import xyz.vember31.tv.TvApplication
import xyz.vember31.tv.ui.screens.DeviceLoginScreen
import xyz.vember31.tv.ui.screens.MainShell
import xyz.vember31.tv.ui.screens.OnboardingScreen
import xyz.vember31.tv.ui.screens.ProfilePickerScreen
import xyz.vember31.tv.ui.theme.TvColors

@Composable
fun TvApp() {
    val app = LocalContext.current.applicationContext as TvApplication
    val appVm: AppViewModel = tvViewModel { AppViewModel(app) }
    val screen by appVm.screen.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current
    val ui = remember(
        configuration.screenWidthDp,
        configuration.screenHeightDp,
        configuration.orientation,
    ) {
        DeviceUi(
            isTv = DeviceMode.isTv,
            screenWidthDp = configuration.screenWidthDp,
            screenHeightDp = configuration.screenHeightDp,
        )
    }

    CompositionLocalProvider(LocalDeviceUi provides ui) {
        Crossfade(targetState = screen, label = "appScreen") { target ->
            when (target) {
                AppScreen.Loading -> Box(
                    modifier = Modifier.fillMaxSize().background(TvColors.Background),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = TvColors.Primary)
                }
                AppScreen.Onboarding -> OnboardingScreen(appVm)
                is AppScreen.DeviceLogin -> DeviceLoginScreen(
                    appVm = appVm,
                    purpose = target.purpose,
                    onDone = appVm::onDeviceLoginCompleted,
                    onCancel = appVm::cancelDeviceLogin,
                    onChangeServer = if (target.purpose == DeviceLoginPurpose.Initial) appVm::goToOnboarding else null,
                )
                AppScreen.Picker -> ProfilePickerScreen(appVm)
                AppScreen.Main -> MainShell(
                    appVm = appVm,
                    onSwitchProfile = appVm::switchProfile,
                    onSignOut = appVm::signOutActive,
                )
            }
        }
    }
}
