package xyz.vember31.tv.ui.player

import xyz.vember31.tv.ui.components.focusWhenReady
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.vember31.tv.AppViewModel
import xyz.vember31.tv.TvApplication
import xyz.vember31.tv.data.ChannelDto
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.progressAt
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.LogoArtwork
import xyz.vember31.tv.ui.components.ProgressBar
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.PlayerToast
import xyz.vember31.tv.ui.theme.TvColors
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.max

@Composable
fun LivePlayerScreen(
    appVm: AppViewModel,
    channelId: Int,
    onExit: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as TvApplication
    val ui = LocalDeviceUi.current
    val vm: LivePlayerViewModel = remember { LivePlayerViewModel(app, channelId) }
    DisposableEffect(Unit) {
        onDispose { vm.release() }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val channel = state.currentChannel

    var overlayVisible by remember { mutableStateOf(false) }
    var zapToastVisible by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val overlayFirstAction = remember { FocusRequester() }
    val errorRetryFocus = remember { FocusRequester() }

    val view = LocalView.current
    val activity = remember(view) { view.context.findActivity() }
    DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!ui.isTv) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            val controller = activity?.let { WindowInsetsControllerCompat(it.window, it.window.decorView) }
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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
    LaunchedEffect(state.currentChannelId) {
        if (state.currentChannelId != null) {
            zapToastVisible = true
            delay(2600)
            zapToastVisible = false
        }
    }
    LaunchedEffect(overlayVisible) {
        if (overlayVisible) {
            delay(90)
            overlayFirstAction.focusWhenReady()
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            overlayVisible = false
            delay(180)
            errorRetryFocus.focusWhenReady()
        } else if (!overlayVisible) {
            // Initial tune or recovery after a failed tune: make sure the
            // full-screen player surface owns focus for D-pad shortcuts.
            delay(80)
            rootFocus.focusWhenReady()
        }
    }
    LaunchedEffect(state.message) {
        if (state.message != null) {
            delay(2600)
            vm.clearMessage()
        }
    }

    val scope = rememberCoroutineScope()
    fun hideOverlay() {
        overlayVisible = false
        scope.launch { rootFocus.focusWhenReady() }
    }

    fun showOverlay() {
        overlayVisible = true
    }

    BackHandler {
        if (overlayVisible && state.error == null) {
            hideOverlay()
        } else {
            onExit()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .onPreviewKeyEvent { event ->
                val down = event.type == KeyEventType.KeyDown
                if (state.error != null) return@onPreviewKeyEvent false
                val key = event.key
                if (overlayVisible) {
                    when (key) {
                        Key.Back, Key.Escape -> {
                            if (down) hideOverlay()
                            true
                        }
                        Key.ChannelUp, Key.ChannelDown -> {
                            if (down) vm.zap(if (key == Key.ChannelUp) 1 else -1)
                            true
                        }
                        else -> false
                    }
                } else {
                    when (key) {
                        Key.DirectionUp, Key.ChannelUp -> {
                            if (down) vm.zap(-1)
                            true
                        }
                        Key.DirectionDown, Key.ChannelDown -> {
                            if (down) vm.zap(1)
                            true
                        }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                            if (down) showOverlay()
                            true
                        }
                        Key.Back, Key.Escape -> {
                            if (down) onExit()
                            true
                        }
                        Key.MediaPlayPause, Key.MediaPlay -> {
                            if (down) {
                                vm.player.playWhenReady = true
                            }
                            true
                        }
                        Key.MediaPause -> {
                            if (down) vm.player.playWhenReady = false
                            true
                        }
                        else -> false
                    }
                }
            }
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setKeepContentOnPlayerReset(true)
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    player = vm.player
                }
            },
            update = { view ->
                if (view.player !== vm.player) view.player = vm.player
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (ui.isTouch) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.error, overlayVisible) {
                        detectTapGestures(onTap = {
                            when {
                                state.error != null -> Unit
                                overlayVisible -> hideOverlay()
                                else -> showOverlay()
                            }
                        })
                    },
            )
            if (!overlayVisible && state.error == null) {
                PlayerBackButton(
                    onClick = onExit,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .adaptiveSafeArea()
                        .padding(start = 12.dp, top = 12.dp),
                )
            }
        }

        // Top-left channel / programme info toast while zapping
        AnimatedVisibility(
            visible = zapToastVisible && !overlayVisible && state.error == null && channel != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart).adaptiveSafeArea().padding(
                start = if (ui.isTouch) 68.dp else 46.dp,
                top = if (ui.isTouch) 12.dp else 34.dp,
            ),
        ) {
            if (channel != null) {
                ChannelZapToast(channel = channel, tuning = state.tuning, message = state.message)
            }
        }

        if (state.tuning && state.error == null) {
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
                    Text(
                        "Tuning ${channel?.name ?: "channel"}…",
                        style = MaterialTheme.typography.titleMedium,
                        color = TvColors.TextPrimary,
                    )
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

        if (state.message != null && !overlayVisible) {
            PlayerToast(text = state.message ?: "", modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 44.dp))
        }

        if (overlayVisible && state.error == null && channel != null) {
            LiveOverlay(
                state = state,
                channel = channel,
                firstActionFocus = overlayFirstAction,
                onRecordToggle = vm::recordOrCancelCurrentProgram,
                onFavoriteToggle = vm::toggleFavorite,
                onHide = { hideOverlay() },
                onBack = onExit,
                onPickChannel = { index ->
                    hideOverlay()
                    vm.tuneByIndex(index)
                },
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
                        if (channel != null) "Couldn't play ${channel.name}" else "Couldn't play this channel",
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
                                onClick = { vm.retry() },
                                icon = Icons.Rounded.Refresh,
                                focusRequester = errorRetryFocus,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TvButton("Back", onExit, style = TvButtonStyle.Secondary, modifier = Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvButton(
                                text = "Try again",
                                onClick = { vm.retry() },
                                icon = Icons.Rounded.Refresh,
                                focusRequester = errorRetryFocus,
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
private fun ChannelZapToast(channel: ChannelDto, tuning: Boolean, message: String?) {
    val ui = LocalDeviceUi.current
    Column(
        modifier = Modifier
            .then(if (ui.isTv) Modifier.width(680.dp) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(TvColors.Surface.copy(alpha = 0.96f), TvColors.SurfaceElevated.copy(alpha = 0.9f)),
                ),
            )
            .border(1.dp, TvColors.Outline, RoundedCornerShape(24.dp))
            .padding(
                horizontal = if (ui.isCompact) 14.dp else 22.dp,
                vertical = if (ui.isCompact) 12.dp else 18.dp,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoArtwork(
                url = channel.logoUrl,
                name = channel.name,
                modifier = Modifier.size(if (ui.isCompact) 44.dp else 58.dp),
                shape = RoundedCornerShape(14.dp),
                padding = 5.dp,
            )
            Spacer(Modifier.width(if (ui.isCompact) 10.dp else 16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "CH ${channel.number.ifBlank { "—" }}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TvColors.PrimaryBright,
                        fontWeight = FontWeight.Bold,
                    )
                    if (channel.favorite) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = TvColors.Secondary, modifier = Modifier.size(14.dp))
                    }
                    if (tuning) {
                        Spacer(Modifier.width(10.dp))
                        Text("Tuning…", style = MaterialTheme.typography.labelSmall, color = TvColors.TextMuted)
                    }
                }
                Text(
                    channel.name,
                    style = if (ui.isCompact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    color = TvColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val now = channel.now
        if (now != null) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(now.title, style = MaterialTheme.typography.titleLarge, color = TvColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                now.episodeLabel()?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = TvColors.PrimaryBright)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    clockRange(now.startMs(), now.endMs()),
                    style = MaterialTheme.typography.labelMedium,
                    color = TvColors.TextSecondary,
                )
            }
            Spacer(Modifier.height(8.dp))
            ProgressBar(fraction = now.progressAt(xyz.vember31.tv.data.nowMs()), modifier = Modifier.fillMaxWidth(), height = 4.dp, color = TvColors.Primary)
        } else if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
        }
    }
}

@Composable
private fun LiveOverlay(
    state: LivePlayerUiState,
    channel: ChannelDto,
    firstActionFocus: FocusRequester,
    onRecordToggle: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onHide: () -> Unit,
    onBack: () -> Unit,
    onPickChannel: (Int) -> Unit,
) {
    val ui = LocalDeviceUi.current
    val now = channel.now
    val listing = state.recording
    val channelRowState = rememberLazyListState(initialFirstVisibleItemIndex = max(0, state.currentIndex - 1))
    Box(modifier = Modifier.fillMaxSize().adaptiveSafeArea()) {
        // Top info scrim
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .background(Brush.verticalGradient(listOf(Color(0xF2070A12), Color(0x80070A12), Color.Transparent)))
                .align(Alignment.TopCenter),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(
                    start = if (ui.isCompact) 16.dp else 46.dp,
                    end = if (ui.isCompact) 16.dp else 46.dp,
                    top = if (ui.isCompact) 14.dp else 30.dp,
                ),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayerBackButton(onClick = onBack)
                Spacer(Modifier.width(if (ui.isCompact) 10.dp else 14.dp))
                LogoArtwork(
                    url = channel.logoUrl,
                    name = channel.name,
                    modifier = Modifier.size(if (ui.isCompact) 44.dp else 64.dp),
                    shape = RoundedCornerShape(16.dp),
                    padding = 5.dp,
                )
                Spacer(Modifier.width(if (ui.isCompact) 10.dp else 16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "CH ${channel.number.ifBlank { "—" }} · ${channel.name}",
                            style = MaterialTheme.typography.labelLarge,
                            color = TvColors.PrimaryBright,
                            fontWeight = FontWeight.Bold,
                        )
                        if (channel.favorite) {
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = TvColors.Secondary, modifier = Modifier.size(14.dp))
                        }
                    }
                    if (now != null) {
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                now.title,
                                style = if (ui.isCompact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                                color = TvColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            now.episodeLabel()?.let {
                                Spacer(Modifier.width(10.dp))
                                Tag(it, color = TvColors.Primary)
                            }
                            if (now.isNew) {
                                Spacer(Modifier.width(8.dp))
                                Tag("NEW", color = TvColors.Success)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${clockRange(now.startMs(), now.endMs())} · ${now.progressAt(xyz.vember31.tv.data.nowMs()).let { p -> "${(p * 100).toInt()}% through" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TvColors.TextSecondary,
                            )
                            if (!ui.isCompact) {
                                channel.next?.let { nxt ->
                                    Spacer(Modifier.width(14.dp))
                                    Text(
                                        "Next · ${nxt.title}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TvColors.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        ProgressBar(fraction = now.progressAt(xyz.vember31.tv.data.nowMs()), modifier = Modifier.fillMaxWidth(0.66f), height = 4.dp, color = TvColors.PrimaryBright)
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Text("Live channel · no guide data", style = MaterialTheme.typography.titleMedium, color = TvColors.TextSecondary)
                    }
                }
                Tag("LIVE", color = TvColors.Live)
            }
        }

        // Bottom controls scrim
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.5f)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0xCC070A12), 1f to Color(0xFA070A12)))
                .align(Alignment.BottomCenter),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(
                    start = if (ui.isCompact) 16.dp else 46.dp,
                    end = if (ui.isCompact) 16.dp else 46.dp,
                    bottom = if (ui.isCompact) 12.dp else 26.dp,
                ),
        ) {
            if (state.message != null) {
                PlayerToast(text = state.message, modifier = Modifier.padding(bottom = 10.dp))
            }
            val recordLabel = when {
                state.recordingBusy -> "Working…"
                listing == null -> "Record this episode"
                listing.canManage -> "Cancel recording"
                else -> "Scheduled by ${listing.owner?.name ?: "another viewer"}"
            }
            val favoriteLabel = if (channel.favorite) "Remove favourite" else "Add favourite"
            if (ui.isNarrow) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(
                        text = recordLabel,
                        onClick = onRecordToggle,
                        icon = Icons.Rounded.FiberManualRecord,
                        style = when {
                            listing != null && listing.canManage -> TvButtonStyle.Danger
                            listing != null -> TvButtonStyle.Secondary
                            else -> TvButtonStyle.Primary
                        },
                        enabled = !state.recordingBusy,
                        focusRequester = firstActionFocus,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton(
                            text = favoriteLabel,
                            onClick = onFavoriteToggle,
                            icon = if (channel.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            style = TvButtonStyle.Secondary,
                            modifier = Modifier.weight(1f),
                        )
                        TvButton(
                            text = "Hide",
                            onClick = onHide,
                            style = TvButtonStyle.Ghost,
                        )
                    }
                }
            } else {
                Row(
                    modifier = if (ui.isTouch) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier,
                    horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvButton(
                        text = recordLabel,
                        onClick = onRecordToggle,
                        icon = Icons.Rounded.FiberManualRecord,
                        style = when {
                            listing != null && listing.canManage -> TvButtonStyle.Danger
                            listing != null -> TvButtonStyle.Secondary
                            else -> TvButtonStyle.Primary
                        },
                        enabled = !state.recordingBusy,
                        focusRequester = firstActionFocus,
                    )
                    TvButton(
                        text = favoriteLabel,
                        onClick = onFavoriteToggle,
                        icon = if (channel.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        style = TvButtonStyle.Secondary,
                    )
                    TvButton(
                        text = if (ui.isCompact) "Hide" else "Hide controls",
                        onClick = onHide,
                        style = TvButtonStyle.Ghost,
                    )
                }
            }
            Spacer(Modifier.height(if (ui.isCompact) 8.dp else 14.dp))
            Text(
                "Channel list",
                style = MaterialTheme.typography.labelMedium,
                color = TvColors.TextMuted,
            )
            Spacer(Modifier.height(6.dp))
            LazyRow(
                state = channelRowState,
                horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 8.dp else 10.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                itemsIndexed(state.channels, key = { _, c -> c.id }) { index, ch ->
                    val isCurrent = ch.id == state.currentChannelId
                    FocusableCard(
                        onClick = { onPickChannel(index) },
                        modifier = Modifier.width(if (ui.isCompact) 150.dp else 174.dp).height(if (ui.isCompact) 64.dp else 74.dp),
                        shape = RoundedCornerShape(14.dp),
                        focusedScale = 1.07f,
                        background = if (isCurrent) Color(0xFF16325C) else TvColors.SurfaceElevated,
                        borderColor = if (isCurrent) TvColors.Primary.copy(alpha = 0.6f) else TvColors.OutlineSoft,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) { _ ->
                        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            LogoArtwork(
                                url = ch.logoUrl,
                                name = ch.name,
                                modifier = Modifier.size(if (ui.isCompact) 36.dp else 44.dp),
                                shape = RoundedCornerShape(10.dp),
                                padding = 4.dp,
                            )
                            Spacer(Modifier.width(if (ui.isCompact) 8.dp else 10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    ch.number.ifBlank { "—" },
                                    style = if (ui.isCompact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                                    color = TvColors.PrimaryBright,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    ch.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TvColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
