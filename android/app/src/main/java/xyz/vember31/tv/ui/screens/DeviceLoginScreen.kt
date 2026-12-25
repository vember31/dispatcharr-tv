package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.DeviceLoginPurpose
import xyz.vember31.tv.data.DeviceLoginFlow
import xyz.vember31.tv.data.PollResult
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.ui.components.QrCode
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.components.heroBackdropBrush

private sealed interface LoginUiState {
    data object Starting : LoginUiState
    data class Waiting(val flow: DeviceLoginFlow, val intervalSec: Int, val expiresAtMs: Long) : LoginUiState
    data class Failed(val message: String) : LoginUiState
}

@Composable
fun DeviceLoginScreen(
    appVm: AppViewModel,
    purpose: DeviceLoginPurpose,
    onDone: (StoredProfile) -> Unit,
    onCancel: () -> Unit,
    onChangeServer: (() -> Unit)? = null,
) {
    val ui = LocalDeviceUi.current
    val session = appVm.container.session
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<LoginUiState>(LoginUiState.Starting) }
    val retryFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }

    BackHandler(onBack = onCancel)

    LaunchedEffect(attempt) {
        state = LoginUiState.Starting
        val flow = try {
            session.startDeviceLogin()
        } catch (e: Exception) {
            state = LoginUiState.Failed(friendlyAuthError(e, appVm.container.settings.settings.value.serverUrl))
            return@LaunchedEffect
        }
        var interval = flow.device.interval.coerceAtLeast(5)
        val expiresAt = System.currentTimeMillis() + flow.device.expiresIn.coerceAtLeast(60) * 1000L
        state = LoginUiState.Waiting(flow, interval, expiresAt)
        while (isActive) {
            if (System.currentTimeMillis() > expiresAt) {
                state = LoginUiState.Failed("This code has expired. Generate a new one to keep signing in.")
                break
            }
            delay(interval * 1000L)
            when (val result = try {
                session.pollDeviceLogin(flow)
            } catch (e: Exception) {
                PollResult.Failure(friendlyAuthError(e, appVm.container.settings.settings.value.serverUrl))
            }) {
                PollResult.Pending -> Unit
                PollResult.SlowDown -> {
                    interval += 5
                    state = LoginUiState.Waiting(flow, interval, expiresAt)
                }
                is PollResult.Approved -> {
                    try {
                        val profile = session.completeDeviceLogin(flow, result.token)
                        onDone(profile)
                    } catch (e: Exception) {
                        state = LoginUiState.Failed(friendlyAuthError(e, appVm.container.settings.settings.value.serverUrl))
                    }
                    return@LaunchedEffect
                }
                PollResult.Expired -> {
                    state = LoginUiState.Failed("This code has expired. Generate a new one to keep signing in.")
                    break
                }
                PollResult.Denied -> {
                    state = LoginUiState.Failed("The sign-in request was denied on your phone.")
                    break
                }
                is PollResult.Failure -> {
                    state = LoginUiState.Failed(result.message)
                    break
                }
            }
        }
    }

    LaunchedEffect(state) {
        if (state is LoginUiState.Failed) {
            delay(150)
            retryFocus.focusWhenReady()
        } else if (state is LoginUiState.Starting) {
            delay(150)
            cancelFocus.focusWhenReady()
        }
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
        val body: @Composable () -> Unit = {
            when (val s = state) {
                LoginUiState.Starting -> StartingState()
                is LoginUiState.Waiting -> WaitingState(
                    flow = s.flow,
                    expiresAtMs = s.expiresAtMs,
                    title = when (purpose) {
                        DeviceLoginPurpose.AddProfile -> "Add another viewer"
                        DeviceLoginPurpose.Reauth -> "Sign in again"
                        DeviceLoginPurpose.Initial -> "Sign in with Pocket ID"
                    },
                )
                is LoginUiState.Failed -> FailedState(
                    message = s.message,
                    retryFocus = retryFocus,
                    onRetry = { attempt++ },
                    onChangeServer = onChangeServer,
                )
            }
        }
        if (ui.isTv) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 44.dp, vertical = 24.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrandMark(compact = true)
                    Spacer(Modifier.weight(1f))
                    TvButton(
                        text = "Cancel",
                        onClick = onCancel,
                        style = TvButtonStyle.Ghost,
                        focusRequester = cancelFocus,
                    )
                }
                Spacer(Modifier.weight(1f))
                body()
                Spacer(Modifier.weight(1f))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .adaptiveSafeArea()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrandMark(compact = true)
                    Spacer(Modifier.weight(1f))
                    TvButton(
                        text = "Cancel",
                        onClick = onCancel,
                        style = TvButtonStyle.Ghost,
                        focusRequester = cancelFocus,
                    )
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(Modifier.height(12.dp))
                        body()
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

private fun friendlyAuthError(e: Exception, serverUrl: String): String = when (e) {
    is xyz.vember31.tv.data.ApiException -> when (e.code) {
        "network_error" -> "Can't reach your TV server at $serverUrl. Check the address and that the server is online."
        else -> e.message
    }
    is java.io.IOException -> "Can't reach your TV server at $serverUrl. Check your connection and try again."
    is xyz.vember31.tv.data.OidcException -> when (e.status) {
        0 -> e.message ?: "Pocket ID sign-in is not available right now."
        else -> "Pocket ID sign-in failed: ${e.message}"
    }
    else -> e.message ?: "Something went wrong while signing in."
}

@Composable
private fun StartingState() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 3.dp, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(18.dp))
        Text("Preparing Pocket ID sign-in…", style = MaterialTheme.typography.titleLarge, color = TvColors.TextSecondary)
    }
}

@Composable
private fun WaitingState(flow: DeviceLoginFlow, expiresAtMs: Long, title: String) {
    val ui = LocalDeviceUi.current
    val qrContent = flow.device.verificationUriComplete.ifBlank { flow.device.verificationUri }
    if (ui.isTv) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(30.dp))
                    .background(Color.White)
                    .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                QrCode(content = qrContent, size = 240.dp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Scan with your phone camera",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF33415C),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(38.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = TvColors.PrimaryBright, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("POCKET ID", style = MaterialTheme.typography.labelLarge, color = TvColors.PrimaryBright, letterSpacing = 2.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text(title, style = MaterialTheme.typography.displaySmall, color = TvColors.TextPrimary, maxLines = 2)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Scan the QR code, or open the address below on your phone and enter this code:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.linearGradient(listOf(TvColors.SurfaceElevated, TvColors.Surface)))
                        .border(1.dp, TvColors.Primary.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = flow.device.userCode.uppercase().chunked(4).joinToString("  "),
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 6.sp,
                        color = TvColors.TextPrimary,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    flow.device.verificationUri.ifBlank { flow.device.verificationUriComplete },
                    style = MaterialTheme.typography.titleMedium,
                    color = TvColors.PrimaryBright,
                )
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 3.dp, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Waiting for approval on your phone…",
                        style = MaterialTheme.typography.titleMedium,
                        color = TvColors.TextSecondary,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(TvColors.Surface.copy(alpha = 0.7f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = TvColors.TextMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Only approve if the code on your phone matches the one shown here. This TV never sees your password.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextMuted,
                    )
                }
            }
        }
        return
    }

    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
        }
    }
    val openUrl = flow.device.verificationUriComplete.ifBlank { flow.device.verificationUri }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = TvColors.PrimaryBright, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Text("POCKET ID", style = MaterialTheme.typography.labelLarge, color = TvColors.PrimaryBright, letterSpacing = 2.sp)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            title,
            style = if (ui.isNarrow) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
            color = TvColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Open Pocket ID and enter this code, or use the button below. You'll approve the sign-in there.",
            style = MaterialTheme.typography.bodyMedium,
            color = TvColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.linearGradient(listOf(TvColors.SurfaceElevated, TvColors.Surface)))
                .border(1.dp, TvColors.Primary.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = flow.device.userCode.uppercase().chunked(4).joinToString("  "),
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = if (ui.isNarrow) 28.sp else 36.sp,
                    letterSpacing = if (ui.isNarrow) 2.sp else 4.sp,
                    lineHeight = if (ui.isNarrow) 34.sp else 42.sp,
                ),
                fontWeight = FontWeight.Bold,
                color = TvColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(16.dp))
        TvButton(
            text = "Open Pocket ID",
            onClick = {
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(openUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }.onFailure {
                    notice = "Couldn't open a browser. Visit $openUrl and enter the code."
                }
            },
            icon = Icons.Rounded.OpenInNew,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        TvButton(
            text = if (copied) "Code copied" else "Copy code",
            onClick = {
                runCatching {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Pocket ID code", flow.device.userCode))
                    copied = true
                    notice = null
                }.onFailure { notice = "Couldn't copy the code." }
            },
            icon = Icons.Rounded.ContentCopy,
            style = TvButtonStyle.Secondary,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            openUrl,
            style = MaterialTheme.typography.labelSmall,
            color = TvColors.PrimaryBright,
            textAlign = TextAlign.Center,
        )
        if (notice != null) {
            Spacer(Modifier.height(6.dp))
            Text(notice ?: "", style = MaterialTheme.typography.bodySmall, color = TvColors.Live, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 3.dp, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                "Waiting for approval in your browser…",
                style = MaterialTheme.typography.titleSmall,
                color = TvColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(TvColors.Surface.copy(alpha = 0.7f))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = TvColors.TextMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Only approve if the code matches the one shown here. This app never sees your password.",
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextMuted,
            )
        }
    }
}

@Composable
private fun FailedState(
    message: String,
    retryFocus: FocusRequester,
    onRetry: () -> Unit,
    onChangeServer: (() -> Unit)?,
) {
    val ui = LocalDeviceUi.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(TvColors.Live.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Warning, contentDescription = null, tint = TvColors.Live, modifier = Modifier.size(36.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(
            "Couldn't sign in",
            style = if (ui.isCompact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
            color = TvColors.TextPrimary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            color = TvColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = if (ui.isNarrow) Modifier.fillMaxWidth() else Modifier.fillMaxWidth(0.78f),
        )
        Spacer(Modifier.height(24.dp))
        if (ui.isNarrow) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton(
                    text = "Try again",
                    onClick = onRetry,
                    icon = Icons.Rounded.Refresh,
                    focusRequester = retryFocus,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onChangeServer != null) {
                    TvButton("Change server", onChangeServer, style = TvButtonStyle.Secondary, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvButton(
                    text = "Try again",
                    onClick = onRetry,
                    icon = Icons.Rounded.Refresh,
                    focusRequester = retryFocus,
                )
                if (onChangeServer != null) {
                    TvButton("Change server", onChangeServer, style = TvButtonStyle.Secondary)
                }
            }
        }
    }
}

