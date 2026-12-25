package xyz.vember31.tv.ui.player

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.TvApplication
import xyz.vember31.tv.data.MarkerDto
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.dayLabel
import xyz.vember31.tv.data.durationLabel
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.positionLabel
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.ui.PlayerToast
import xyz.vember31.tv.ui.components.LogoArtwork
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.theme.TvColors

@Composable
fun RecordingPlayerScreen(
    appVm: AppViewModel,
    recordingId: Int,
    restart: Boolean,
    onExit: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as TvApplication
    val vm: RecordingPlayerViewModel = remember { RecordingPlayerViewModel(app, recordingId, restart) }
    DisposableEffect(Unit) {
        onDispose { vm.release() }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val rec = state.recording

    var overlayVisible by remember { mutableStateOf(false) }
    var showIntro by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val overlayFirst = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    val view = LocalView.current
    val activity = remember(view) { findActivity(view.context) }
    DisposableEffect(Unit) {
        activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    LaunchedEffect(Unit) {
        delay(100)
        rootFocus.focusWhenReady()
    }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            overlayVisible = false
            delay(180)
            retryFocus.focusWhenReady()
        } else if (!overlayVisible) {
            delay(80)
            rootFocus.focusWhenReady()
        }
    }
    LaunchedEffect(state.tuning, state.error, rec?.id) {
        if (!state.tuning && state.error == null && rec != null) {
            showIntro = true
            delay(4200)
            showIntro = false
        }
    }
    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(2400)
            vm.clearMessage()
        }
    }
    LaunchedEffect(overlayVisible) {
        if (overlayVisible) {
            delay(90)
            overlayFirst.focusWhenReady()
        } else if (state.error == null) {
            delay(50)
            rootFocus.focusWhenReady()
        }
    }

    fun hideOverlay() {
        overlayVisible = false
    }

    fun showOverlay() {
        if (state.error == null && rec != null) {
            overlayVisible = true
            showIntro = false
        }
    }

    BackHandler {
        when {
            state.error != null -> onExit()
            overlayVisible -> hideOverlay()
            state.activeSkip != null -> vm.undoLastSkip()
            else -> onExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                val down = event.type == KeyEventType.KeyDown
                if (state.error != null) return@onPreviewKeyEvent false
                val key = event.key
                if (overlayVisible) {
                    if (key == Key.Back || key == Key.Escape) {
                        if (down) hideOverlay()
                        true
                    } else false
                } else {
                    when (key) {
                        Key.DirectionLeft -> {
                            if (down) vm.seekBy(-10_000)
                            true
                        }
                        Key.DirectionRight -> {
                            if (down) vm.seekBy(30_000)
                            true
                        }
                        Key.DirectionCenter, Key.DirectionUp, Key.DirectionDown, Key.Enter, Key.NumPadEnter -> {
                            if (down) showOverlay()
                            true
                        }
                        Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                            if (down) vm.togglePlayPause()
                            true
                        }
                        Key.Back, Key.Escape -> {
                            if (down) {
                                if (state.activeSkip != null) vm.undoLastSkip() else onExit()
                            }
                            true
                        }
                        else -> false
                    }
                }
            },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setKeepContentOnPlayerReset(true)
                    isFocusable = false
                    descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    player = vm.player
                }
            },
            update = { v -> if (v.player !== vm.player) v.player = vm.player },
            modifier = Modifier.fillMaxSize(),
        )

        // Intro card when playback starts
        AnimatedVisibility(
            visible = showIntro && !overlayVisible && state.error == null && rec != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart).padding(start = 46.dp, top = 34.dp),
        ) {
            if (rec != null) RecordingIntroCard(rec)
        }

        if ((state.loading || state.tuning) && state.error == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TvColors.Overlay)
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 2.5.dp, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Loading recording…", style = MaterialTheme.typography.titleMedium, color = TvColors.TextPrimary)
                }
            }
        } else if (state.buffering && state.error == null && !overlayVisible) {
            Box(modifier = Modifier.align(Alignment.TopEnd).padding(28.dp)) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TvColors.Overlay)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Buffering…", style = MaterialTheme.typography.labelMedium, color = TvColors.TextSecondary)
                }
            }
        }

        if (!overlayVisible && state.error == null && state.activeSkip != null) {
            PlayerToast(
                text = "Commercials skipped · press Back to undo",
                accent = TvColors.Success,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 44.dp),
            )
        } else if (!overlayVisible && state.error == null && state.message != null) {
            PlayerToast(
                text = state.message ?: "",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 44.dp),
            )
        }

        if (overlayVisible && state.error == null && rec != null) {
            RecordingControlsOverlay(
                state = state,
                recording = rec,
                firstFocus = overlayFirst,
                onTogglePlay = vm::togglePlayPause,
                onSeek = vm::seekBy,
                onToggleAutoSkip = vm::toggleAutoSkip,
                onUndoSkip = vm::undoLastSkip,
                onHide = { hideOverlay() },
            )
        }

        if (state.error != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(TvColors.Background.copy(alpha = 0.86f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .width(760.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(TvColors.Surface)
                        .border(1.dp, TvColors.Outline, RoundedCornerShape(28.dp))
                        .padding(horizontal = 36.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(TvColors.Live.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = TvColors.Live, modifier = Modifier.size(34.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "Couldn't play this recording",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TvColors.TextPrimary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.error ?: "",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TvColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton(
                            text = "Try again",
                            onClick = vm::retry,
                            icon = Icons.Rounded.Refresh,
                            focusRequester = retryFocus,
                        )
                        TvButton("Back", onExit, style = TvButtonStyle.Secondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordingIntroCard(rec: RecordingDto) {
    Column(
        modifier = Modifier
            .width(720.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(TvColors.Surface.copy(alpha = 0.96f), TvColors.SurfaceElevated.copy(alpha = 0.9f))))
            .border(1.dp, TvColors.Outline, RoundedCornerShape(24.dp))
            .padding(horizontal = 22.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoArtwork(
                url = rec.channelLogoUrl,
                name = rec.channelName,
                modifier = Modifier.size(54.dp),
                shape = RoundedCornerShape(13.dp),
                padding = 5.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "CH ${rec.channelNumber.ifBlank { "—" }} · ${rec.channelName}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TvColors.PrimaryBright,
                        fontWeight = FontWeight.Bold,
                    )
                    if (rec.isInProgress) {
                        Spacer(Modifier.width(10.dp))
                        Tag("RECORDING", color = TvColors.Live)
                    }
                }
                Text(
                    rec.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = TvColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            buildString {
                rec.episodeLabel()?.let { append(it).append(" · ") }
                append(rec.startMs().let { "${it.dayLabel()} · ${clockRange(it, rec.endMs())}" })
                append(" · ")
                append((0L).durationLabel(rec.endMs() - rec.startMs()))
                if (!rec.isInProgress) {
                    val skip = rec.comskip?.markers?.size ?: 0
                    if (skip > 0 && rec.comskip?.mode == "mark") append(" · $skip auto-skip breaks")
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TvColors.TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Press OK for controls · Left/Right seeks · Back exits",
            style = MaterialTheme.typography.labelSmall,
            color = TvColors.TextMuted,
        )
    }
}

@Composable
private fun RecordingControlsOverlay(
    state: RecordingPlayerUiState,
    recording: RecordingDto,
    firstFocus: FocusRequester,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleAutoSkip: () -> Unit,
    onUndoSkip: () -> Unit,
    onHide: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xB3070A12),
                        0.35f to Color(0x40070A12),
                        0.62f to Color(0x66070A12),
                        1f to Color(0xF7070A12),
                    ),
                ),
        )
        // Top title
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(start = 46.dp, end = 46.dp, top = 30.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogoArtwork(
                url = recording.channelLogoUrl,
                name = recording.channelName,
                modifier = Modifier.size(54.dp),
                shape = RoundedCornerShape(13.dp),
                padding = 5.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    recording.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = TvColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        recording.episodeLabel()?.let { append(it).append(" · ") }
                        append("CH ${recording.channelNumber.ifBlank { "—" }} · ${recording.channelName}")
                        append(" · ")
                        append(recording.startMs().let { "${it.dayLabel()} ${clockRange(it, recording.endMs())}" })
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (recording.isInProgress) {
                Tag("RECORDING NOW", color = TvColors.Live)
            } else if (state.autoSkip && (recording.comskip?.markers?.size ?: 0) > 0) {
                Tag("Auto-skip on · ${recording.comskip?.markers?.size} breaks", color = TvColors.Success)
            }
        }

        // Bottom controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(start = 46.dp, end = 46.dp, bottom = 28.dp),
        ) {
            if (state.message != null) {
                PlayerToast(text = state.message ?: "", modifier = Modifier.padding(bottom = 10.dp))
            } else if (state.activeSkip != null) {
                PlayerToast(
                    text = "Commercials skipped · Back undoes it",
                    accent = TvColors.Success,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
            TimelineBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                markers = if (recording.comskip?.mode == "mark") recording.comskip?.markers.orEmpty() else emptyList(),
                inProgress = recording.isInProgress,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.positionMs.coerceAtLeast(0).positionLabel(),
                    style = MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    " / " + (if (state.durationMs > 0) state.durationMs.positionLabel() else "live"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.weight(1f))
                if (recording.isInProgress) {
                    Text("Recording in progress · seeking within recorded portion", style = MaterialTheme.typography.labelMedium, color = TvColors.TextMuted)
                } else {
                    Text(
                        "Left/Right seek ±10s/30s while hidden · Back hides controls",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvColors.TextMuted,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TvButton(
                    text = if (state.playing) "Pause" else "Play",
                    onClick = onTogglePlay,
                    icon = if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    focusRequester = firstFocus,
                )
                TvButton("−10 seconds", { onSeek(-10_000) }, icon = Icons.Rounded.Replay10, style = TvButtonStyle.Secondary)
                TvButton("+30 seconds", { onSeek(30_000) }, icon = Icons.Rounded.Forward30, style = TvButtonStyle.Secondary)
                TvButton(
                    text = if (state.autoSkip) "Auto-skip: On" else "Auto-skip: Off",
                    onClick = onToggleAutoSkip,
                    style = TvButtonStyle.Secondary,
                )
                if (state.activeSkip != null) {
                    TvButton("Undo skip", onUndoSkip, style = TvButtonStyle.Secondary)
                }
                TvButton("Hide", onHide, style = TvButtonStyle.Ghost)
            }
        }
    }
}

@Composable
private fun TimelineBar(
    positionMs: Long,
    durationMs: Long,
    markers: List<MarkerDto>,
    inProgress: Boolean,
    modifier: Modifier = Modifier,
) {
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    Canvas(modifier = modifier.height(14.dp)) {
        val h = size.height
        val barH = 6.dp.toPx()
        val top = (h - barH) / 2f
        val radius = CornerRadius(barH / 2f, barH / 2f)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.16f),
            topLeft = Offset(0f, top),
            size = Size(size.width, barH),
            cornerRadius = radius,
        )
        if (durationMs > 0) {
            markers.forEach { m ->
                val startF = (m.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                val endF = (m.endMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                if (endF > startF) {
                    drawRoundRect(
                        color = TvColors.Secondary.copy(alpha = 0.82f),
                        topLeft = Offset(startF * size.width, top),
                        size = Size((endF - startF) * size.width, barH),
                        cornerRadius = radius,
                    )
                }
            }
            drawRoundRect(
                color = TvColors.Primary,
                topLeft = Offset(0f, top),
                size = Size(fraction * size.width, barH),
                cornerRadius = radius,
            )
            val cx = fraction * size.width
            drawCircle(color = Color.White, radius = 4.dp.toPx(), center = Offset(cx.coerceIn(4.dp.toPx(), size.width - 4.dp.toPx()), h / 2f))
        } else if (inProgress) {
            drawRoundRect(
                color = TvColors.Primary,
                topLeft = Offset(0f, top),
                size = Size(fraction * size.width, barH),
                cornerRadius = radius,
            )
        }
    }
}

private tailrec fun findActivity(context: android.content.Context): android.app.Activity? = when (context) {
    is android.app.Activity -> context
    is android.content.ContextWrapper -> findActivity(context.baseContext)
    else -> null
}
