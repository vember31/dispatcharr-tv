package xyz.vember31.tv.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.theme.TvColors

/**
 * The primary TV focusable surface. It owns D-pad/Enter activation, focus
 * scale/glow animation and z-order so focused cards lift above their
 * neighbours without changing layout.
 */
@Composable
fun FocusableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(20.dp),
    focusedScale: Float = 1.055f,
    focusRingColor: Color = TvColors.Primary,
    background: Color = TvColors.Surface,
    borderColor: Color = TvColors.OutlineSoft,
    borderWidth: Dp = 1.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    focusRequester: FocusRequester? = null,
    onClickLong: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    onUnfocused: (() -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var focused by remember { mutableStateOf(false) }
    val visualFocused = focused && enabled
    val scale by animateFloatAsState(
        targetValue = if (visualFocused) focusedScale else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "focusScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (visualFocused) 14.dp else 0.dp,
        animationSpec = spring(stiffness = 500f),
        label = "focusElevation",
    )
    val ring by animateColorAsState(
        targetValue = if (visualFocused) focusRingColor else borderColor,
        label = "focusRing",
    )
    val borderW by animateDpAsState(
        targetValue = if (visualFocused) 2.5.dp else borderWidth,
        label = "focusBorder",
    )

    Box(
        modifier = modifier
            .zIndex(if (visualFocused) 2f else 0f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(elevation, shape, clip = false)
            .clip(shape)
            .background(background, shape)
            .border(BorderStroke(borderW, ring), shape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(
                if (enabled) {
                    // Compose focus modifiers are ordered: onFocusChanged and
                    // onKeyEvent must precede focusable() to observe/handle the
                    // focus target created by focusable().
                    Modifier
                        .onFocusChanged {
                            if (it.isFocused != focused) {
                                focused = it.isFocused
                                if (it.isFocused) onFocused?.invoke() else onUnfocused?.invoke()
                            }
                        }
                        .onKeyEvent { event ->
                            if (event.type == KeyEventType.KeyUp &&
                                (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter)
                            ) {
                                onClick()
                                true
                            } else false
                        }
                        .focusable()
                        .pointerInput(enabled) {
                            detectTapGestures(
                                onTap = { onClick() },
                                onLongPress = onClickLong?.let { cb ->
                                    { _: Offset ->
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        cb()
                                    }
                                },
                            )
                        }
                } else Modifier
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        content(visualFocused)
    }
}

enum class TvButtonStyle { Primary, Secondary, Ghost, Danger }

@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: TvButtonStyle = TvButtonStyle.Primary,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
) {
    val bg = when (style) {
        TvButtonStyle.Primary -> TvColors.Primary
        TvButtonStyle.Secondary -> TvColors.SurfaceHigh
        TvButtonStyle.Ghost -> Color.Transparent
        TvButtonStyle.Danger -> TvColors.Live.copy(alpha = 0.92f)
    }
    val ui = LocalDeviceUi.current
    val hPad = if (ui.isTv) 22.dp else if (ui.isCompact) 16.dp else 20.dp
    val vPad = if (ui.isTv) 14.dp else 12.dp
    FocusableCard(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        focusedScale = 1.06f,
        background = bg,
        borderColor = if (style == TvButtonStyle.Ghost) TvColors.OutlineSoft else bg,
        focusRingColor = if (style == TvButtonStyle.Primary) Color.White else TvColors.PrimaryBright,
        focusRequester = focusRequester,
        onFocused = onFocused,
        contentPadding = PaddingValues(horizontal = hPad, vertical = vPad),
    ) { focused ->
        val contentColor = when {
            !enabled -> TvColors.TextMuted
            style == TvButtonStyle.Primary -> Color(0xFF05101F)
            style == TvButtonStyle.Danger -> Color.White
            else -> if (focused) Color.White else TvColors.TextPrimary
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(if (ui.isCompact) 20.dp else 22.dp))
                Spacer(Modifier.width(if (ui.isCompact) 8.dp else 10.dp))
            }
            Text(
                text = text,
                color = contentColor,
                style = if (ui.isCompact) MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 20.sp) else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun Tag(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TvColors.Primary,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun LiveDot(modifier: Modifier = Modifier, color: Color = TvColors.Live) {
    Box(
        modifier = modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = TvColors.TextPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TvColors.TextMuted)
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun LoadingState(modifier: Modifier = Modifier, label: String = "Loading") {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge, color = TvColors.TextSecondary)
        }
    }
}

@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryFocusRequester: FocusRequester? = null,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(22.dp))
                .background(TvColors.Surface.copy(alpha = 0.9f))
                .border(1.dp, TvColors.OutlineSoft, RoundedCornerShape(22.dp))
                .padding(horizontal = 36.dp, vertical = 28.dp),
        ) {
            Text("Something went wrong", style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
            if (onRetry != null) {
                Spacer(Modifier.height(18.dp))
                TvButton("Try again", onRetry, icon = Icons.Rounded.Refresh, focusRequester = retryFocusRequester)
            }
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(TvColors.SurfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = TvColors.TextSecondary, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.height(18.dp))
            }
            Text(title, style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
        }
    }
}

/** A wide, cinematic gradient panel used behind onboarding and dialogs. */
fun heroBackdropBrush(accent: Color = TvColors.Primary): Brush = Brush.radialGradient(
    colors = listOf(accent.copy(alpha = 0.32f), Color.Transparent),
    center = Offset(1200f, 80f),
    radius = 1400f,
)
