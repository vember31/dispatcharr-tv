package xyz.vember31.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.player.LivePlayerScreen
import xyz.vember31.tv.ui.player.RecordingPlayerScreen
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.tvViewModel
import xyz.vember31.tv.ui.viewmodel.GuideViewModel
import xyz.vember31.tv.ui.viewmodel.HomeViewModel
import xyz.vember31.tv.ui.viewmodel.RecordingsViewModel
import xyz.vember31.tv.ui.viewmodel.SearchViewModel

private enum class MainTab(val label: String, val icon: ImageVector, val mobileLabel: String = label) {
    Home("Home", Icons.Rounded.Home),
    Guide("Guide", Icons.Rounded.LiveTv),
    Recordings("Recordings", Icons.Rounded.VideoLibrary, mobileLabel = "DVR"),
    Search("Search", Icons.Rounded.Search),
    Settings("Settings", Icons.Rounded.Settings),
}

private sealed interface PlayerRequest {
    data class Live(val channelId: Int) : PlayerRequest
    data class Recording(val recordingId: Int, val restart: Boolean) : PlayerRequest
}

@Composable
fun MainShell(appVm: AppViewModel, onSwitchProfile: () -> Unit, onSignOut: () -> Unit) {
    val container = appVm.container
    val sessionState by container.session.state.collectAsStateWithLifecycle()
    val active = sessionState.profiles.firstOrNull { it.sub == sessionState.activeSub }
    if (active == null) {
        Box(modifier = Modifier.fillMaxSize().background(TvColors.Background), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = TvColors.Primary)
        }
        return
    }
    val sub = active.sub
    val homeVm: HomeViewModel = tvViewModel(key = "home-$sub") { HomeViewModel(container.api, sub) }
    val guideVm: GuideViewModel = tvViewModel(key = "guide-$sub") { GuideViewModel(container.api, sub) }
    val recordingsVm: RecordingsViewModel = tvViewModel(key = "recordings-$sub") { RecordingsViewModel(container.api, sub) }
    val searchVm: SearchViewModel = tvViewModel(key = "search-$sub") { SearchViewModel(container.api, sub) }

    var tab by rememberSaveable { mutableStateOf(MainTab.Home) }
    var detailId by remember { mutableStateOf<Int?>(null) }
    var player by remember { mutableStateOf<PlayerRequest?>(null) }
    var focusSignal by remember { mutableIntStateOf(0) }
    val ui = LocalDeviceUi.current

    fun switchTab(target: MainTab) {
        if (target != tab) {
            tab = target
            focusSignal++
        }
    }

    val saveableStateHolder = rememberSaveableStateHolder()

    BackHandler(enabled = ui.isTouch && player == null && detailId == null && tab != MainTab.Home) {
        switchTab(MainTab.Home)
    }

    Box(modifier = Modifier.fillMaxSize().background(TvColors.BackgroundGradient)) {
        val currentPlayer = player
        val selectedDetail = detailId
        when {
            // Only one surface is composed at a time so focus can never escape
            // from a full-screen player/detail overlay into hidden UI behind it,
            // and playback does not keep the guide/shelves recomposing.
            currentPlayer != null -> key(currentPlayer) {
                when (currentPlayer) {
                    is PlayerRequest.Live -> LivePlayerScreen(
                        appVm = appVm,
                        channelId = currentPlayer.channelId,
                        onExit = {
                            player = null
                            focusSignal++
                        },
                    )
                    is PlayerRequest.Recording -> RecordingPlayerScreen(
                        appVm = appVm,
                        recordingId = currentPlayer.recordingId,
                        restart = currentPlayer.restart,
                        onExit = {
                            player = null
                            focusSignal++
                            recordingsVm.load(silent = true)
                        },
                    )
                }
            }
            selectedDetail != null -> RecordingDetailOverlay(
                vm = recordingsVm,
                profile = active,
                recordingId = selectedDetail,
                onClose = {
                    detailId = null
                    focusSignal++
                },
                onPlay = { recId, restart ->
                    detailId = null
                    player = PlayerRequest.Recording(recId, restart)
                },
            )
            else -> saveableStateHolder.SaveableStateProvider("main") {
                val content: @Composable () -> Unit = {
                    MainTabContent(
                        tab = tab,
                        appVm = appVm,
                        profile = active,
                        focusSignal = focusSignal,
                        homeVm = homeVm,
                        guideVm = guideVm,
                        recordingsVm = recordingsVm,
                        searchVm = searchVm,
                        onOpenLive = { player = PlayerRequest.Live(it) },
                        onOpenRecording = { id -> player = PlayerRequest.Recording(id, false) },
                        onOpenRecordingDetail = { detailId = it },
                        onOpenGuide = { switchTab(MainTab.Guide) },
                        onOpenRecordings = { switchTab(MainTab.Recordings) },
                        onOpenDetail = { detailId = it },
                        onSwitchProfile = onSwitchProfile,
                        onSignOut = onSignOut,
                    )
                }
                if (ui.isTv) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        NavRail(
                            selected = tab,
                            profile = active,
                            onSelect = ::switchTab,
                            onProfileClick = onSwitchProfile,
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            content()
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize().adaptiveSafeArea()) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            content()
                        }
                        MobileNavBar(selected = tab, onSelect = ::switchTab)
                    }
                }
            }
        }
    }
}

@Composable
private fun MainTabContent(
    tab: MainTab,
    appVm: AppViewModel,
    profile: StoredProfile,
    focusSignal: Int,
    homeVm: HomeViewModel,
    guideVm: GuideViewModel,
    recordingsVm: RecordingsViewModel,
    searchVm: SearchViewModel,
    onOpenLive: (Int) -> Unit,
    onOpenRecording: (Int) -> Unit,
    onOpenRecordingDetail: (Int) -> Unit,
    onOpenGuide: () -> Unit,
    onOpenDetail: (Int) -> Unit,
    onSwitchProfile: () -> Unit,
    onSignOut: () -> Unit,
    onOpenRecordings: () -> Unit,
) {
    when (tab) {
        MainTab.Home -> HomeScreen(
            vm = homeVm,
            profile = profile,
            focusSignal = focusSignal,
            onOpenLive = onOpenLive,
            onOpenRecording = onOpenRecording,
            onOpenRecordingDetail = onOpenRecordingDetail,
            onOpenGuide = onOpenGuide,
            onOpenRecordings = onOpenRecordings,
            onSwitchProfile = onSwitchProfile,
        )
        MainTab.Guide -> GuideScreen(
            vm = guideVm,
            profile = profile,
            focusSignal = focusSignal,
            onOpenLive = onOpenLive,
        )
        MainTab.Recordings -> RecordingsScreen(
            vm = recordingsVm,
            profile = profile,
            focusSignal = focusSignal,
            onOpenDetail = onOpenDetail,
        )
        MainTab.Search -> SearchScreen(
            vm = searchVm,
            focusSignal = focusSignal,
            onOpenLive = onOpenLive,
            onOpenDetail = onOpenDetail,
        )
        MainTab.Settings -> SettingsScreen(
            appVm = appVm,
            profile = profile,
            focusSignal = focusSignal,
            onSwitchProfile = onSwitchProfile,
            onSignOut = onSignOut,
        )
    }
}

@Composable
private fun MobileNavBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(Color(0xFF070B14).copy(alpha = 0.96f))
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MainTab.entries.forEach { t ->
            val isSelected = t == selected
            FocusableCard(
                onClick = { onSelect(t) },
                modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 2.dp, vertical = 6.dp),
                shape = RoundedCornerShape(14.dp),
                focusedScale = 1f,
                background = if (isSelected) TvColors.Primary.copy(alpha = 0.14f) else Color.Transparent,
                borderColor = if (isSelected) TvColors.Primary.copy(alpha = 0.30f) else Color.Transparent,
                borderWidth = if (isSelected) 1.dp else 0.dp,
                contentPadding = PaddingValues(0.dp),
            ) { _ ->
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        t.icon,
                        contentDescription = t.label,
                        tint = if (isSelected) TvColors.PrimaryBright else TvColors.TextSecondary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        t.mobileLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                        color = if (isSelected) TvColors.PrimaryBright else TvColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun NavRail(
    selected: MainTab,
    profile: StoredProfile,
    onSelect: (MainTab) -> Unit,
    onProfileClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(88.dp)
            .fillMaxHeight()
            .background(Color(0xFF070B14).copy(alpha = 0.92f))
            .padding(top = 14.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(TvColors.Primary, TvColors.PrimaryDeep))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.LiveTv, contentDescription = "Dispatch TV", tint = Color(0xFF05101F), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(14.dp))
        MainTab.entries.forEach { t ->
            RailItem(tab = t, selected = t == selected, onClick = { onSelect(t) })
            Spacer(Modifier.height(2.dp))
        }
        Spacer(Modifier.weight(1f))
        val accent = TvColors.AccentPalette[profile.colorIndex % TvColors.AccentPalette.size]
        FocusableCard(
            onClick = onProfileClick,
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(18.dp),
            focusedScale = 1.09f,
            background = TvColors.SurfaceElevated,
            borderColor = accent.copy(alpha = 0.5f),
            focusRingColor = accent,
            contentPadding = PaddingValues(4.dp),
        ) { _ ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.65f)))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    profile.initials,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF070A12),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Switch",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = TvColors.TextMuted,
        )
    }
}

@Composable
private fun RailItem(tab: MainTab, selected: Boolean, onClick: () -> Unit) {
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.width(70.dp).height(60.dp),
        shape = RoundedCornerShape(18.dp),
        focusedScale = 1.08f,
        background = if (selected) TvColors.Primary.copy(alpha = 0.15f) else Color.Transparent,
        borderColor = if (selected) TvColors.Primary.copy(alpha = 0.35f) else Color.Transparent,
        borderWidth = if (selected) 1.dp else 0.dp,
        focusRingColor = TvColors.PrimaryBright,
        contentPadding = PaddingValues(0.dp),
    ) { focused ->
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                tab.icon,
                contentDescription = tab.label,
                tint = when {
                    selected -> TvColors.PrimaryBright
                    focused -> Color.White
                    else -> TvColors.TextSecondary
                },
                modifier = Modifier.size(21.dp),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                tab.label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = when {
                    selected -> TvColors.PrimaryBright
                    focused -> Color.White
                    else -> TvColors.TextSecondary
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}
