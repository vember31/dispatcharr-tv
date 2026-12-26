package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.GuideChannelDto
import xyz.vember31.tv.data.ProgramDto
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.data.clockLabel
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.dayLabel
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.isAiringAt
import xyz.vember31.tv.data.isFutureAt
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.progressAt
import xyz.vember31.tv.data.shortTimeLabel
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.userMessage
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.components.EmptyState
import xyz.vember31.tv.ui.components.ErrorState
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.LogoArtwork
import xyz.vember31.tv.ui.components.ShimmerBox
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.viewmodel.GuideUiState
import xyz.vember31.tv.ui.viewmodel.GuideViewModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class GuideSelection(val channel: GuideChannelDto, val program: ProgramDto)

private fun programKey(channelId: Int, p: ProgramDto): String = "$channelId|${p.id}|${p.start}"

private fun windowLabel(startMs: Long, endMs: Long): String {
    if (startMs <= 0L) return ""
    val startDay = startMs.dayLabel()
    val endDay = endMs.dayLabel()
    val startClock = startMs.clockLabel()
    val endClock = endMs.clockLabel()
    return if (startDay == endDay) "$startDay · $startClock – $endClock"
    else "$startDay $startClock – $endDay $endClock"
}

@Composable
fun GuideScreen(
    vm: GuideViewModel,
    profile: StoredProfile,
    focusSignal: Int,
    onOpenLive: (Int) -> Unit,
) {
    val ui = LocalDeviceUi.current
    val state by vm.state.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val minutePx = with(density) { (if (ui.isCompact) 3.2.dp else 4.2.dp).toPx() }
    val channelColWidth = when {
        ui.isTv -> 172.dp
        ui.isCompact -> 108.dp
        else -> 132.dp
    }
    val scope = rememberCoroutineScope()
    val scrollX = remember { Animatable(0f) }
    var laneWidthPx by remember { mutableIntStateOf(0) }
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    var initialFocusKey by remember { mutableStateOf<String?>(null) }
    var lastFocusedKey by remember { mutableStateOf<String?>(null) }
    var focusedWindowStart by remember { mutableLongStateOf(0L) }
    var nowRequest by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<GuideSelection?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val retryFocus = remember { FocusRequester() }
    val now by produceState(nowMs()) {
        while (true) {
            delay(15_000)
            value = nowMs()
        }
    }
    val totalWidthPx = if (state.endMs > state.startMs) (((state.endMs - state.startMs) / 60000f) * minutePx).roundToInt() else 0
    val maxScroll = (totalWidthPx - laneWidthPx).coerceAtLeast(0).toFloat()
    val visibleChannels = state.channels.filter { !state.programsByChannel[it.id].isNullOrEmpty() }

    fun revealProgram(p: ProgramDto) {
        if (laneWidthPx <= 0 || state.startMs <= 0L) return
        val left = ((p.startMs() - state.startMs) / 60000f) * minutePx
        val right = ((p.endMs() - state.startMs) / 60000f) * minutePx
        val current = scrollX.value
        val margin = 120f
        var target = current
        if (left < current + margin) target = left - margin
        else if (right > current + laneWidthPx - margin) target = right - laneWidthPx + margin
        target = target.coerceIn(0f, maxScroll)
        if (abs(target - current) > 2f) {
            scope.launch { scrollX.animateTo(target, tween(240, easing = FastOutSlowInEasing)) }
        }
    }

    fun pickNowProgram(): Pair<GuideChannelDto, ProgramDto>? {
        val nowAt = nowMs()
        var fallback: Pair<GuideChannelDto, ProgramDto>? = null
        for (ch in state.channels) {
            val progs = state.programsByChannel[ch.id].orEmpty()
            if (progs.isEmpty()) continue
            progs.firstOrNull { it.startMs() <= nowAt && it.endMs() > nowAt }?.let { return ch to it }
            if (fallback == null) {
                val candidate = progs.firstOrNull { it.startMs() > nowAt } ?: progs.firstOrNull()
                if (candidate != null) fallback = ch to candidate
            }
        }
        return fallback
    }

    fun targetForProgram(program: ProgramDto, startMs: Long, endMs: Long, laneWidth: Int): Float {
        if (startMs <= 0 || endMs <= startMs || laneWidth <= 0) return 0f
        val total = (((endMs - startMs) / 60000f) * minutePx).roundToInt()
        val maxS = (total - laneWidth).coerceAtLeast(0).toFloat()
        val left = ((program.startMs() - startMs) / 60000f) * minutePx
        val margin = with(density) { 14.dp.toPx() }
        return (left - margin).coerceIn(0f, maxS)
    }

    fun restoreFocus() {
        val key = lastFocusedKey ?: initialFocusKey ?: return
        scope.launch {
            delay(90)
            focusRequesters[key]?.focusWhenReady()
        }
    }

    fun onNowClick() {
        val targetStart = GuideViewModel.defaultStart(nowMs())
        if (state.loading || state.startMs != targetStart) {
            vm.goToNow()
        }
        nowRequest++
    }

    LaunchedEffect(focusSignal) {
        vm.refresh()
        val key = lastFocusedKey ?: initialFocusKey
        if (key != null) {
            delay(110)
            focusRequesters[key]?.focusWhenReady()
        }
    }

    // When a new window's programs arrive (or Now is pressed), pick the current
    // programme and scroll to its start so its title and the Now line are visible.
    LaunchedEffect(state.startMs, state.loading, state.channels, state.programsByChannel, laneWidthPx, nowRequest) {
        val forceNow = nowRequest > 0
        if (forceNow && !state.loading && state.error != null) {
            nowRequest = 0
        }
        if (!state.loading && state.startMs > 0 && laneWidthPx > 0 && (focusedWindowStart != state.startMs || forceNow)) {
            focusedWindowStart = state.startMs
            val pick = pickNowProgram()
            val key = pick?.let { programKey(it.first.id, it.second) }
            initialFocusKey = key
            lastFocusedKey = key
            val target = if (forceNow) 0f else pick?.let { targetForProgram(it.second, state.startMs, state.endMs, laneWidthPx) } ?: 0f
            runCatching { scrollX.snapTo(target) }
            if (forceNow) nowRequest = 0
            if (key != null) {
                delay(160)
                focusRequesters[key]?.focusWhenReady()
            }
        }
    }

    LaunchedEffect(laneWidthPx, state.startMs, state.endMs) {
        val current = scrollX.value
        if (current > maxScroll) runCatching { scrollX.snapTo(maxScroll) }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3200)
            toast = null
        }
    }

    LaunchedEffect(state.error) {
        if (state.error != null && state.channels.isEmpty()) {
            delay(140)
            retryFocus.focusWhenReady()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (ui.isTv) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("TV Guide", style = MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
                        Text(
                            if (state.startMs > 0) windowLabel(state.startMs, state.endMs) else "Loading guide…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TvColors.TextSecondary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        TvButton("Earlier", { vm.shiftWindow(-3) }, style = TvButtonStyle.Secondary, icon = Icons.Rounded.ChevronLeft)
                        TvButton("Now", { onNowClick() }, style = TvButtonStyle.Secondary)
                        TvButton("Later", { vm.shiftWindow(3) }, style = TvButtonStyle.Secondary, icon = Icons.Rounded.ChevronRight)
                        TvButton("Refresh", { vm.refresh() }, style = TvButtonStyle.Ghost, icon = Icons.Rounded.Refresh)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = ui.horizontalPadding, end = ui.horizontalPadding, top = ui.topPadding, bottom = 6.dp),
                ) {
                    Text(
                        "TV Guide",
                        style = if (ui.isCompact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                        color = TvColors.TextPrimary,
                    )
                    Text(
                        buildString {
                            append("Now ")
                            append(now.clockLabel())
                            if (state.startMs > 0) append(" · ${windowLabel(state.startMs, state.endMs)}")
                            else append(" · Loading guide…")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvButton("Now", { onNowClick() }, style = TvButtonStyle.Secondary)
                        TvButton("Refresh", { vm.refresh() }, style = TvButtonStyle.Ghost, icon = Icons.Rounded.Refresh)
                    }
                }
            }

            when {
                state.loading && (state.channels.isEmpty() || state.programsByChannel.isEmpty()) -> GuideSkeleton()
                state.error != null && state.channels.isEmpty() -> ErrorState(
                    message = state.error ?: "Could not load the guide.",
                    modifier = Modifier.fillMaxSize(),
                    onRetry = { vm.refresh() },
                    retryFocusRequester = retryFocus,
                )
                state.channels.isEmpty() -> EmptyState(
                    title = "No channels in the guide",
                    message = "Add channels to Dispatcharr, then refresh.",
                    modifier = Modifier.fillMaxSize(),
                    icon = Icons.Rounded.Star,
                )
                state.error != null && visibleChannels.isEmpty() -> ErrorState(
                    message = state.error ?: "Could not load the guide.",
                    modifier = Modifier.fillMaxSize(),
                    onRetry = { vm.refresh() },
                    retryFocusRequester = retryFocus,
                )
                visibleChannels.isEmpty() -> EmptyState(
                    title = "No guide data in this window",
                    message = "Your EPG source returned no programmes for these channels here. Try Refresh, or check the EPG source timezone/refresh in Dispatcharr.",
                    modifier = Modifier.fillMaxSize(),
                    icon = Icons.Rounded.Star,
                )
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (ui.isTouch) {
                                    Modifier.pointerInput(maxScroll) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                            var lastX = down.position.x
                                            var dragging = false
                                            var dragTarget = scrollX.value
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!change.pressed) break
                                                val dx = change.position.x - lastX
                                                lastX = change.position.x
                                                if (!dragging) {
                                                    val totalDx = abs(change.position.x - down.position.x)
                                                    val totalDy = abs(change.position.y - down.position.y)
                                                    if (totalDy >= viewConfiguration.touchSlop && totalDy > totalDx) {
                                                        // Vertical scroll wins; never consume or fight the LazyColumn.
                                                        break
                                                    }
                                                    if (totalDx >= viewConfiguration.touchSlop && totalDx > totalDy) {
                                                        dragging = true
                                                        dragTarget = scrollX.value
                                                    }
                                                }
                                                if (dragging) {
                                                    change.consume()
                                                    dragTarget = (dragTarget - dx).coerceIn(0f, maxScroll)
                                                    scope.launch(start = CoroutineStart.UNDISPATCHED) { scrollX.snapTo(dragTarget) }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = ui.horizontalPadding, end = ui.horizontalPadding)
                                    .height(36.dp),
                            ) {
                                Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(channelColWidth))
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clipToBounds()
                                            .onSizeChanged { laneWidthPx = it.width },
                                    ) {
                                        TimelineHeader(
                                            startMs = state.startMs,
                                            endMs = state.endMs,
                                            minutePx = minutePx,
                                            scrollX = scrollX,
                                            totalWidthPx = totalWidthPx,
                                            now = now,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            LazyColumn(
                                modifier = Modifier.fillMaxSize().padding(horizontal = ui.horizontalPadding),
                                contentPadding = PaddingValues(top = 2.dp, bottom = if (ui.isCompact) 18.dp else 24.dp),
                            ) {
                                items(visibleChannels, key = { it.id }) { channel ->
                                    val programs = state.programsByChannel[channel.id].orEmpty()
                                    GuideChannelRow(
                                        channel = channel,
                                        programs = programs,
                                        startMs = state.startMs,
                                        endMs = state.endMs,
                                        minutePx = minutePx,
                                        scrollX = scrollX,
                                        totalWidthPx = totalWidthPx,
                                        now = now,
                                        channelColWidth = channelColWidth,
                                        focusRequesters = focusRequesters,
                                        initialFocusKey = initialFocusKey,
                                        selectedKey = selected?.let { programKey(it.channel.id, it.program) },
                                        onFocused = { key, program ->
                                            lastFocusedKey = key
                                            revealProgram(program)
                                        },
                                        onClick = { program ->
                                            lastFocusedKey = programKey(channel.id, program)
                                            selected = GuideSelection(channel, program)
                                        },
                                        onTune = { channelId -> onOpenLive(channelId) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Toast
        AnimatedVisibility(
            visible = toast != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(TvColors.SurfaceHigh)
                    .border(1.dp, TvColors.Primary.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 24.dp, vertical = 13.dp),
            ) {
                Text(toast ?: "", style = MaterialTheme.typography.titleMedium, color = TvColors.TextPrimary)
            }
        }
    }

    val sel = selected
    if (sel != null) {
        GuideProgramDialog(
            selection = sel,
            now = now,
            onDismiss = {
                selected = null
                restoreFocus()
            },
            onSuccess = { message ->
                selected = null
                toast = message
                restoreFocus()
            },
            onWatch = {
                selected = null
                onOpenLive(sel.channel.id)
            },
            recordOne = { vm.recordOne(sel.channel.id, sel.program) },
            recordSeries = { mode -> vm.recordSeries(sel.program, mode, sel.channel.epgSourceId) },
            deleteRecording = { id -> vm.deleteRecording(id) },
            deleteSeriesRule = { key -> vm.deleteSeriesRule(key) },
        )
    }
}

@Composable
private fun GuideChannelRow(
    channel: GuideChannelDto,
    programs: List<ProgramDto>,
    startMs: Long,
    endMs: Long,
    minutePx: Float,
    scrollX: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    totalWidthPx: Int,
    now: Long,
    channelColWidth: androidx.compose.ui.unit.Dp,
    focusRequesters: MutableMap<String, FocusRequester>,
    initialFocusKey: String?,
    selectedKey: String?,
    onFocused: (String, ProgramDto) -> Unit,
    onClick: (ProgramDto) -> Unit,
    onTune: (Int) -> Unit,
) {
    val ui = LocalDeviceUi.current
    Row(
        modifier = Modifier.fillMaxWidth().height(74.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .width(channelColWidth)
                .then(
                    if (ui.isTouch) {
                        Modifier.clickable(onClickLabel = "Watch ${channel.name}") { onTune(channel.id) }
                    } else {
                        Modifier
                    },
                )
                .padding(end = if (ui.isCompact) 6.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogoArtwork(
                url = channel.logoUrl,
                name = channel.name,
                modifier = Modifier.size(if (ui.isCompact) 30.dp else 44.dp),
                shape = RoundedCornerShape(if (ui.isCompact) 8.dp else 10.dp),
                padding = if (ui.isCompact) 3.dp else 4.dp,
            )
            Spacer(Modifier.width(if (ui.isCompact) 6.dp else 10.dp))
            Column {
                Text(
                    channel.number.ifBlank { "—" },
                    style = if (ui.isCompact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                    color = TvColors.PrimaryBright,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    channel.name,
                    style = if (ui.isCompact) MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp)) else MaterialTheme.typography.titleSmall,
                    color = TvColors.TextPrimary,
                    maxLines = if (ui.isCompact) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clipToBounds(),
        ) {
            if (programs.isNotEmpty() && startMs > 0) {
                ProgramLane(
                    channel = channel,
                    programs = programs,
                    startMs = startMs,
                    endMs = endMs,
                    minutePx = minutePx,
                    scrollX = scrollX,
                    totalWidthPx = totalWidthPx,
                    now = now,
                    focusRequesters = focusRequesters,
                    initialFocusKey = initialFocusKey,
                    selectedKey = selectedKey,
                    onFocused = onFocused,
                    onClick = onClick,
                )
            }
        }
    }
}

@Composable
private fun ProgramLane(
    channel: GuideChannelDto,
    programs: List<ProgramDto>,
    startMs: Long,
    endMs: Long,
    minutePx: Float,
    scrollX: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    totalWidthPx: Int,
    now: Long,
    focusRequesters: MutableMap<String, FocusRequester>,
    initialFocusKey: String?,
    selectedKey: String?,
    onFocused: (String, ProgramDto) -> Unit,
    onClick: (ProgramDto) -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 5.dp.roundToPx() }
    val cardHeight = with(density) { 62.dp.roundToPx() }
    val topPad = with(density) { 6.dp.roundToPx() }
    val minWidth = with(density) { 40.dp.roundToPx() }
    val nowLinePx = with(density) { 2.dp.roundToPx() }
    val showNow = startMs > 0 && now >= startMs && now <= endMs
    val rowHeight = cardHeight + topPad * 2
    Layout(
        content = {
            programs.forEach { p ->
                val key = programKey(channel.id, p)
                val requester = focusRequesters.getOrPut(key) { FocusRequester() }
                GuideProgramCard(
                    program = p,
                    now = now,
                    windowStartMs = startMs,
                    channelId = channel.id,
                    focusRequester = requester,
                    requestInitialFocus = key == initialFocusKey,
                    onFocused = { onFocused(key, p) },
                    onClick = { onClick(p) },
                    onLongClick = { onClick(p) },
                )
            }
            if (showNow) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(TvColors.Primary.copy(alpha = 0.65f)),
                )
            }
        },
        modifier = Modifier.offset { IntOffset(-scrollX.value.roundToInt(), 0) },
    ) { measurables, _ ->
        val xs = IntArray(programs.size)
        val ws = IntArray(programs.size)
        programs.forEachIndexed { i, p ->
            val rawStart = ((p.startMs() - startMs) / 60000f) * minutePx
            val rawEnd = ((p.endMs() - startMs) / 60000f) * minutePx
            val left = maxOf(0f, rawStart)
            val right = minOf(totalWidthPx.toFloat(), rawEnd)
            xs[i] = left.roundToInt()
            ws[i] = (right - left).roundToInt().coerceAtLeast(minWidth)
        }
        val placeables = measurables.mapIndexed { i, m ->
            if (i < programs.size) {
                m.measure(Constraints.fixed(ws[i] - gapPx.coerceAtMost((ws[i] - minWidth).coerceAtLeast(0)), cardHeight))
            } else {
                m.measure(Constraints.fixed(nowLinePx, rowHeight))
            }
        }
        layout(totalWidthPx, rowHeight) {
            placeables.forEachIndexed { i, placeable ->
                if (i < programs.size) {
                    placeable.place(xs[i], topPad)
                } else if (showNow) {
                    val nowX = (((now - startMs) / 60000f) * minutePx).roundToInt()
                    placeable.place(nowX, 0)
                }
            }
        }
    }
}

@Composable
private fun GuideProgramCard(
    program: ProgramDto,
    now: Long,
    windowStartMs: Long,
    channelId: Int,
    focusRequester: FocusRequester,
    requestInitialFocus: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit = onClick,
) {
    val airing = program.isAiringAt(now)
    val ended = program.endMs() <= now
    val recording = program.recording
    val rule = program.seriesRule
    val bg = when {
        recording?.status == "recording" -> Color(0xFF3A1A24)
        airing -> Color(0xFF172B4C)
        ended -> TvColors.Surface.copy(alpha = 0.65f)
        else -> TvColors.SurfaceElevated
    }
    FocusableCard(
        onClick = onClick,
        onClickLong = onLongClick,
        shape = RoundedCornerShape(11.dp),
        focusedScale = 1.035f,
        focusRingColor = TvColors.PrimaryBright,
        background = bg,
        borderColor = if (recording != null) TvColors.Live.copy(alpha = 0.5f) else TvColors.OutlineSoft,
        focusRequester = focusRequester,
        onFocused = onFocused,
        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            if (airing) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(program.progressAt(now))
                        .background(TvColors.Primary.copy(alpha = 0.22f)),
                )
            }
            Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = program.title.ifBlank { "Untitled" },
                        style = MaterialTheme.typography.titleSmall,
                        color = if (ended) TvColors.TextSecondary else TvColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (recording != null) {
                        Icon(
                            Icons.Rounded.FiberManualRecord,
                            contentDescription = "Recording",
                            tint = if (recording.status == "recording") TvColors.Live else TvColors.Secondary,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    if (rule != null) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Rounded.Star,
                            contentDescription = "Series rule",
                            tint = TvColors.PrimaryBright,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        maxOf(program.startMs(), windowStartMs).shortTimeLabel(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ended) TvColors.TextMuted else TvColors.TextSecondary,
                        maxLines = 1,
                    )
                    program.episodeLabel()?.let { ep ->
                        Spacer(Modifier.width(6.dp))
                        Text(ep, style = MaterialTheme.typography.labelSmall, color = TvColors.TextMuted, maxLines = 1)
                    }
                    if (program.isNew) {
                        Spacer(Modifier.width(6.dp))
                        Text("NEW", style = MaterialTheme.typography.labelSmall, color = TvColors.Success, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineHeader(
    startMs: Long,
    endMs: Long,
    minutePx: Float,
    scrollX: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    totalWidthPx: Int,
    now: Long,
) {
    if (startMs <= 0 || endMs <= startMs) return
    val density = LocalDensity.current
    val zone = ZoneId.systemDefault()
    val lineWidthPx = with(density) { 2.dp.roundToPx() }
    val dotSizePx = with(density) { 10.dp.roundToPx() }
    val showNow = now >= startMs && now <= endMs
    val ticks = remember(startMs, endMs) {
        val list = mutableListOf<Pair<Long, String>>()
        val startZ = startMs.instantAt(zone)
        val firstHour = startZ.plusHours(1).withMinute(0).withSecond(0).withNano(0)
        var cursor = firstHour.toInstant().toEpochMilli()
        if (cursor - 60 * 60 * 1000L >= startMs) cursor -= 60 * 60 * 1000L
        while (cursor < endMs) {
            val z = cursor.instantAt(zone)
            val label = z.format(DateTimeFormatter.ofPattern("h a", Locale.US))
            list.add(cursor to label)
            cursor += 60 * 60 * 1000L
        }
        list
    }
    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
        Layout(
            content = {
                ticks.forEach { (_, label) ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = TvColors.TextSecondary,
                        maxLines = 1,
                    )
                }
                if (showNow) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(TvColors.Primary),
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(TvColors.Primary),
                    )
                }
            },
            modifier = Modifier.offset { IntOffset(-scrollX.value.roundToInt(), 0) },
        ) { measurables, constraints ->
            val tickCount = ticks.size
            val xs = ticks.map { ((it.first - startMs) / 60000f * minutePx).roundToInt() + 8 }
            val headerHeight = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
            val placeables = measurables.mapIndexed { i, m ->
                when {
                    i < tickCount -> m.measure(Constraints())
                    i == tickCount -> m.measure(Constraints.fixed(lineWidthPx, headerHeight))
                    else -> m.measure(Constraints.fixed(dotSizePx, dotSizePx))
                }
            }
            layout(totalWidthPx, headerHeight) {
                placeables.forEachIndexed { i, p ->
                    when {
                        i < tickCount -> p.place(xs.getOrElse(i) { 0 }, 0)
                        i == tickCount -> {
                            val nowX = (((now - startMs) / 60000f) * minutePx).roundToInt()
                            p.place(nowX, 0)
                        }
                        else -> {
                            val nowX = (((now - startMs) / 60000f) * minutePx).roundToInt()
                            p.place(nowX - dotSizePx / 2, 0)
                        }
                    }
                }
            }
        }
    }
}

private fun Long.instantAt(zone: ZoneId) = java.time.Instant.ofEpochMilli(this).atZone(zone)

@Composable
private fun GuideSkeleton() {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShimmerBox(Modifier.width(180.dp).height(20.dp))
            Spacer(Modifier.weight(1f))
            ShimmerBox(Modifier.width(900.dp).height(20.dp))
        }
        Spacer(Modifier.height(16.dp))
        repeat(7) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ShimmerBox(Modifier.size(44.dp), shape = RoundedCornerShape(10.dp))
                Spacer(Modifier.width(10.dp))
                ShimmerBox(Modifier.width(120.dp).height(18.dp))
                Spacer(Modifier.width(18.dp))
                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ShimmerBox(Modifier.weight(1.3f).height(56.dp), shape = RoundedCornerShape(11.dp))
                    ShimmerBox(Modifier.weight(0.8f).height(56.dp), shape = RoundedCornerShape(11.dp))
                    ShimmerBox(Modifier.weight(1.1f).height(56.dp), shape = RoundedCornerShape(11.dp))
                    ShimmerBox(Modifier.weight(0.9f).height(56.dp), shape = RoundedCornerShape(11.dp))
                }
            }
        }
    }
}

@Composable
private fun GuideProgramDialog(
    selection: GuideSelection,
    now: Long,
    onDismiss: () -> Unit,
    onSuccess: (String) -> Unit,
    onWatch: () -> Unit,
    recordOne: suspend () -> Result<Unit>,
    recordSeries: suspend (String) -> Result<Unit>,
    deleteRecording: suspend (Int) -> Result<Unit>,
    deleteSeriesRule: suspend (String) -> Result<Unit>,
) {
    val channel = selection.channel
    val program = selection.program
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val airing = program.isAiringAt(now)
    val future = program.isFutureAt(now)
    val canRecordOne = future && program.recording == null
    val recording = program.recording
    val rule = program.seriesRule

    fun perform(successMessage: String, action: suspend () -> Result<Unit>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val result = action()
            busy = false
            result.onSuccess { onSuccess(successMessage) }.onFailure { error = it.userMessage() }
        }
    }

    LaunchedEffect(Unit) {
        delay(180)
        firstFocus.focusWhenReady()
    }

    val ui = LocalDeviceUi.current
    val btnModifier = if (ui.isNarrow) Modifier.fillMaxWidth() else Modifier
    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TvColors.Overlay)
                .adaptiveSafeArea()
                .padding(
                    horizontal = when {
                        ui.isTv -> 96.dp
                        ui.isNarrow -> 12.dp
                        else -> 32.dp
                    },
                    vertical = if (ui.isTv) 20.dp else 12.dp,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .clip(RoundedCornerShape(if (ui.isCompact) 22.dp else 26.dp))
                    .background(TvColors.Surface)
                    .border(1.dp, TvColors.Outline, RoundedCornerShape(if (ui.isCompact) 22.dp else 26.dp))
                    .verticalScroll(scroll)
                    .padding(
                        horizontal = if (ui.isCompact) 18.dp else 26.dp,
                        vertical = if (ui.isCompact) 16.dp else 20.dp,
                    ),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LogoArtwork(
                        url = channel.logoUrl,
                        name = channel.name,
                        modifier = Modifier.size(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        padding = 4.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "CH ${channel.number.ifBlank { "—" }} · ${channel.name}",
                            style = MaterialTheme.typography.labelLarge,
                            color = TvColors.PrimaryBright,
                        )
                        Text(
                            clockRange(program.startMs(), program.endMs()) + " · " + ((program.endMs() - program.startMs()) / 60000L).let { m ->
                                if (m >= 60) "${m / 60}h ${m % 60}m" else "${m}m"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.TextSecondary,
                        )
                    }
                    if (airing) Tag("ON NOW", color = TvColors.Live)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    program.title.ifBlank { "Untitled" },
                    style = if (ui.isCompact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                    color = TvColors.TextPrimary,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    program.episodeLabel()?.let { Tag(it, color = TvColors.Primary) }
                    if (program.isNew) Tag("NEW", color = TvColors.Success)
                    if (program.isLive) Tag("LIVE", color = TvColors.Live)
                    if (program.isPremiere) Tag("PREMIERE", color = TvColors.Secondary)
                    if (program.isFinale) Tag("FINALE", color = TvColors.Secondary)
                    recording?.let {
                        Tag(
                            when (it.status) {
                                "recording" -> "Recording now"
                                "scheduled" -> "Scheduled to record"
                                else -> "Recorded"
                            },
                            color = if (it.status == "recording") TvColors.Live else TvColors.Secondary,
                        )
                    }
                    rule?.let {
                        Tag(
                            if (it.mode == "new") "Series rule · new episodes" else "Series rule · all episodes",
                            color = TvColors.PrimaryBright,
                        )
                    }
                }
                program.subtitle?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.titleMedium, color = TvColors.TextPrimary)
                }
                program.description?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TvColors.TextSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))

                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    var assignedFirst = false
                    fun nextFocus(): FocusRequester? {
                        if (!assignedFirst) {
                            assignedFirst = true
                            return firstFocus
                        }
                        return null
                    }
                    if (airing) {
                        TvButton(
                            text = "Watch ${channel.name} live",
                            onClick = onWatch,
                            enabled = !busy,
                            focusRequester = nextFocus(),
                            modifier = btnModifier,
                        )
                    }
                    if (canRecordOne) {
                        TvButton(
                            text = if (airing) "Record this episode" else "Record this episode",
                            onClick = { perform("Recording scheduled") { recordOne() } },
                            icon = Icons.Rounded.FiberManualRecord,
                            enabled = !busy,
                            style = if (airing) TvButtonStyle.Secondary else TvButtonStyle.Primary,
                            focusRequester = nextFocus(),
                            modifier = btnModifier,
                        )
                    }
                    if (rule == null && future && program.title.isNotBlank()) {
                        TvButton(
                            text = "Record new episodes",
                            onClick = { perform("Series rule saved") { recordSeries("new") } },
                            icon = Icons.Rounded.Star,
                            enabled = !busy,
                            style = TvButtonStyle.Secondary,
                            focusRequester = nextFocus(),
                            modifier = btnModifier,
                        )
                        TvButton(
                            text = "Record all episodes",
                            onClick = { perform("Series rule saved") { recordSeries("all") } },
                            icon = Icons.Rounded.Star,
                            enabled = !busy,
                            style = TvButtonStyle.Secondary,
                            focusRequester = nextFocus(),
                            modifier = btnModifier,
                        )
                    }
                    if (rule != null && rule.canManage) {
                        if (rule.mode != "new") {
                            TvButton(
                                text = "Change series rule to new episodes",
                                onClick = { perform("Series rule updated") { recordSeries("new") } },
                                enabled = !busy,
                                style = TvButtonStyle.Secondary,
                                focusRequester = nextFocus(),
                            modifier = btnModifier,
                            )
                        }
                        if (rule.mode != "all") {
                            TvButton(
                                text = "Change series rule to all episodes",
                                onClick = { perform("Series rule updated") { recordSeries("all") } },
                                enabled = !busy,
                                style = TvButtonStyle.Secondary,
                                focusRequester = nextFocus(),
                            modifier = btnModifier,
                            )
                        }
                        TvButton(
                            text = "Remove series rule",
                            onClick = { perform("Series rule removed") { deleteSeriesRule(rule.key) } },
                            enabled = !busy,
                            style = TvButtonStyle.Danger,
                            focusRequester = nextFocus(),
                            modifier = btnModifier,
                        )
                    }
                    if (recording != null && recording.canManage) {
                        TvButton(
                            text = if (recording.status == "recording") "Stop recording" else "Remove recording",
                            onClick = { perform("Recording removed") { deleteRecording(recording.id) } },
                            enabled = !busy,
                            style = TvButtonStyle.Danger,
                            focusRequester = nextFocus(),
                            modifier = btnModifier,
                        )
                    }
                    if (recording != null && !recording.canManage) {
                        Text(
                            "This recording was scheduled by another viewer. Only its owner or an admin can change it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.TextMuted,
                        )
                    }
                    if (rule != null && !rule.canManage) {
                        Text(
                            "This series rule belongs to another viewer. Only its owner or an admin can change it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.TextMuted,
                        )
                    }
                    if (error != null) {
                        Text(error!!, style = MaterialTheme.typography.bodyMedium, color = TvColors.Live)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TvButton(
                            text = "Close",
                            onClick = onDismiss,
                            enabled = !busy,
                            style = TvButtonStyle.Ghost,
                            focusRequester = nextFocus(),
                        )
                        if (busy) {
                            Spacer(Modifier.width(14.dp))
                            CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
