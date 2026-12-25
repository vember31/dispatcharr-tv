package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.data.ConfigDto
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.SectionHeader
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.components.TvConfirmDialog
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.data.BuildConfigDefaults

@Composable
fun SettingsScreen(
    appVm: AppViewModel,
    profile: StoredProfile,
    focusSignal: Int,
    onSwitchProfile: () -> Unit,
    onSignOut: () -> Unit,
) {
    val settings by appVm.container.settings.settings.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf(false) }
    val firstFocus = remember { FocusRequester() }
    val config by produceState<ConfigDto?>(initialValue = null, profile.sub, focusSignal) {
        value = runCatching { appVm.container.api.config(profile.sub) }.getOrNull()
    }

    LaunchedEffect(focusSignal) {
        delay(130)
        firstFocus.focusWhenReady()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Column {
                    Text("Settings", style = MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
                    Text("Playback, profiles and this TV server", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
                    Spacer(Modifier.height(10.dp))
                }
            }

            item(key = "profile") {
                SettingsCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val accent = TvColors.AccentPalette[profile.colorIndex % TvColors.AccentPalette.size]
                        Box(
                            modifier = Modifier
                                .size(74.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.65f)))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                profile.initials,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF070A12),
                            )
                        }
                        Spacer(Modifier.width(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(profile.displayName, style = MaterialTheme.typography.headlineSmall, color = TvColors.TextPrimary)
                                if (profile.isAdmin) {
                                    Spacer(Modifier.width(10.dp))
                                    Tag("Admin", color = accent)
                                }
                            }
                            Text(
                                profile.email.ifBlank { profile.username }.ifBlank { profile.sub },
                                style = MaterialTheme.typography.bodyMedium,
                                color = TvColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "Signed in with Pocket ID · ${profile.groups.size} group${if (profile.groups.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TvColors.TextMuted,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvButton("Switch profile", onSwitchProfile, icon = Icons.Rounded.SwapHoriz, style = TvButtonStyle.Secondary)
                        TvButton("Add profile", { appVm.addProfile() }, icon = Icons.Rounded.PersonAdd, style = TvButtonStyle.Secondary)
                        TvButton("Sign out", { confirmSignOut = true }, icon = Icons.Rounded.Logout, style = TvButtonStyle.Danger)
                    }
                }
            }

            item(key = "playback-header") {
                SectionHeader("Playback & DVR", subtitle = "Saved on this TV")
            }
            item(key = "auto-skip") {
                SettingToggleRow(
                    title = "Skip commercials automatically",
                    subtitle = "Uses comskip EDL markers from Dispatcharr (mark mode). Turning this off plays every break.",
                    checked = settings.autoSkipCommercials,
                    onToggle = { appVm.container.settings.setAutoSkip(!settings.autoSkipCommercials) },
                    focusRequester = firstFocus,
                )
            }
            item(key = "skip-notice") {
                SettingToggleRow(
                    title = "Show skip notice",
                    subtitle = "Briefly shows “Commercials skipped” with a Back-to-undo hint.",
                    checked = settings.showSkipNotice,
                    onToggle = { appVm.container.settings.setShowSkipNotice(!settings.showSkipNotice) },
                )
            }
            item(key = "live-format") {
                SettingsCard {
                    Text("Live TV stream format", style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary)
                    Text(
                        "HLS is recommended: fast startup and smooth seeking. MPEG-TS is available if a channel misbehaves.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OptionChip("HLS (recommended)", settings.liveFormat == "hls") {
                            appVm.container.settings.setLiveFormat("hls")
                        }
                        OptionChip("MPEG-TS", settings.liveFormat == "mpegts") {
                            appVm.container.settings.setLiveFormat("mpegts")
                        }
                    }
                }
            }
            item(key = "output-profile") {
                SettingsCard {
                    Text("Live output profile", style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary)
                    Text(
                        "Optional Dispatcharr output profile for live channels (for example AC3 → AAC). Source is the highest quality and uses no transcoding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OptionChip("Source (auto)", settings.outputProfileId == null) {
                            appVm.container.settings.setOutputProfileId(null)
                        }
                        (config?.outputProfiles ?: emptyList()).forEach { prof ->
                            OptionChip(prof.name, settings.outputProfileId == prof.id) {
                                appVm.container.settings.setOutputProfileId(prof.id)
                            }
                        }
                    }
                    if (config == null) {
                        Spacer(Modifier.height(8.dp))
                        Text("Couldn't load output profiles from the server right now.", style = MaterialTheme.typography.bodySmall, color = TvColors.TextMuted)
                    }
                }
            }

            item(key = "server-header") {
                SectionHeader("Server & about")
            }
            item(key = "server") {
                SettingsCard {
                    InfoRow("TV server", settings.serverUrl)
                    Spacer(Modifier.height(8.dp))
                    InfoRow("Device ID", settings.deviceId)
                    Spacer(Modifier.height(8.dp))
                    InfoRow("App version", "${BuildConfigDefaults.appVersion} · BFF ${config?.serverVersion ?: "unknown"}")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Dispatcharr stays private inside your cluster. This app only talks to the TV server; your Pocket ID refresh tokens stay encrypted on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextMuted,
                    )
                }
            }
        }
    }

    if (confirmSignOut) {
        TvConfirmDialog(
            title = "Sign out ${profile.displayName}?",
            message = "This removes ${profile.displayName}'s profile and encrypted tokens from this TV. Their favorites and DVR history on the server are kept. You can sign in again with Pocket ID at any time.",
            confirmLabel = "Sign out",
            onDismiss = { confirmSignOut = false },
            onConfirm = {
                confirmSignOut = false
                onSignOut()
            },
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(TvColors.Surface.copy(alpha = 0.86f))
            .border(1.dp, TvColors.OutlineSoft, RoundedCornerShape(22.dp))
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        content()
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    FocusableCard(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.02f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
    ) { _ ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary)
                Spacer(Modifier.height(3.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TvColors.TextSecondary)
            }
            Spacer(Modifier.width(20.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (checked) TvColors.Primary else TvColors.SurfaceHigh)
                    .border(1.dp, if (checked) TvColors.PrimaryBright else TvColors.Outline, RoundedCornerShape(999.dp))
                    .padding(horizontal = 20.dp, vertical = 9.dp),
            ) {
                Text(
                    if (checked) "On" else "Off",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (checked) Color(0xFF05101F) else TvColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FocusableCard(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        focusedScale = 1.06f,
        background = if (selected) TvColors.Primary else TvColors.SurfaceElevated,
        borderColor = if (selected) TvColors.Primary else TvColors.Outline,
        focusRingColor = TvColors.PrimaryBright,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
    ) { focused ->
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                selected -> Color(0xFF05101F)
                focused -> Color.White
                else -> TvColors.TextPrimary
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = TvColors.TextMuted, modifier = Modifier.width(150.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

