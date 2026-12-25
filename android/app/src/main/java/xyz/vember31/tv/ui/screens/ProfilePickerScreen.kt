package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.components.heroBackdropBrush

@Composable
fun ProfilePickerScreen(appVm: AppViewModel) {
    val ui = LocalDeviceUi.current
    val hPad = if (ui.isTv) 48.dp else 20.dp
    val state by appVm.container.session.state.collectAsStateWithLifecycle()
    val profiles = state.profiles
    val focusRequesters = remember(profiles.size) { List(profiles.size + 1) { FocusRequester() } }
    val initialIndex = remember(profiles) {
        val lastUsed = profiles.indices.maxByOrNull { profiles[it].lastUsedAtMs } ?: 0
        lastUsed.coerceIn(0, profiles.size.coerceAtLeast(1) - 1)
    }

    LaunchedEffect(profiles.size) {
        delay(180)
        focusRequesters.getOrNull(initialIndex)?.focusWhenReady()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TvColors.BackgroundGradient),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(heroBackdropBrush(TvColors.Primary)),
        )
        Column(modifier = Modifier.fillMaxSize().adaptiveSafeArea().padding(vertical = if (ui.isTv) 18.dp else 10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = hPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandMark(compact = true)
                Spacer(Modifier.weight(1f))
                Text(
                    "Pocket ID · ${profiles.size} ${if (profiles.size == 1) "profile" else "profiles"} on ${if (ui.isTv) "this TV" else "this device"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = TvColors.TextMuted,
                )
            }
            Spacer(Modifier.height(16.dp))
            Column(modifier = Modifier.padding(horizontal = hPad)) {
                Text("Who's watching?", style = if (ui.isCompact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Every viewer gets their own favorites, resume positions and DVR history. The DVR library itself is shared.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                )
            }
            Spacer(Modifier.height(10.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = hPad, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 14.dp else 20.dp),
            ) {
                itemsIndexed(profiles, key = { _, p -> p.sub }) { index, profile ->
                    ProfileCard(
                        profile = profile,
                        focusRequester = focusRequesters.getOrNull(index),
                        onClick = { appVm.selectProfile(profile.sub) },
                    )
                }
                item(key = "add-profile") {
                    AddProfileCard(
                        focusRequester = focusRequesters.lastOrNull(),
                        onClick = appVm::addProfile,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = hPad),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = TvColors.TextMuted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (ui.isTv) "Use the remote to pick a profile. Profiles can also be added later from Settings."
                    else "Tap a profile. Profiles can also be added later from Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextMuted,
                )
            }
        }
    }
}

@Composable
private fun ProfileCard(
    profile: StoredProfile,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val ui = LocalDeviceUi.current
    val accent = TvColors.AccentPalette[profile.colorIndex % TvColors.AccentPalette.size]
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.width(if (ui.isCompact) 176.dp else 204.dp).height(if (ui.isCompact) 236.dp else 264.dp),
        shape = RoundedCornerShape(26.dp),
        focusedScale = 1.065f,
        background = TvColors.Surface,
        borderColor = accent.copy(alpha = 0.35f),
        focusRingColor = accent,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(0.dp),
    ) { focused ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.36f), TvColors.Surface, TvColors.Surface))),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                when {
                    profile.needsLogin -> Tag("Sign in again", color = TvColors.Secondary, icon = Icons.Rounded.Warning)
                    profile.isAdmin -> Tag("Admin", color = accent)
                    else -> Spacer(Modifier.height(1.dp))
                }
            }
            Spacer(Modifier.weight(0.7f))
            Box(
                modifier = Modifier
                    .size(90.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.65f)))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    profile.initials,
                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp),
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF070A12),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                profile.displayName,
                style = MaterialTheme.typography.headlineSmall,
                color = TvColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                profile.email.ifBlank { profile.username },
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (profile.needsLogin) {
                    if (ui.isTv) "Press OK to sign in again" else "Tap to sign in again"
                } else {
                    if (ui.isTv) "Press OK to watch" else "Tap to watch"
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (focused) Color.White else TvColors.TextMuted,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun AddProfileCard(
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val ui = LocalDeviceUi.current
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.width(if (ui.isCompact) 176.dp else 204.dp).height(if (ui.isCompact) 236.dp else 264.dp),
        shape = RoundedCornerShape(26.dp),
        focusedScale = 1.065f,
        background = TvColors.Surface.copy(alpha = 0.55f),
        borderColor = TvColors.Outline,
        focusRingColor = TvColors.PrimaryBright,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(0.dp),
    ) { focused ->
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .background(TvColors.Primary.copy(alpha = if (focused) 0.26f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = TvColors.PrimaryBright, modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("Add a profile", style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Sign in with another\nPocket ID account",
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
