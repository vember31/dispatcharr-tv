package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.RecordingsResponse
import xyz.vember31.tv.data.SeriesRuleDto
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.data.clockLabel
import xyz.vember31.tv.data.effectivePhase
import xyz.vember31.tv.data.epochMs
import xyz.vember31.tv.data.isActive
import xyz.vember31.tv.data.isNotRun
import xyz.vember31.tv.data.lastRunMs
import xyz.vember31.tv.data.reasonLabel
import xyz.vember31.tv.data.triggerLabel
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.dayLabel
import xyz.vember31.tv.data.dateTimeLabel
import xyz.vember31.tv.data.dayTimeLabel
import xyz.vember31.tv.data.durationLabel
import xyz.vember31.tv.data.durationMs
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.resumePositionMs
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.hasSkipMarkers
import xyz.vember31.tv.data.inProgressFraction
import xyz.vember31.tv.data.isScheduled
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.positionLabel
import xyz.vember31.tv.data.timeRangeLabel
import xyz.vember31.tv.data.userMessage
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.adaptiveSafeArea
import xyz.vember31.tv.ui.components.EmptyState
import xyz.vember31.tv.ui.components.ErrorState
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.PosterArtwork
import xyz.vember31.tv.ui.components.PosterGridCard
import xyz.vember31.tv.ui.components.ProgressBar
import xyz.vember31.tv.ui.components.RecordingStateOverlay
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.components.TvConfirmDialog
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.components.heroBackdropBrush
import xyz.vember31.tv.ui.viewmodel.RecordingsViewModel

private enum class RecordingsTab(val label: String) {
    InProgress("In progress"),
    Upcoming("Upcoming"),
    Completed("Completed"),
    Series("Series rules"),
}

@Composable
fun RecordingsScreen(
    vm: RecordingsViewModel,
    profile: StoredProfile,
    focusSignal: Int,
    onOpenDetail: (Int) -> Unit,
) {
    val ui = LocalDeviceUi.current
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(RecordingsTab.InProgress) }
    val firstFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val tabRequesters = remember { RecordingsTab.entries.associateWith { FocusRequester() } }
    var focusPending by remember { mutableStateOf(true) }
    val now by produceState(nowMs()) {
        while (true) {
            delay(15_000)
            value = nowMs()
        }
    }
    var ruleDialog by remember { mutableStateOf<SeriesRuleDto?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val data = state.data

    LaunchedEffect(focusSignal) { vm.load(silent = data != null) }
    LaunchedEffect(Unit) {
        while (isActive) {
            val activeComskip = vm.state.value.data?.let { d ->
                (d.inProgress + d.completed).any { it.comskip?.isActive == true }
            } == true
            delay(if (activeComskip) 1_500 else 10_000)
            vm.load(silent = true)
        }
    }
    LaunchedEffect(focusSignal, tab) { focusPending = true }
    LaunchedEffect(focusPending, state.loading, data, tab) {
        if (focusPending && data != null) {
            delay(110)
            val hasItems = when (tab) {
                RecordingsTab.InProgress -> data.inProgress.isNotEmpty()
                RecordingsTab.Upcoming -> data.upcoming.isNotEmpty()
                RecordingsTab.Completed -> data.completed.isNotEmpty()
                RecordingsTab.Series -> data.seriesRules.isNotEmpty()
            }
            val target = if (hasItems) firstFocus else tabRequesters[tab]
            target?.focusWhenReady()
            focusPending = false
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null && data == null) {
            delay(120)
            retryFocus.focusWhenReady()
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3200)
            toast = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.padding(start = ui.horizontalPadding, end = ui.horizontalPadding, top = ui.topPadding)) {
                Text(
                    "Recordings",
                    style = if (ui.isCompact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                    color = TvColors.TextPrimary,
                )
                Text(
                    "Shared DVR library · only the owner or an admin can change a recording",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.height(if (ui.isCompact) 12.dp else 16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 8.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RecordingsTab.entries.forEach { t ->
                        val selected = t == tab
                        val count = when (t) {
                            RecordingsTab.InProgress -> data?.inProgress?.size ?: 0
                            RecordingsTab.Upcoming -> data?.upcoming?.size ?: 0
                            RecordingsTab.Completed -> data?.completed?.size ?: 0
                            RecordingsTab.Series -> data?.seriesRules?.size ?: 0
                        }
                        val label = if (count > 0 && t != RecordingsTab.Completed) "${t.label} · $count" else t.label
                        FocusableCard(
                            onClick = { tab = t },
                            shape = RoundedCornerShape(999.dp),
                            focusedScale = 1.06f,
                            background = if (selected) TvColors.Primary else TvColors.SurfaceElevated,
                            borderColor = if (selected) TvColors.Primary else TvColors.OutlineSoft,
                            focusRingColor = TvColors.PrimaryBright,
                            focusRequester = tabRequesters[t],
                            contentPadding = PaddingValues(
                                horizontal = if (ui.isCompact) 15.dp else 20.dp,
                                vertical = if (ui.isCompact) 9.dp else 10.dp,
                            ),
                        ) { focused ->
                            Text(
                                label,
                                style = if (ui.isCompact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                                color = when {
                                    selected -> Color(0xFF05101F)
                                    focused -> Color.White
                                    else -> TvColors.TextSecondary
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            when {
                state.loading && data == null -> RecordingsSkeleton()
                state.error != null && data == null -> ErrorState(
                    message = state.error ?: "Could not load recordings.",
                    modifier = Modifier.fillMaxSize(),
                    onRetry = { vm.load() },
                    retryFocusRequester = retryFocus,
                )
                data != null -> {
                    val padding = PaddingValues(
                        start = ui.horizontalPadding,
                        end = ui.horizontalPadding,
                        top = 4.dp,
                        bottom = if (ui.isCompact) 20.dp else 28.dp,
                    )
                    when (tab) {
                        RecordingsTab.InProgress -> InProgressTab(data, now, padding, firstFocus, onOpenDetail)
                        RecordingsTab.Upcoming -> UpcomingTab(data, now, padding, firstFocus, onOpenDetail)
                        RecordingsTab.Completed -> CompletedTab(data, padding, firstFocus, onOpenDetail)
                        RecordingsTab.Series -> SeriesRulesTab(
                            data = data,
                            padding = padding,
                            firstFocus = firstFocus,
                            onSelect = { ruleDialog = it },
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = toast != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 30.dp),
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

    val rd = ruleDialog
    if (rd != null) {
        var deleting by remember(rd.key) { mutableStateOf(false) }
        var deleteError by remember(rd.key) { mutableStateOf<String?>(null) }
        if (deleting) {
            TvConfirmDialog(
                title = "Delete series rule?",
                message = "“${rd.title.ifBlank { "This rule" }}” will stop recording future episodes. Existing recordings are kept.",
                confirmLabel = "Delete rule",
                onDismiss = { deleting = false },
                onConfirm = {
                    deleting = false
                    scope.launch {
                        vm.deleteSeriesRule(rd.key)
                            .onSuccess { toast = "Series rule deleted"; ruleDialog = null }
                            .onFailure { deleteError = it.userMessage() }
                    }
                },
            )
        } else {
            SeriesRuleDialog(
                rule = rd,
                error = deleteError,
                onDismiss = { ruleDialog = null; focusPending = true },
                onDelete = { deleting = true },
            )
        }
    }
}

@Composable
private fun InProgressTab(
    data: RecordingsResponse,
    now: Long,
    padding: PaddingValues,
    firstFocus: FocusRequester,
    onOpenDetail: (Int) -> Unit,
) {
    if (data.inProgress.isEmpty()) {
        EmptyState(
            title = "Nothing recording right now",
            message = "When a recording starts it appears here with live progress. You can watch from the beginning while it records.",
            icon = Icons.Rounded.FiberManualRecord,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(data.inProgress, key = { _, r -> r.id }) { index, rec ->
            InProgressCard(
                recording = rec,
                now = now,
                focusRequester = if (index == 0) firstFocus else null,
                onClick = { onOpenDetail(rec.id) },
            )
        }
    }
}

@Composable
private fun InProgressCard(
    recording: RecordingDto,
    now: Long,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val ui = LocalDeviceUi.current
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().then(if (ui.isNarrow) Modifier else Modifier.height(132.dp)),
        shape = RoundedCornerShape(22.dp),
        focusedScale = 1.025f,
        background = TvColors.Surface,
        borderColor = TvColors.Live.copy(alpha = 0.45f),
        focusRequester = focusRequester,
        contentPadding = PaddingValues(if (ui.isNarrow) 10.dp else 10.dp),
    ) { _ ->
        if (ui.isNarrow) {
            Column(modifier = Modifier.fillMaxWidth()) {
                PosterArtwork(
                    url = recording.artworkUrl ?: recording.channelLogoUrl,
                    title = recording.title,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.height(10.dp))
                InProgressInfo(recording, now, compact = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp))
            }
        } else {
            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                PosterArtwork(
                    url = recording.artworkUrl ?: recording.channelLogoUrl,
                    title = recording.title,
                    modifier = Modifier.width(196.dp).aspectRatio(16f / 9f),
                    shape = RoundedCornerShape(14.dp),
                )
                Spacer(Modifier.width(20.dp))
                InProgressInfo(recording, now, compact = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun InProgressInfo(
    recording: RecordingDto,
    now: Long,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val ui = LocalDeviceUi.current
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag(if (compact) "REC" else "RECORDING NOW", color = TvColors.Live, icon = Icons.Rounded.FiberManualRecord)
            Spacer(Modifier.width(if (compact) 8.dp else 10.dp))
            Text(
                "CH ${recording.channelNumber.ifBlank { "—" }} · ${recording.channelName}",
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = TvColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!compact) {
                recording.owner?.let { owner ->
                    Spacer(Modifier.width(10.dp))
                    Text("· ${owner.name}", style = MaterialTheme.typography.labelMedium, color = TvColors.TextMuted)
                }
            }
        }
        if (compact) {
            recording.owner?.let { owner ->
                Spacer(Modifier.height(3.dp))
                Text("Recorded by ${owner.name}", style = MaterialTheme.typography.labelSmall, color = TvColors.TextMuted)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            recording.title,
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            color = TvColors.TextPrimary,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        recording.subtitle?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = TvColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        ProgressBar(
            fraction = recording.inProgressFraction(now),
            modifier = Modifier.fillMaxWidth(if (compact) 1f else 0.8f),
            color = TvColors.Live,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            buildString {
                append("${recording.startMs().clockLabel()} – ${recording.endMs().clockLabel()} · ${recording.startMs().let { it.dayLabel() }}")
                append(" · ")
                append(if (ui.isTv) "selecting opens details & controls" else "tap for details & controls")
            },
            style = MaterialTheme.typography.labelSmall,
            color = TvColors.TextMuted,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun UpcomingTab(
    data: RecordingsResponse,
    now: Long,
    padding: PaddingValues,
    firstFocus: FocusRequester,
    onOpenDetail: (Int) -> Unit,
) {
    if (data.upcoming.isEmpty()) {
        EmptyState(
            title = "No upcoming recordings",
            message = "Open the TV guide and press OK on any future programme to record it, or record a whole series.",
            icon = Icons.Rounded.Schedule,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(data.upcoming, key = { _, r -> r.id }) { index, rec ->
            UpcomingRow(rec, now, if (index == 0) firstFocus else null) { onOpenDetail(rec.id) }
        }
    }
}

@Composable
private fun UpcomingRow(recording: RecordingDto, now: Long, focusRequester: FocusRequester?, onClick: () -> Unit) {
    val ui = LocalDeviceUi.current
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().then(if (ui.isNarrow) Modifier else Modifier.height(108.dp)),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.025f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(if (ui.isNarrow) 10.dp else 11.dp),
    ) { _ ->
        Row(
            modifier = if (ui.isNarrow) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PosterArtwork(
                url = recording.artworkUrl ?: recording.channelLogoUrl,
                title = recording.title,
                modifier = Modifier.width(if (ui.isNarrow) 112.dp else 160.dp).aspectRatio(16f / 9f),
                shape = RoundedCornerShape(13.dp),
            )
            Spacer(Modifier.width(if (ui.isNarrow) 12.dp else 18.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        recording.startMs().let { dayTimeLabel(it) },
                        style = MaterialTheme.typography.labelLarge,
                        color = TvColors.Secondary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(if (ui.isNarrow) 8.dp else 10.dp))
                    Text(
                        "CH ${recording.channelNumber.ifBlank { "—" }} · ${recording.channelName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TvColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    recording.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                    maxLines = if (ui.isNarrow) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    recording.episodeLabel()?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = TvColors.PrimaryBright)
                        Text(" · ", style = MaterialTheme.typography.labelMedium, color = TvColors.TextMuted)
                    }
                    Text(
                        "${recording.durationMs().let { d -> (0L).durationLabel(d) }}${recording.owner?.let { " · scheduled by ${it.name}" } ?: ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextSecondary,
                        maxLines = if (ui.isNarrow) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!ui.isNarrow) {
                Tag("Scheduled", color = TvColors.Secondary, icon = Icons.Rounded.Schedule)
            }
        }
    }
}

@Composable
private fun CompletedTab(
    data: RecordingsResponse,
    padding: PaddingValues,
    firstFocus: FocusRequester,
    onOpenDetail: (Int) -> Unit,
) {
    if (data.completed.isEmpty()) {
        EmptyState(
            title = "No finished recordings yet",
            message = "Completed and partial recordings land here. With comskip in mark mode, the app skips commercials automatically.",
            icon = Icons.Rounded.VideoLibrary,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    val ui = LocalDeviceUi.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = if (ui.isCompact) 150.dp else 210.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 12.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(if (ui.isCompact) 12.dp else 20.dp),
    ) {
        itemsIndexed(data.completed, key = { _, r -> r.id }) { index, rec ->
            PosterGridCard(
                recording = rec,
                onClick = { onOpenDetail(rec.id) },
                focusRequester = if (index == 0) firstFocus else null,
            )
        }
    }
}

@Composable
private fun SeriesRulesTab(
    data: RecordingsResponse,
    padding: PaddingValues,
    firstFocus: FocusRequester,
    onSelect: (SeriesRuleDto) -> Unit,
) {
    if (data.seriesRules.isEmpty()) {
        EmptyState(
            title = "No series rules yet",
            message = "Open any programme in the guide and choose “Record new episodes” or “Record all episodes”.",
            icon = Icons.Rounded.Star,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(data.seriesRules, key = { _, r -> r.key }) { index, rule ->
            SeriesRuleRow(rule, if (index == 0) firstFocus else null) { onSelect(rule) }
        }
    }
}

@Composable
private fun SeriesRuleRow(rule: SeriesRuleDto, focusRequester: FocusRequester?, onClick: () -> Unit) {
    val ui = LocalDeviceUi.current
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().then(if (ui.isNarrow) Modifier else Modifier.height(90.dp)),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.025f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(horizontal = if (ui.isNarrow) 14.dp else 18.dp, vertical = 10.dp),
    ) { _ ->
        Row(
            modifier = if (ui.isNarrow) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(if (ui.isNarrow) 38.dp else 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(TvColors.Primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Star, contentDescription = null, tint = TvColors.PrimaryBright, modifier = Modifier.size(if (ui.isNarrow) 20.dp else 22.dp))
            }
            Spacer(Modifier.width(if (ui.isNarrow) 10.dp else 14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    rule.title.ifBlank { "Title or description rule" },
                    style = MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                    maxLines = if (ui.isNarrow) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        append(if (rule.mode == "new") "New episodes only" else "All episodes")
                        append(" · title ")
                        append(
                            when (rule.titleMode) {
                                "exact" -> "matches exactly"
                                "contains" -> "contains"
                                "search" -> "word search"
                                "regex" -> "regex"
                                else -> rule.titleMode
                            },
                        )
                        if (rule.description.isNotBlank()) append(" · description filter")
                        if (rule.channelName.isNotBlank()) append(" · pinned to ${rule.channelName}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextSecondary,
                    maxLines = if (ui.isNarrow) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    rule.owner?.let { "Created by ${it.name}" } ?: "Created outside the app",
                    style = MaterialTheme.typography.labelSmall,
                    color = TvColors.TextMuted,
                )
            }
            if (!ui.isNarrow) {
                if (rule.canManage) {
                    Tag("Can manage", color = TvColors.PrimaryBright)
                } else {
                    Tag("View only", color = TvColors.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun SeriesRuleDialog(
    rule: SeriesRuleDto,
    error: String?,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val ui = LocalDeviceUi.current
    val closeFocus = remember { FocusRequester() }
    BackHandler(onBack = onDismiss)
    LaunchedEffect(Unit) {
        delay(160)
        closeFocus.focusWhenReady()
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TvColors.Overlay)
                .adaptiveSafeArea()
                .padding(
                    horizontal = when {
                        ui.isTv -> 190.dp
                        ui.isNarrow -> 16.dp
                        else -> 48.dp
                    },
                    vertical = if (ui.isTv) 20.dp else 12.dp,
                ),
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
            ) {
                Text("Series rule", style = MaterialTheme.typography.labelLarge, color = TvColors.PrimaryBright)
                Spacer(Modifier.height(4.dp))
                Text(
                    rule.title.ifBlank { "Title or description rule" },
                    style = if (ui.isCompact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                    color = TvColors.TextPrimary,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    buildString {
                        append(if (rule.mode == "new") "Records new episodes only" else "Records every episode")
                        if (rule.tvgId.isNotBlank()) append(" on ${rule.tvgId}")
                        append(". Matching: title ${rule.titleMode}")
                        if (rule.description.isNotBlank()) append(", description ${rule.descriptionMode} \"${rule.description}\"")
                        if (rule.channelName.isNotBlank()) append(". Pinned to ${rule.channelName}.")
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    rule.owner?.let { "Created by ${it.name}. Only the owner or an admin can delete it." }
                        ?: "This rule was created outside the app. Only an admin can delete it here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextMuted,
                )
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = TvColors.Live)
                }
                Spacer(Modifier.height(22.dp))
                if (ui.isNarrow) {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (rule.canManage) {
                            TvButton("Delete rule", onDelete, style = TvButtonStyle.Danger, icon = Icons.Rounded.Delete, modifier = Modifier.fillMaxWidth())
                        }
                        TvButton("Close", onDismiss, style = TvButtonStyle.Secondary, focusRequester = closeFocus, modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (rule.canManage) {
                            TvButton("Delete rule", onDelete, style = TvButtonStyle.Danger, icon = Icons.Rounded.Delete)
                        }
                        TvButton("Close", onDismiss, style = TvButtonStyle.Secondary, focusRequester = closeFocus)
                    }
                }
            }
        }
    }
}

@Composable
fun RecordingDetailOverlay(
    vm: RecordingsViewModel,
    profile: StoredProfile,
    recordingId: Int,
    onClose: () -> Unit,
    onPlay: (recordingId: Int, restart: Boolean) -> Unit,
) {
    val ui = LocalDeviceUi.current
    val state by vm.state.collectAsStateWithLifecycle()
    val data = state.data
    val recording = data?.let { d -> (d.inProgress + d.upcoming + d.completed).firstOrNull { it.id == recordingId } }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(recordingId) { vm.load(silent = vm.state.value.data != null) }
    LaunchedEffect(recordingId) {
        while (isActive) {
            val cs = vm.recordingById(recordingId)?.comskip
            delay(if (cs?.isActive == true) 1_500 else 8_000)
            vm.load(silent = true)
        }
    }
    LaunchedEffect(data, recording) {
        if (data != null && recording == null) onClose()
    }
    LaunchedEffect(recording?.id, recording?.status) {
        if (recording != null) {
            delay(180)
            firstFocus.focusWhenReady()
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2800)
            toast = null
        }
    }

    BackHandler(onBack = { if (!busy) onClose() })

    fun perform(successMessage: String, action: suspend () -> Result<Unit>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val res = action()
            busy = false
            res.onSuccess { toast = successMessage }.onFailure { error = it.userMessage() }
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
        if (recording == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TvColors.Primary)
            }
        } else if (ui.isTv) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 40.dp, vertical = 24.dp),
            ) {
                Column(modifier = Modifier.width(300.dp)) {
                    PosterArtwork(
                        url = recording.artworkUrl ?: recording.channelLogoUrl,
                        title = recording.title,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        shape = RoundedCornerShape(20.dp),
                        monogramSize = 36,
                    )
                    Spacer(Modifier.height(12.dp))
                    RecordingDetailTags(recording)
                    recording.owner?.let { owner ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Recorded by ${owner.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.TextMuted,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Original file is kept untouched in mark mode; this app skips the commercial breaks for you.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextMuted,
                    )
                }
                Spacer(Modifier.width(28.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                ) {
                    RecordingDetailMeta(recording)
                    Spacer(Modifier.height(10.dp))
                    ComskipStatusCard(recording)
                    Spacer(Modifier.height(12.dp))
                    if (error != null) {
                        Text(error ?: "", style = MaterialTheme.typography.bodyMedium, color = TvColors.Live)
                        Spacer(Modifier.height(8.dp))
                    }
                    RecordingDetailActions(
                        recording = recording,
                        busy = busy,
                        narrow = false,
                        includeClose = true,
                        firstFocus = firstFocus,
                        onPlay = { restart -> onPlay(recording.id, restart) },
                        onExtend = { minutes -> perform("Recording extended by $minutes minutes") { vm.extendRecording(recording.id, minutes) } },
                        onStop = { perform("Recording stopped") { vm.stopRecording(recording.id) } },
                        onComskip = { perform("Comskip queued") { vm.runComskip(recording.id) } },
                        onDelete = { confirmDelete = true },
                        onClose = onClose,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .adaptiveSafeArea()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Recording",
                        style = MaterialTheme.typography.labelLarge,
                        color = TvColors.PrimaryBright,
                        modifier = Modifier.weight(1f),
                    )
                    TvButton("Close", onClose, style = TvButtonStyle.Ghost, enabled = !busy)
                }
                Spacer(Modifier.height(8.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    PosterArtwork(
                        url = recording.artworkUrl ?: recording.channelLogoUrl,
                        title = recording.title,
                        modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().aspectRatio(16f / 9f),
                        shape = RoundedCornerShape(20.dp),
                        monogramSize = 36,
                    )
                }
                Spacer(Modifier.height(12.dp))
                RecordingDetailTags(recording)
                recording.owner?.let { owner ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Recorded by ${owner.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextMuted,
                    )
                }
                Spacer(Modifier.height(12.dp))
                RecordingDetailMeta(recording)
                Spacer(Modifier.height(10.dp))
                ComskipStatusCard(recording)
                Spacer(Modifier.height(12.dp))
                if (error != null) {
                    Text(error ?: "", style = MaterialTheme.typography.bodyMedium, color = TvColors.Live)
                    Spacer(Modifier.height(8.dp))
                }
                RecordingDetailActions(
                    recording = recording,
                    busy = busy,
                    narrow = ui.isNarrow,
                    includeClose = false,
                    firstFocus = firstFocus,
                    onPlay = { restart -> onPlay(recording.id, restart) },
                    onExtend = { minutes -> perform("Recording extended by $minutes minutes") { vm.extendRecording(recording.id, minutes) } },
                    onStop = { perform("Recording stopped") { vm.stopRecording(recording.id) } },
                    onComskip = { perform("Comskip queued") { vm.runComskip(recording.id) } },
                    onDelete = { confirmDelete = true },
                    onClose = onClose,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Original file is kept untouched in mark mode; this app skips the commercial breaks for you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextMuted,
                )
                Spacer(Modifier.height(24.dp))
            }
        }

        AnimatedVisibility(
            visible = toast != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 30.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(TvColors.SurfaceHigh)
                    .border(1.dp, TvColors.Primary.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                    .padding(horizontal = if (ui.isCompact) 16.dp else 24.dp, vertical = if (ui.isCompact) 10.dp else 13.dp),
            ) {
                Text(
                    toast ?: "",
                    style = if (ui.isCompact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                )
            }
        }
    }

    val rec = recording
    if (confirmDelete && rec != null) {
        TvConfirmDialog(
            title = "Delete recording?",
            message = "“${rec.title}” and its file will be removed from the shared DVR. This cannot be undone.",
            confirmLabel = "Delete permanently",
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                busy = true
                error = null
                scope.launch {
                    val res = vm.deleteRecording(rec.id)
                    busy = false
                    res.onSuccess { onClose() }.onFailure { error = it.userMessage() }
                }
            },
        )
    }
}

@Composable
private fun RecordingDetailTags(recording: RecordingDto) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when {
            recording.isInProgress -> Tag("Recording now", color = TvColors.Live, icon = Icons.Rounded.FiberManualRecord)
            recording.isScheduled() -> Tag("Scheduled", color = TvColors.Secondary, icon = Icons.Rounded.Schedule)
            recording.status == "interrupted" -> Tag("Partial recording", color = TvColors.Secondary)
            else -> Tag("Completed", color = TvColors.Success)
        }
        recording.comskip?.let { cs ->
            when {
                cs.isActive -> Tag(if (cs.phase == "queued") "Comskip queued" else "Comskip evaluating", color = TvColors.Primary)
                cs.mode == "mark" && cs.markers.isNotEmpty() -> Tag("Ad-skip · ${cs.markers.size} breaks", color = TvColors.Success)
                cs.isNotRun -> Unit
                cs.effectivePhase == "skipped" || (cs.mode == "mark" && cs.status == "completed") -> Tag("No commercials found", color = TvColors.TextSecondary)
                cs.mode == "cut" && cs.status == "completed" -> Tag("Commercials removed", color = TvColors.Success)
                cs.effectivePhase == "error" -> Tag("Comskip failed", color = TvColors.Live)
                cs.status == "recording" || cs.status.isBlank() -> Unit
                else -> Tag("Comskip ${cs.status}", color = TvColors.TextMuted)
            }
        }
    }
}

@Composable
private fun RecordingDetailMeta(recording: RecordingDto) {
    val ui = LocalDeviceUi.current
    val metaScroll = rememberScrollState()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "CH ${recording.channelNumber.ifBlank { "—" }} · ${recording.channelName}",
                style = MaterialTheme.typography.labelLarge,
                color = TvColors.PrimaryBright,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                recording.startMs().let { "${it.dayLabel()} · ${clockRange(it, recording.endMs())}" },
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextSecondary,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            recording.title,
            style = if (ui.isCompact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
            color = TvColors.TextPrimary,
        )
        recording.subtitle?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(2.dp))
            Text(it, style = MaterialTheme.typography.titleMedium, color = TvColors.TextSecondary)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = if (ui.isNarrow) Modifier.horizontalScroll(metaScroll) else Modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            recording.episodeLabel()?.let { Tag(it, color = TvColors.Primary) }
            Text(
                "${recording.durationMs().let { d -> (0L).durationLabel(d) }}${recording.owner?.let { " · ${it.name}" } ?: ""}",
                style = MaterialTheme.typography.labelMedium,
                color = TvColors.TextMuted,
            )
            recording.progress?.let { p ->
                if (p.completed) {
                    Tag("Watched", color = TvColors.TextSecondary)
                } else if (p.positionMs > 5000) {
                    Tag("Resume at ${p.positionMs.positionLabel()}", color = TvColors.PrimaryBright)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        recording.description?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = TvColors.TextSecondary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComskipStatusCard(recording: RecordingDto) {
    if (recording.isInProgress || recording.isScheduled()) return
    val ui = LocalDeviceUi.current
    val cs = recording.comskip
    val phase = cs?.effectivePhase ?: "not_run"
    val active = cs?.isActive == true
    val now by produceState(nowMs(), active) {
        while (active) {
            delay(1_000)
            value = nowMs()
        }
    }
    val accent = when {
        active -> TvColors.Primary
        phase == "completed" -> TvColors.Success
        phase == "skipped" -> TvColors.TextSecondary
        phase == "error" -> TvColors.Live
        else -> TvColors.TextMuted
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(TvColors.Surface.copy(alpha = 0.88f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(horizontal = if (ui.isCompact) 14.dp else 18.dp, vertical = if (ui.isCompact) 12.dp else 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(if (ui.isCompact) 32.dp else 38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                if (active) {
                    CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 2.5.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Rounded.ContentCut, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    when {
                        active && cs?.phase == "queued" -> "Comskip queued"
                        active -> "Evaluating commercials…"
                        phase == "completed" -> {
                            val breaks = cs?.markers?.size ?: cs?.commercials ?: 0
                            if (cs?.mode == "cut") "Commercials removed" else "Commercial breaks detected · $breaks"
                        }
                        phase == "skipped" -> "No commercials found"
                        phase == "error" -> "Comskip failed"
                        else -> "Commercial skipping"
                    },
                    style = if (ui.isCompact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    color = TvColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                val lastRun = cs?.lastRunMs()
                val trigger = cs?.triggerLabel().orEmpty()
                val detailLine = when {
                    active && cs?.phase == "queued" -> {
                        val queued = cs.queuedAt?.epochMs() ?: 0L
                        "Queued${if (queued > 0) " at ${queued.clockLabel()}" else ""} · waiting for Dispatcharr"
                    }
                    active -> {
                        val started = (cs?.startedAt ?: cs?.queuedAt)?.epochMs() ?: 0L
                        val elapsed = if (started > 0) elapsedShort((now - started).coerceAtLeast(0)) else ""
                        "Running${if (started > 0) " · started ${started.clockLabel()}" else ""}${if (elapsed.isNotEmpty()) " · $elapsed elapsed" else ""}"
                    }
                    phase == "completed" && cs?.mode == "mark" && (cs?.markers?.isNotEmpty() == true) ->
                        "Markers will appear on the seek bar and auto-skip when enabled."
                    phase == "completed" && cs?.mode == "cut" ->
                        "Dispatcharr removed the commercial segments from the file."
                    else -> cs?.reasonLabel()?.takeIf { it.isNotBlank() } ?: when (phase) {
                        "skipped" -> "Nothing to skip in this recording."
                        "error" -> "Check Dispatcharr logs for details."
                        "not_run" -> "Run comskip to detect commercial breaks for auto-skip."
                        else -> ""
                    }
                }
                if (detailLine.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(detailLine, style = MaterialTheme.typography.bodySmall, color = TvColors.TextSecondary)
                }
                val meta = buildList {
                    if (lastRun != null) add("Last run ${lastRun.dayLabel()} · ${lastRun.clockLabel()}")
                    if (trigger.isNotBlank()) add(trigger)
                    if (phase == "completed") add(if (cs?.mode == "cut") "Cut mode" else "Mark mode")
                }.joinToString(" · ")
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(meta, style = MaterialTheme.typography.labelSmall, color = accent)
                }
            }
        }
        if (active) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                color = TvColors.Primary,
                trackColor = TvColors.SurfaceHigh,
            )
        }
    }
}

private fun elapsedShort(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
    }
}

@Composable
private fun RecordingDetailActions(
    recording: RecordingDto,
    busy: Boolean,
    narrow: Boolean,
    includeClose: Boolean,
    firstFocus: FocusRequester,
    onPlay: (Boolean) -> Unit,
    onExtend: (Int) -> Unit,
    onStop: () -> Unit,
    onComskip: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val fullModifier = if (narrow) Modifier.fillMaxWidth() else Modifier
    val resume = recording.resumePositionMs()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var focusGiven = false
        fun focus(): FocusRequester? {
            if (!focusGiven) {
                focusGiven = true
                return firstFocus
            }
            return null
        }
        if (recording.playable) {
            val primaryLabel = when {
                recording.isInProgress -> "Watch from the beginning"
                resume != null -> "Resume from ${resume.positionLabel()}"
                recording.progress?.completed == true -> "Play again"
                else -> "Play recording"
            }
            TvButton(
                text = primaryLabel,
                onClick = { onPlay(false) },
                icon = Icons.Rounded.PlayArrow,
                enabled = !busy,
                focusRequester = focus(),
                modifier = fullModifier,
            )
            if (!recording.isInProgress && (resume != null || recording.progress?.completed == true)) {
                TvButton(
                    text = "Play from beginning",
                    onClick = { onPlay(true) },
                    icon = Icons.Rounded.Refresh,
                    style = TvButtonStyle.Secondary,
                    enabled = !busy,
                    modifier = fullModifier,
                )
            }
        }
        if (recording.isInProgress && recording.canManage) {
            if (narrow) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvButton(
                        "+15 minutes",
                        { onExtend(15) },
                        style = TvButtonStyle.Secondary,
                        enabled = !busy,
                        focusRequester = if (!recording.playable) focus() else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TvButton("+30 minutes", { onExtend(30) }, style = TvButtonStyle.Secondary, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    TvButton("Stop recording", onStop, style = TvButtonStyle.Danger, enabled = !busy, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvButton(
                        "+15 minutes",
                        { onExtend(15) },
                        style = TvButtonStyle.Secondary,
                        enabled = !busy,
                        focusRequester = if (!recording.playable) focus() else null,
                    )
                    TvButton("+30 minutes", { onExtend(30) }, style = TvButtonStyle.Secondary, enabled = !busy)
                    TvButton("Stop recording", onStop, style = TvButtonStyle.Danger, enabled = !busy)
                }
            }
        }
        if (!recording.isInProgress && recording.playable && recording.canManage) {
            val cs = recording.comskip
            val active = cs?.isActive == true
            val canQueue = cs == null || cs.isNotRun || cs.effectivePhase == "error"
            if (active || canQueue) {
                val label = when {
                    active && cs?.phase == "queued" -> "Comskip queued…"
                    active -> "Evaluating commercials…"
                    cs != null && cs.effectivePhase == "error" -> "Retry comskip"
                    else -> "Run comskip"
                }
                TvButton(
                    label,
                    onComskip,
                    icon = Icons.Rounded.Refresh,
                    style = TvButtonStyle.Secondary,
                    enabled = !busy && !active,
                    focusRequester = if (!recording.playable) focus() else null,
                    modifier = fullModifier,
                )
            }
        }
        if (recording.canManage) {
            TvButton(
                if (recording.isInProgress) "Stop and delete recording" else "Delete recording",
                onDelete,
                icon = Icons.Rounded.Delete,
                style = TvButtonStyle.Danger,
                enabled = !busy,
                modifier = fullModifier,
            )
        } else {
            Text(
                "Only ${recording.owner?.name ?: "the owner"} or an admin can change or delete this recording.",
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextMuted,
            )
        }
        if (includeClose) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton(
                    "Close",
                    onClose,
                    style = TvButtonStyle.Ghost,
                    enabled = !busy,
                    focusRequester = if (!recording.playable) focus() else null,
                )
                if (busy) {
                    Spacer(Modifier.width(14.dp))
                    CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun RecordingsSkeleton() {
    val ui = LocalDeviceUi.current
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = ui.horizontalPadding, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(4) {
            xyz.vember31.tv.ui.components.ShimmerBox(
                modifier = Modifier.fillMaxWidth().height(108.dp),
                shape = RoundedCornerShape(20.dp),
            )
        }
    }
}
