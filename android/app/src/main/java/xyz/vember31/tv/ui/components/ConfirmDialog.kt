package xyz.vember31.tv.ui.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.theme.TvColors

@Composable
fun TvConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = true,
    confirmFocusRequester: FocusRequester? = null,
) {
    val ui = LocalDeviceUi.current
    val cancelFocus = remember { FocusRequester() }
    BackHandler(onBack = onDismiss)
    LaunchedEffect(Unit) {
        delay(160)
        (confirmFocusRequester ?: cancelFocus).focusWhenReady()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TvColors.Overlay)
                .adaptiveSafeArea()
                .padding(horizontal = if (ui.isTv) 200.dp else if (ui.isCompact) 20.dp else 48.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(if (ui.isCompact) 22.dp else 26.dp))
                    .background(TvColors.Surface)
                    .border(1.dp, TvColors.Outline, RoundedCornerShape(if (ui.isCompact) 22.dp else 26.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = if (ui.isCompact) 20.dp else 32.dp,
                        vertical = if (ui.isCompact) 22.dp else 28.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    title,
                    style = if (ui.isCompact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                    color = TvColors.TextPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(message, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(if (ui.isCompact) 18.dp else 24.dp))
                if (ui.isNarrow) {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvButton(
                            text = confirmLabel,
                            onClick = onConfirm,
                            style = if (danger) TvButtonStyle.Danger else TvButtonStyle.Primary,
                            focusRequester = confirmFocusRequester,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TvButton(
                            text = "Cancel",
                            onClick = onDismiss,
                            style = TvButtonStyle.Secondary,
                            focusRequester = if (confirmFocusRequester == null) cancelFocus else null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        TvButton(
                            text = "Cancel",
                            onClick = onDismiss,
                            style = TvButtonStyle.Secondary,
                            focusRequester = if (confirmFocusRequester == null) cancelFocus else null,
                        )
                        TvButton(
                            text = confirmLabel,
                            onClick = onConfirm,
                            style = if (danger) TvButtonStyle.Danger else TvButtonStyle.Primary,
                            focusRequester = confirmFocusRequester,
                        )
                    }
                }
            }
        }
    }
}
