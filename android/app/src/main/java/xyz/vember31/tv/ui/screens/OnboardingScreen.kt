package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.data.AppSettings
import xyz.vember31.tv.data.isValidServerUrl
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.components.TvInputDialog
import xyz.vember31.tv.ui.components.heroBackdropBrush
import xyz.vember31.tv.ui.theme.TvColors

@Composable
fun OnboardingScreen(appVm: AppViewModel) {
    val ui = LocalDeviceUi.current
    val settings by appVm.container.settings.settings.collectAsStateWithLifecycle()
    var editingServer by remember { mutableStateOf(false) }
    var serverError by remember { mutableStateOf<String?>(null) }
    val signInFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(120)
        signInFocus.focusWhenReady()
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
        if (ui.isTv) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 48.dp, vertical = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OnboardingIntro(
                    modifier = Modifier.weight(1.05f).padding(end = 32.dp),
                    compact = false,
                )
                OnboardingCard(
                    modifier = Modifier.weight(0.78f),
                    serverUrl = settings.serverUrl,
                    serverError = serverError,
                    onChangeServer = {
                        serverError = null
                        editingServer = true
                    },
                    onSignIn = appVm::startInitialLogin,
                    signInFocus = signInFocus,
                    compact = false,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .adaptiveSafeArea()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                OnboardingIntro(
                    modifier = Modifier.fillMaxWidth(),
                    compact = ui.isCompact,
                )
                Spacer(Modifier.height(if (ui.isCompact) 18.dp else 26.dp))
                OnboardingCard(
                    modifier = Modifier.fillMaxWidth(),
                    serverUrl = settings.serverUrl,
                    serverError = serverError,
                    onChangeServer = {
                        serverError = null
                        editingServer = true
                    },
                    onSignIn = appVm::startInitialLogin,
                    signInFocus = signInFocus,
                    compact = ui.isCompact,
                )
            }
        }
    }

    if (editingServer) {
        TvInputDialog(
            title = if (ui.isTv) "TV server address" else "Server address",
            initialValue = settings.serverUrl,
            hint = "The BFF address on your network or VPN, e.g. https://tv.vember31.xyz",
            confirmLabel = "Use this server",
            onDismiss = { editingServer = false },
            onConfirm = { value ->
                val normalized = if (value.startsWith("http://") || value.startsWith("https://")) value else "https://$value"
                if (!isValidServerUrl(normalized)) {
                    serverError = "That doesn't look like a valid URL."
                } else {
                    appVm.updateServerUrl(normalized)
                    serverError = null
                    editingServer = false
                }
            },
        )
    }
}

@Composable
private fun OnboardingIntro(modifier: Modifier = Modifier, compact: Boolean) {
    Column(modifier = modifier) {
        BrandMark()
        Spacer(Modifier.height(if (compact) 12.dp else 18.dp))
        Text(
            text = if (compact) "Live TV and DVR,\nwherever you are." else "Live TV and DVR,\nbuilt for the big screen.",
            style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
            color = TvColors.TextPrimary,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (compact) {
                "Watch your Dispatcharr channels, browse the full EPG, record series, and skip commercials — private to your home."
            } else {
                "Watch your Dispatcharr channels, browse the full EPG, record series, and skip commercials — all from one smooth app, private to your home."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TvColors.TextSecondary,
        )
        if (!compact) {
            Spacer(Modifier.height(18.dp))
            FeatureRow(Icons.Rounded.LiveTv, "Live TV & full guide", "Channels and EPG come straight from Dispatcharr")
            FeatureRow(Icons.Rounded.VideoLibrary, "Cloud DVR", "Record one episode or a whole series; comskip skips the ads")
            FeatureRow(Icons.Rounded.Fingerprint, "Passkey sign-in", "Pocket ID keeps every viewer's profile separate")
        }
    }
}

@Composable
private fun OnboardingCard(
    serverUrl: String,
    serverError: String?,
    onChangeServer: () -> Unit,
    onSignIn: () -> Unit,
    signInFocus: FocusRequester,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 22.dp else 28.dp))
            .background(TvColors.Surface.copy(alpha = 0.94f))
            .border(1.dp, TvColors.Outline, RoundedCornerShape(if (compact) 22.dp else 28.dp))
            .padding(horizontal = if (compact) 18.dp else 24.dp, vertical = if (compact) 18.dp else 20.dp),
    ) {
        Text(
            "Get started",
            style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
            color = TvColors.TextPrimary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (compact) {
                "Sign in with your Pocket ID account to link this device."
            } else {
                "One quick sign-in on your phone links this TV to your Pocket ID account."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TvColors.TextSecondary,
        )
        Spacer(Modifier.height(12.dp))
        StepRow("1", "Continue to Pocket ID", if (compact) "A short code appears on this screen." else "A QR code and short code appear on this TV.")
        StepRow("2", "Approve on your phone", if (compact) "Open the link, sign in with your passkey, and confirm the code matches." else "Scan the QR, sign in with your passkey, and confirm the code matches.")
        StepRow("3", "Start watching", if (compact) "Pick a profile whenever you open the app." else "Pick a profile whenever the TV wakes up.")
        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(TvColors.BackgroundDeep)
                .border(1.dp, TvColors.OutlineSoft, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Dns, contentDescription = null, tint = TvColors.Primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (compact) "SERVER" else "TV SERVER", style = MaterialTheme.typography.labelSmall, color = TvColors.TextMuted, letterSpacing = 1.2.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        serverUrl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvColors.TextPrimary,
                        maxLines = 1,
                    )
                    if (serverError != null) {
                        Text(serverError, style = MaterialTheme.typography.bodySmall, color = TvColors.Live)
                    }
                }
                Spacer(Modifier.width(10.dp))
                TvButton(
                    text = "Change",
                    onClick = onChangeServer,
                    icon = Icons.Rounded.Edit,
                    style = TvButtonStyle.Ghost,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        TvButton(
            text = "Sign in with Pocket ID",
            onClick = onSignIn,
            icon = Icons.Rounded.Fingerprint,
            focusRequester = signInFocus,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = TvColors.TextMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (compact) "Dispatcharr stays inside your cluster. This app only talks to your server." else "Dispatcharr stays inside your cluster. This app only talks to your TV server.",
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextMuted,
            )
        }
    }
}

@Composable
fun BrandMark(compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(if (compact) 40.dp else 50.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(TvColors.Primary, TvColors.PrimaryDeep))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.LiveTv,
                contentDescription = null,
                tint = Color(0xFF05101F),
                modifier = Modifier.size(if (compact) 24.dp else 30.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                "DISPATCH TV",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.2.sp,
                color = TvColors.TextPrimary,
            )
            if (!compact) {
                Text("Live · DVR · Guide", style = MaterialTheme.typography.labelSmall, color = TvColors.TextMuted)
            }
        }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        modifier = Modifier.padding(bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(TvColors.Primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = TvColors.PrimaryBright, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TvColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TvColors.TextSecondary)
        }
    }
}

@Composable
private fun StepRow(number: String, title: String, detail: String) {
    Row(
        modifier = Modifier.padding(bottom = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(TvColors.Primary.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(number, style = MaterialTheme.typography.titleSmall, color = TvColors.PrimaryBright, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TvColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TvColors.TextSecondary)
        }
    }
}

@Suppress("unused")
private val unusedSettings: AppSettings? = null
