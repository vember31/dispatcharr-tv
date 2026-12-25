package xyz.vember31.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.verticalScroll
import kotlinx.coroutines.delay
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.theme.TvColors

private val keyRows = listOf(
    listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
    listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
    listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
    listOf("z", "x", "c", "v", "b", "n", "m", ".", "-", "_"),
)

@Composable
fun TvKeyboard(
    onChar: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    firstFocusRequester: FocusRequester? = null,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        keyRows.forEachIndexed { rowIndex, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val count = row.size
                row.forEachIndexed { keyIndex, key ->
                    KeyboardKey(
                        label = key,
                        modifier = Modifier.weight(1f),
                        focusRequester = if (rowIndex == 0 && keyIndex == 0) firstFocusRequester else null,
                        onClick = { onChar(key) },
                    )
                }
                if (count < 10) {
                    repeat(10 - count) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KeyboardKey("@", Modifier.weight(1f), onClick = { onChar("@") })
            KeyboardKey("/", Modifier.weight(1f), onClick = { onChar("/") })
            KeyboardKey(":", Modifier.weight(1f), onClick = { onChar(":") })
            KeyboardKey("Space", Modifier.weight(2.6f), onClick = { onChar(" ") })
            KeyboardKey("Clear", Modifier.weight(1.4f), onClick = onClear)
            KeyboardKey("Delete", Modifier.weight(1.6f), onClick = onBackspace)
            KeyboardKey("Done", Modifier.weight(1.6f), accent = true, onClick = onDone)
        }
    }
}

@Composable
private fun RowScope.KeyboardKey(
    label: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    FocusableCard(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(10.dp),
        focusedScale = 1.08f,
        background = if (accent) TvColors.Primary else TvColors.SurfaceElevated,
        borderColor = if (accent) TvColors.Primary else TvColors.Outline,
        focusRingColor = if (accent) Color.White else TvColors.PrimaryBright,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(0.dp),
    ) { focused ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = if (label.length > 2) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    accent -> Color(0xFF05101F)
                    focused -> Color.White
                    else -> TvColors.TextPrimary
                },
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

@Composable
fun TvInputDialog(
    title: String,
    initialValue: String,
    hint: String,
    confirmLabel: String = "Save",
    keyboardOptions: (String) -> String = { it },
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val ui = LocalDeviceUi.current
    var value by remember { mutableStateOf(initialValue) }
    val firstKey = remember { FocusRequester() }
    val fieldFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    if (ui.isTv) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TvColors.Overlay)
                    .padding(horizontal = 120.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(TvColors.Surface)
                        .border(1.dp, TvColors.Outline, RoundedCornerShape(24.dp))
                        .padding(horizontal = 28.dp, vertical = 20.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.headlineMedium, color = TvColors.TextPrimary)
                    Spacer(Modifier.height(2.dp))
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = TvColors.TextSecondary)
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(TvColors.BackgroundDeep)
                            .border(1.dp, TvColors.Primary.copy(alpha = 0.45f), RoundedCornerShape(13.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = value.ifEmpty { " " } + "▌",
                            style = MaterialTheme.typography.titleLarge,
                            color = TvColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    TvKeyboard(
                        onChar = { ch -> if (value.length < 120) value = keyboardOptions(value + ch) },
                        onBackspace = { value = value.dropLast(1) },
                        onClear = { value = "" },
                        onDone = { onConfirm(keyboardOptions(value).trim()) },
                        firstFocusRequester = firstKey,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    ) {
                        TvButton("Cancel", onDismiss, style = TvButtonStyle.Secondary)
                        TvButton(confirmLabel, { onConfirm(keyboardOptions(value).trim()) })
                    }
                }
            }
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            firstKey.focusWhenReady()
        }
    } else {
        LaunchedEffect(Unit) {
            delay(180)
            runCatching { fieldFocus.requestFocus() }
            keyboard?.show()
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
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(TvColors.Surface)
                        .border(1.dp, TvColors.Outline, RoundedCornerShape(22.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, color = TvColors.TextPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(hint, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = value,
                        onValueChange = { next ->
                            if (next.length <= 120) value = if (next.isEmpty()) "" else keyboardOptions(next)
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(fieldFocus),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                keyboard?.hide()
                                onConfirm(keyboardOptions(value).trim())
                            },
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = TvColors.Primary,
                            unfocusedBorderColor = TvColors.Outline,
                            cursorColor = TvColors.Primary,
                            focusedTextColor = TvColors.TextPrimary,
                            unfocusedTextColor = TvColors.TextPrimary,
                            focusedContainerColor = TvColors.BackgroundDeep,
                            unfocusedContainerColor = TvColors.BackgroundDeep,
                        ),
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvButton(
                            "Cancel",
                            onDismiss,
                            style = TvButtonStyle.Secondary,
                            modifier = Modifier.weight(1f),
                        )
                        TvButton(
                            confirmLabel,
                            {
                                keyboard?.hide()
                                onConfirm(keyboardOptions(value).trim())
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
