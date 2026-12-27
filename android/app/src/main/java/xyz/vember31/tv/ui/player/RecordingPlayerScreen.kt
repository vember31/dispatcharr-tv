package xyz.vember31.tv.ui.player

import xyz.vember31.tv.ui.components.focusWhenReady
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.TvApplication
import xyz.vember31.tv.data.ComskipDto
import xyz.vember31.tv.data.MarkerDto
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.dayLabel
import xyz.vember31.tv.data.durationLabel
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.effectivePhase
import xyz.vember31.tv.data.isActive
import xyz.vember31.tv.data.isNotRun
import xyz.vember31.tv.data.positionLabel
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.PlayerToast
import xyz.vember31.tv.ui.adaptiveSafeArea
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
    val ui = LocalDeviceUi.current
    val vm: RecordingPlayerViewModel = remember { RecordingPlayerViewModel(app, recordingId, restart) }
    DisposableEffect(Unit) {
        onDispose { vm.release() }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val rec = state.recording

    var overlayVisible by remember { mutableStateOf(false) }
    var showIntro by remember { mutableStateOf(false) }
    var seekFlash by remember { mutableStateOf<String?>(null) }
    val rootFocus = remember { FocusRequester() }
    val overlayFirst = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    val view = LocalView.current
    val activity = remember(view) { findActivity(view.context) }
    DisposableEffect(Unit) {
        activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!ui.isTv) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            val controller = activity?.let { WindowInsetsControllerCompat(it.window, it.window.decorView) }
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onDispose {
            activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (!ui.isTv) {
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val controller = activity?.let { WindowInsetsControllerCompat(it.window, it.window.decorView) }
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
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
    LaunchedEffect(seekFlash) {
        if (seekFlash != null) {
            delay(750)
            seekFlash = null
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

        if (ui.isTouch) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.error, overlayVisible, rec?.id) {
                        detectTapGestures(
                            onTap = {
                                if (state.error == null && rec != null) {
                                    if (overlayVisible) hideOverlay() else showOverlay()
                                }
                            },
                            onDoubleTap = { pos ->
                                if (state.error == null && rec != null) {
                                    val delta = if (pos.x < size.width / 2f) -10_000L else 30_000L
                                    vm.seekBy(delta)
                                    seekFlash = if (delta < 0) "−10 seconds" else "+30 seconds"
                                }
                            },
                        )
                    },
            )
        }

        // Intro card when playback starts
        AnimatedVisibility(
            visible = showIntro && !overlayVisible && state.error == null && rec != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart).adaptiveSafeArea().padding(
                start = if (ui.isCompact) 12.dp else 46.dp,
                top = if (ui.isCompact) 12.dp else 34.dp,
            ),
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
            Box(modifier = Modifier.align(Alignment.TopEnd).adaptiveSafeArea().padding(if (ui.isCompact) 12.dp else 28.dp)) {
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
                text = if (ui.isTv) "Commercials skipped · press Back to undo" else "Commercials skipped · Back undoes it",
                accent = TvColors.Success,
                modifier = Modifier.align(Alignment.BottomCenter).adaptiveSafeArea().padding(bottom = if (ui.isCompact) 16.dp else 44.dp),
            )
        } else if (!overlayVisible && state.error == null && state.message != null) {
            PlayerToast(
                text = state.message ?: "",
                modifier = Modifier.align(Alignment.BottomCenter).adaptiveSafeArea().padding(bottom = if (ui.isCompact) 16.dp else 44.dp),
            )
        }
        if (!overlayVisible && state.error == null && seekFlash != null) {
            PlayerToast(
                text = seekFlash ?: "",
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (overlayVisible && state.error == null && rec != null) {
            RecordingControlsOverlay(
                state = state,
                recording = rec,
                firstFocus = overlayFirst,
                onTogglePlay = vm::togglePlayPause,
                onSeek = vm::seekBy,
                onSeekTo = vm::seekTo,
                onToggleAutoSkip = vm::toggleAutoSkip,
                onUndoSkip = vm::undoLastSkip,
                onHide = { hideOverlay() },
                onBack = onExit,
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
                        .then(if (ui.isTv) Modifier.width(760.dp) else Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                        .clip(RoundedCornerShape(28.dp))
                        .background(TvColors.Surface)
                        .border(1.dp, TvColors.Outline, RoundedCornerShape(28.dp))
                        .adaptiveSafeArea()
                        .padding(
                            horizontal = if (ui.isCompact) 20.dp else 36.dp,
                            vertical = if (ui.isCompact) 22.dp else 30.dp,
                        ),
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
                    if (ui.isNarrow) {
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            TvButton(
                                text = "Try again",
                                onClick = vm::retry,
                                icon = Icons.Rounded.Refresh,
                                focusRequester = retryFocus,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TvButton("Back", onExit, style = TvButtonStyle.Secondary, modifier = Modifier.fillMaxWidth())
                        }
                    } else {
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
}

@Composable
private fun RecordingIntroCard(rec: RecordingDto) {
    val ui = LocalDeviceUi.current
    Column(
        modifier = Modifier
            .then(if (ui.isTv) Modifier.width(720.dp) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(TvColors.Surface.copy(alpha = 0.96f), TvColors.SurfaceElevated.copy(alpha = 0.9f))))
            .border(1.dp, TvColors.Outline, RoundedCornerShape(24.dp))
            .padding(
                horizontal = if (ui.isCompact) 14.dp else 22.dp,
                vertical = if (ui.isCompact) 12.dp else 18.dp,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoArtwork(
                url = rec.channelLogoUrl,
                name = rec.channelName,
                modifier = Modifier.size(if (ui.isCompact) 42.dp else 54.dp),
                shape = RoundedCornerShape(13.dp),
                padding = 5.dp,
            )
            Spacer(Modifier.width(if (ui.isCompact) 10.dp else 14.dp))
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
                    val cs = rec.comskip
                    val skip = cs?.markers?.size ?: 0
                    when {
                        cs?.isActive == true -> append(if (cs.phase == "queued") " · comskip queued" else " · comskip evaluating…")
                        cs?.isNotRun == true -> append(" · commercials not analysed")
                        cs?.effectivePhase == "error" -> append(" · comskip failed")
                        skip > 0 && cs?.mode == "mark" -> append(" · $skip auto-skip breaks")
                        cs?.effectivePhase == "skipped" -> append(" · no commercials found")
                    }
                }
            },
            style = if (ui.isCompact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            color = TvColors.TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (ui.isTv) "Press OK for controls · Left/Right seeks · Back exits"
            else "Tap for controls · double-tap sides to seek · Back exits",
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
    onSeekTo: (Long) -> Unit,
    onToggleAutoSkip: () -> Unit,
    onUndoSkip: () -> Unit,
    onHide: () -> Unit,
    onBack: () -> Unit,
) {
    val ui = LocalDeviceUi.current
    val markers = if (recording.comskip?.mode == "mark") recording.comskip?.markers.orEmpty() else emptyList()
    val comskipActive = recording.comskip?.isActive == true
    Box(modifier = Modifier.fillMaxSize().adaptiveSafeArea()) {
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
                .padding(
                    start = if (ui.isCompact) 16.dp else 46.dp,
                    end = if (ui.isCompact) 16.dp else 46.dp,
                    top = if (ui.isCompact) 12.dp else 30.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(onClick = onBack)
            Spacer(Modifier.width(if (ui.isCompact) 10.dp else 14.dp))
            LogoArtwork(
                url = recording.channelLogoUrl,
                name = recording.channelName,
                modifier = Modifier.size(if (ui.isCompact) 40.dp else 54.dp),
                shape = RoundedCornerShape(13.dp),
                padding = 5.dp,
            )
            Spacer(Modifier.width(if (ui.isCompact) 10.dp else 14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    recording.title,
                    style = if (ui.isCompact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                    color = TvColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        recording.episodeLabel()?.let { append(it).append(" · ") }
                        append("CH ${recording.channelNumber.ifBlank { "—" }} · ${recording.channelName}")
                        if (!ui.isCompact) {
                            append(" · ")
                            append(recording.startMs().let { "${it.dayLabel()} ${clockRange(it, recording.endMs())}" })
                        }
                    },
                    style = if (ui.isCompact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (recording.isInProgress) {
                Tag(if (ui.isCompact) "REC" else "RECORDING NOW", color = TvColors.Live)
            } else if (comskipActive) {
                Tag(if (ui.isCompact) "Comskip…" else "Comskip evaluating…", color = TvColors.Primary)
            } else if (state.autoSkip && markers.isNotEmpty()) {
                Tag(
                    if (ui.isCompact) "Auto-skip" else "Auto-skip on · ${markers.size} breaks",
                    color = TvColors.Success,
                )
            }
        }

        // Bottom controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(
                    start = if (ui.isCompact) 16.dp else 46.dp,
                    end = if (ui.isCompact) 16.dp else 46.dp,
                    bottom = if (ui.isCompact) 12.dp else 28.dp,
                ),
        ) {
            if (state.message != null) {
                PlayerToast(text = state.message ?: "", modifier = Modifier.padding(bottom = 8.dp))
            } else if (state.activeSkip != null) {
                PlayerToast(
                    text = if (ui.isTv) "Commercials skipped · Back undoes it" else "Commercials skipped · Back undoes it",
                    accent = TvColors.Success,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            TimelineBar(
                positionMs = state.positionMs,
                durationMs = state.durationMs,
                markers = markers,
                inProgress = recording.isInProgress,
                activeSkip = state.activeSkip,
                onSeekTo = onSeekTo,
                modifier = Modifier.fillMaxWidth(),
            )
            ComskipSeekLegend(markers = markers, autoSkip = state.autoSkip, comskip = recording.comskip)
            Spacer(Modifier.height(if (ui.isCompact) 2.dp else 6.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.positionMs.coerceAtLeast(0).positionLabel(),
                    style = if (ui.isCompact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    " / " + (if (state.durationMs > 0) state.durationMs.positionLabel() else "live"),
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.weight(1f))
                if (recording.isInProgress) {
                    Text(
                        if (ui.isCompact) "Recording in progress" else "Recording in progress · seeking within recorded portion",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvColors.TextMuted,
                        maxLines = 1,
                    )
                } else if (!ui.isCompact) {
                    Text(
                        "Left/Right seek ±10s/30s while hidden · Back hides controls",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvColors.TextMuted,
                    )
                }
            }
            Spacer(Modifier.height(if (ui.isCompact) 8.dp else 12.dp))
            if (ui.isCompact) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvButton(
                            text = if (state.playing) "Pause" else "Play",
                            onClick = onTogglePlay,
                            icon = if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            focusRequester = firstFocus,
                        )
                        TvButton("−10s", { onSeek(-10_000) }, icon = Icons.Rounded.Replay10, style = TvButtonStyle.Secondary)
                        TvButton("+30s", { onSeek(30_000) }, icon = Icons.Rounded.Forward30, style = TvButtonStyle.Secondary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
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
            } else {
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
}

@Composable
private fun ComskipSeekLegend(markers: List<MarkerDto>, autoSkip: Boolean, comskip: ComskipDto?) {
    val active = comskip?.isActive == true
    if (markers.isEmpty() && !active) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            CircularProgressIndicator(
                color = TvColors.Primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (comskip?.phase == "queued") "Comskip queued — markers will appear here"
                else "Evaluating commercials — markers will appear here",
                style = MaterialTheme.typography.labelSmall,
                color = TvColors.PrimaryBright,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(TvColors.Secondary),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "${markers.size} commercial break${if (markers.size == 1) "" else "s"}",
                style = MaterialTheme.typography.labelSmall,
                color = TvColors.TextSecondary,
                maxLines = 1,
            )
            Text(
                if (autoSkip) " · auto-skip on" else " · auto-skip off",
                style = MaterialTheme.typography.labelSmall,
                color = if (autoSkip) TvColors.Success else TvColors.TextMuted,
                maxLines = 1,
            )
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
    activeSkip: MarkerDto? = null,
    onSeekTo: ((Long) -> Unit)? = null,
) {
    val ui = LocalDeviceUi.current
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    var scrub by remember { mutableStateOf<Float?>(null) }
    val shownFraction = scrub ?: fraction
    val seekEnabled = ui.isTouch && onSeekTo != null && durationMs > 0
    Box(
        modifier = modifier
            .height(if (ui.isTouch) 36.dp else 20.dp)
            .then(
                if (!seekEnabled) Modifier
                else Modifier
                    .pointerInput(durationMs, onSeekTo) {
                        detectTapGestures { pos ->
                            val f = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            onSeekTo?.invoke((f * durationMs).toLong())
                        }
                    }
                    .pointerInput(durationMs, onSeekTo) {
                        detectHorizontalDragGestures(
                            onDragStart = { pos ->
                                scrub = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                scrub = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                scrub?.let { f -> onSeekTo?.invoke((f * durationMs).toLong()) }
                                scrub = null
                            },
                            onDragCancel = { scrub = null },
                        )
                    },
            ),
    ) {
        Canvas(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(if (ui.isTouch) 22.dp else 14.dp),
        ) {
            val h = size.height
            val trackH = (if (ui.isTouch) 7.dp else 5.dp).toPx()
            val trackTop = (h - trackH) / 2f
            val radius = CornerRadius(trackH / 2f, trackH / 2f)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.16f),
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackH),
                cornerRadius = radius,
            )
            if (durationMs > 0) {
                drawRoundRect(
                    color = TvColors.Primary,
                    topLeft = Offset(0f, trackTop),
                    size = Size(shownFraction * size.width, trackH),
                    cornerRadius = radius,
                )
                // Draw commercial-break markers on top of the progress so they
                // stay visible both before and after being watched/skipped.
                val markerH = (if (ui.isTouch) 15.dp else 10.dp).toPx()
                val markerTop = (h - markerH) / 2f
                val markerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                val minMarkerW = 2.dp.toPx()
                markers.forEach { m ->
                    val startF = (m.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val endF = (m.endMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    if (endF > startF) {
                        val startX = startF * size.width
                        val endX = endF * size.width
                        val isActive = activeSkip != null && activeSkip.startMs == m.startMs && activeSkip.endMs == m.endMs
                        drawRoundRect(
                            color = if (isActive) TvColors.Success else TvColors.Secondary,
                            topLeft = Offset(startX, markerTop),
                            size = Size((endX - startX).coerceAtLeast(minMarkerW), markerH),
                            cornerRadius = markerRadius,
                        )
                        if (isActive) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.85f),
                                topLeft = Offset(startX, markerTop),
                                size = Size((endX - startX).coerceAtLeast(minMarkerW), markerH),
                                cornerRadius = markerRadius,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()),
                            )
                        }
                    }
                }
                val cx = shownFraction * size.width
                val r = if (ui.isTouch) 8.dp.toPx() else 5.dp.toPx()
                val center = Offset(cx.coerceIn(r, size.width - r), h / 2f)
                drawCircle(color = Color.White, radius = r, center = center)
                drawCircle(color = TvColors.Primary, radius = r * 0.45f, center = center)
            } else if (inProgress) {
                drawRoundRect(
                    color = TvColors.Primary,
                    topLeft = Offset(0f, trackTop),
                    size = Size(shownFraction * size.width, trackH),
                    cornerRadius = radius,
                )
            }
        }
    }
}

private tailrec fun findActivity(context: android.content.Context): android.app.Activity? = when (context) {
    is android.app.Activity -> context
    is android.content.ContextWrapper -> findActivity(context.baseContext)
    else -> null
}
