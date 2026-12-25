package xyz.vember31.tv.ui.screens

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.vember31.tv.data.ProgramDto
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.SearchChannelDto
import xyz.vember31.tv.data.SearchProgramDto
import xyz.vember31.tv.data.SearchResponse
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.dayLabel
import xyz.vember31.tv.data.dayTimeLabel
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.isAiringAt
import xyz.vember31.tv.data.isFutureAt
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.timeRange
import xyz.vember31.tv.data.userMessage
import xyz.vember31.tv.ui.components.EmptyState
import xyz.vember31.tv.ui.components.ErrorState
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.LiveChannelCard
import xyz.vember31.tv.ui.components.RecordingLandscapeCard
import xyz.vember31.tv.ui.components.SectionHeader
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
import xyz.vember31.tv.ui.components.TvInputDialog
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.viewmodel.SearchViewModel

@Composable
fun SearchScreen(
    vm: SearchViewModel,
    focusSignal: Int,
    onOpenLive: (Int) -> Unit,
    onOpenDetail: (Int) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var selectedProgram by remember { mutableStateOf<SearchProgramDto?>(null) }
    val searchFocus = remember { FocusRequester() }
    val resultsFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    var focusPending by remember { mutableStateOf(false) }
    val now by produceState(nowMs()) {
        while (true) {
            delay(20_000)
            value = nowMs()
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!text.isNullOrBlank()) vm.submit(text) else toast = "Didn't catch that. Try again or type your search."
        }
    }

    fun launchVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Search channels, programmes and recordings")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            toast = "Voice search isn't available on this device. Use the on-screen keyboard."
        } catch (_: Exception) {
            toast = "Voice search isn't available right now."
        }
    }

    LaunchedEffect(focusSignal) {
        if (state.query.isBlank()) {
            delay(120)
            runCatching { searchFocus.requestFocus() }
        } else {
            vm.refresh()
            focusPending = true
        }
    }
    LaunchedEffect(state.loading, state.results) {
        if (!state.loading && state.results != null) focusPending = true
    }
    LaunchedEffect(focusPending, state.results, state.loading) {
        if (focusPending && !state.loading) {
            val res = state.results
            val hasResults = res != null && (res.channels.isNotEmpty() || res.programs.isNotEmpty() || res.recordings.isNotEmpty())
            delay(110)
            runCatching { if (hasResults) resultsFocus.requestFocus() else searchFocus.requestFocus() }
            focusPending = false
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            delay(130)
            runCatching { retryFocus.requestFocus() }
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
            Column(modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp)) {
                Text("Search", style = MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
                Text(
                    "Live channels, the 7-day guide and your recordings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton(
                        text = if (state.query.isBlank()) "Type to search" else "Edit “${state.query.take(28)}”",
                        onClick = { editing = true },
                        icon = Icons.Rounded.Search,
                        focusRequester = searchFocus,
                    )
                    TvButton(
                        text = "Voice search",
                        onClick = { launchVoice() },
                        icon = Icons.Rounded.Mic,
                        style = TvButtonStyle.Secondary,
                    )
                    if (state.query.isNotBlank()) {
                        TvButton(
                            text = "Clear",
                            onClick = { vm.clear() },
                            icon = Icons.Rounded.Clear,
                            style = TvButtonStyle.Ghost,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            when {
                state.query.isBlank() -> EmptyState(
                    title = "What do you want to watch?",
                    message = "Search live channels, programmes in the guide, and your DVR recordings.\nUse the mic on your remote or type with the on-screen keyboard.",
                    icon = Icons.Rounded.Search,
                    modifier = Modifier.fillMaxSize(),
                )
                state.loading && state.results == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(14.dp))
                        Text("Searching for “${state.query}”…", style = MaterialTheme.typography.bodyLarge, color = TvColors.TextSecondary)
                    }
                }
                state.error != null -> ErrorState(
                    message = state.error ?: "Search failed.",
                    modifier = Modifier.fillMaxSize(),
                    onRetry = { vm.refresh() },
                    retryFocusRequester = retryFocus,
                )
                state.results != null -> SearchResults(
                    results = state.results!!,
                    loading = state.loading,
                    now = now,
                    resultsFocus = resultsFocus,
                    onOpenLive = onOpenLive,
                    onOpenDetail = onOpenDetail,
                    onProgramClick = { selectedProgram = it },
                )
            }
        }

        AnimatedVisibility(
            visible = toast != null,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp),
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

    if (editing) {
        TvInputDialog(
            title = "Search",
            initialValue = state.query,
            hint = "Channel name or number, programme title, or recording",
            confirmLabel = "Search",
            onDismiss = { editing = false },
            onConfirm = { value ->
                editing = false
                vm.submit(value)
            },
        )
    }

    val sel = selectedProgram
    if (sel != null) {
        SearchProgramDialog(
            program = sel,
            now = now,
            onDismiss = { selectedProgram = null; focusPending = true },
            onSuccess = { msg ->
                selectedProgram = null
                toast = msg
                focusPending = true
            },
            onWatch = { channelId ->
                selectedProgram = null
                onOpenLive(channelId)
            },
            recordOne = { channelId -> vm.recordOne(channelId, sel.toProgramDto()) },
            recordSeries = { mode -> vm.recordSeries(sel.toProgramDto(), mode, sel.epgSourceId) },
            deleteRecording = { id -> vm.deleteRecording(id) },
            deleteSeriesRule = { key -> vm.deleteSeriesRule(key) },
        )
    }
}

@Composable
private fun SearchResults(
    results: SearchResponse,
    loading: Boolean,
    now: Long,
    resultsFocus: FocusRequester,
    onOpenLive: (Int) -> Unit,
    onOpenDetail: (Int) -> Unit,
    onProgramClick: (SearchProgramDto) -> Unit,
) {
    val firstSection = when {
        results.channels.isNotEmpty() -> "channels"
        results.programs.isNotEmpty() -> "programs"
        results.recordings.isNotEmpty() -> "recordings"
        else -> null
    }
    if (firstSection == null) {
        EmptyState(
            title = "No matches for “${results.query}”",
            message = "Try a channel number, a shorter title, or check the spelling.",
            icon = Icons.Rounded.Search,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (loading) {
            item(key = "searching") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = TvColors.Primary, strokeWidth = 2.5.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Updating results…", style = MaterialTheme.typography.bodySmall, color = TvColors.TextMuted)
                }
            }
        }
        if (results.channels.isNotEmpty()) {
            item(key = "channels") {
                Column {
                    SectionHeader("Channels", subtitle = "${results.channels.size} match${if (results.channels.size == 1) "" else "es"}")
                    Spacer(Modifier.height(4.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        itemsIndexed(results.channels, key = { _, c -> "sc-${c.id}" }) { index, ch ->
                            LiveChannelCard(
                                channel = ch,
                                onClick = { onOpenLive(ch.id) },
                                focusRequester = if (firstSection == "channels" && index == 0) resultsFocus else null,
                                now = now,
                            )
                        }
                    }
                }
            }
        }
        if (results.programs.isNotEmpty()) {
            item(key = "programs") {
                Column {
                    SectionHeader("Live TV & guide", subtitle = "${results.programs.size} programme${if (results.programs.size == 1) "" else "s"}")
                    Spacer(Modifier.height(4.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        itemsIndexed(results.programs, key = { _, p -> "sp-${p.id}-${p.tvgId}" }) { index, prog ->
                            SearchProgramCard(
                                program = prog,
                                now = now,
                                focusRequester = if (firstSection == "programs" && index == 0) resultsFocus else null,
                                onClick = { onProgramClick(prog) },
                            )
                        }
                    }
                }
            }
        }
        if (results.recordings.isNotEmpty()) {
            item(key = "recordings") {
                Column {
                    SectionHeader("Recordings", subtitle = "${results.recordings.size} match${if (results.recordings.size == 1) "" else "es"}")
                    Spacer(Modifier.height(4.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                        itemsIndexed(results.recordings, key = { _, r -> "sr-${r.id}" }) { index, rec ->
                            RecordingLandscapeCard(
                                recording = rec,
                                onClick = { onOpenDetail(rec.id) },
                                focusRequester = if (firstSection == "recordings" && index == 0) resultsFocus else null,
                                now = now,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchProgramCard(
    program: SearchProgramDto,
    now: Long,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    val p = program.toProgramDto()
    val airing = p.isAiringAt(now)
    FocusableCard(
        onClick = onClick,
        modifier = Modifier.width(330.dp).height(164.dp),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.055f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(16.dp),
    ) { _ ->
        Column(modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    program.channels.firstOrNull()?.let { "CH ${it.number.ifBlank { "—" }} · ${it.name}" } ?: (program.epgName.ifBlank { "Live TV" }),
                    style = MaterialTheme.typography.labelMedium,
                    color = TvColors.PrimaryBright,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (airing) Tag("ON NOW", color = TvColors.Live)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                program.title.ifBlank { "Untitled" },
                style = MaterialTheme.typography.titleLarge,
                color = TvColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "${p.timeRange()}${p.episodeLabel()?.let { " · $it" } ?: ""}",
                style = MaterialTheme.typography.labelSmall,
                color = TvColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                program.recording?.let {
                    Tag(
                        when (it.status) {
                            "recording" -> "Recording"
                            "scheduled" -> "Scheduled"
                            else -> "Recorded"
                        },
                        color = if (it.status == "recording") TvColors.Live else TvColors.Secondary,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                program.seriesRule?.let {
                    Tag(if (it.mode == "new") "Series · new" else "Series · all", color = TvColors.PrimaryBright)
                }
                if (program.recording == null && program.seriesRule == null) {
                    Text(
                        program.description?.takeIf { it.isNotBlank() } ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchProgramDialog(
    program: SearchProgramDto,
    now: Long,
    onDismiss: () -> Unit,
    onSuccess: (String) -> Unit,
    onWatch: (Int) -> Unit,
    recordOne: suspend (Int) -> Result<Unit>,
    recordSeries: suspend (String) -> Result<Unit>,
    deleteRecording: suspend (Int) -> Result<Unit>,
    deleteSeriesRule: suspend (String) -> Result<Unit>,
) {
    val p = program.toProgramDto()
    val channelId = program.channelId ?: program.channels.firstOrNull()?.id
    val airing = p.isAiringAt(now)
    val future = p.isFutureAt(now)
    val recording = program.recording
    val rule = program.seriesRule
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    fun perform(successMessage: String, action: suspend () -> Result<Unit>) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val res = action()
            busy = false
            res.onSuccess { onSuccess(successMessage) }.onFailure { error = it.userMessage() }
        }
    }

    BackHandler(onBack = { if (!busy) onDismiss() })
    LaunchedEffect(Unit) {
        delay(170)
        runCatching { firstFocus.requestFocus() }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier.fillMaxSize().background(TvColors.Overlay).padding(horizontal = 96.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(TvColors.Surface)
                    .border(1.dp, TvColors.Outline, RoundedCornerShape(26.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 26.dp, vertical = 20.dp),
            ) {
                Text(
                    program.channels.firstOrNull()?.let { "CH ${it.number.ifBlank { "—" }} · ${it.name}" }
                        ?: (program.epgName.ifBlank { "Live TV" }),
                    style = MaterialTheme.typography.labelLarge,
                    color = TvColors.PrimaryBright,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    clockRange(p.startMs(), p.endMs()) + (p.episodeLabel()?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                Text(program.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.headlineMedium, color = TvColors.TextPrimary)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (airing) Tag("ON NOW", color = TvColors.Live)
                    if (p.isNew) Tag("NEW", color = TvColors.Success)
                    recording?.let {
                        Tag(if (it.status == "recording") "Recording now" else "Scheduled to record", color = if (it.status == "recording") TvColors.Live else TvColors.Secondary)
                    }
                    rule?.let { Tag(if (it.mode == "new") "Series rule · new episodes" else "Series rule · all episodes", color = TvColors.PrimaryBright) }
                }
                program.description?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    var focusGiven = false
                    fun focus(): FocusRequester? {
                        if (!focusGiven) {
                            focusGiven = true
                            return firstFocus
                        }
                        return null
                    }
                    if (airing && channelId != null) {
                        TvButton("Watch live", { onWatch(channelId) }, icon = Icons.Rounded.Search, enabled = !busy, focusRequester = focus())
                    }
                    if (future && recording == null && channelId != null) {
                        TvButton(
                            "Record this episode",
                            { perform("Recording scheduled") { recordOne(channelId) } },
                            icon = Icons.Rounded.FiberManualRecord,
                            style = TvButtonStyle.Secondary,
                            enabled = !busy,
                            focusRequester = focus(),
                        )
                    }
                    if (rule == null && future && program.title.isNotBlank()) {
                        TvButton("Record new episodes", { perform("Series rule saved") { recordSeries("new") } }, icon = Icons.Rounded.Star, style = TvButtonStyle.Secondary, enabled = !busy, focusRequester = focus())
                        TvButton("Record all episodes", { perform("Series rule saved") { recordSeries("all") } }, icon = Icons.Rounded.Star, style = TvButtonStyle.Secondary, enabled = !busy, focusRequester = focus())
                    }
                    if (rule != null && rule.canManage) {
                        if (rule.mode != "new") {
                            TvButton("Change series rule to new episodes", { perform("Series rule updated") { recordSeries("new") } }, style = TvButtonStyle.Secondary, enabled = !busy)
                        }
                        if (rule.mode != "all") {
                            TvButton("Change series rule to all episodes", { perform("Series rule updated") { recordSeries("all") } }, style = TvButtonStyle.Secondary, enabled = !busy)
                        }
                        TvButton("Remove series rule", { perform("Series rule removed") { deleteSeriesRule(rule.key) } }, style = TvButtonStyle.Danger, enabled = !busy)
                    }
                    if (recording != null && recording.canManage) {
                        TvButton(
                            if (recording.status == "recording") "Stop recording" else "Remove recording",
                            { perform("Recording removed") { deleteRecording(recording.id) } },
                            style = TvButtonStyle.Danger,
                            enabled = !busy,
                        )
                    }
                    if (error != null) Text(error!!, style = MaterialTheme.typography.bodyMedium, color = TvColors.Live)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TvButton("Close", onDismiss, style = TvButtonStyle.Ghost, enabled = !busy, focusRequester = focus())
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

@Suppress("unused")
private fun unusedSearchRefs(c: SearchChannelDto, r: RecordingDto, p: ProgramDto): String =
    "${c.name}${r.title}${p.title}${dayTimeLabel(r.startMs())}${r.startMs().dayLabel()}"
