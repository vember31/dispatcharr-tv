package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import xyz.vember31.tv.data.ChannelDto
import xyz.vember31.tv.data.HomeResponse
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.StoredProfile
import xyz.vember31.tv.data.clockRange
import xyz.vember31.tv.data.dayTimeLabel
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.progressAt
import xyz.vember31.tv.data.resumePositionMs
import xyz.vember31.tv.data.toInstant
import xyz.vember31.tv.ui.components.EmptyState
import xyz.vember31.tv.ui.components.ErrorState
import xyz.vember31.tv.ui.components.LiveChannelCard
import xyz.vember31.tv.ui.components.LogoArtwork
import xyz.vember31.tv.ui.components.ProgressBar
import xyz.vember31.tv.ui.components.RecordingLandscapeCard
import xyz.vember31.tv.ui.components.SectionHeader
import xyz.vember31.tv.ui.components.ShimmerBox
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.theme.TvColors
import xyz.vember31.tv.ui.viewmodel.HomeViewModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    profile: StoredProfile,
    focusSignal: Int,
    onOpenLive: (Int) -> Unit,
    onOpenRecording: (Int) -> Unit,
    onOpenRecordingDetail: (Int) -> Unit,
    onOpenGuide: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var heroOverride by remember { mutableStateOf<ChannelDto?>(null) }
    val firstFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    var focusPending by remember { mutableStateOf(true) }
    val now by produceState(nowMs()) {
        while (true) {
            delay(30_000)
            value = nowMs()
        }
    }

    LaunchedEffect(focusSignal) {
        focusPending = true
        vm.load(silent = state.data != null)
    }
    LaunchedEffect(focusPending, state.loading, state.data) {
        if (focusPending && !state.loading && state.data != null) {
            delay(100)
            firstFocus.focusWhenReady()
            focusPending = false
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null && state.data == null) {
            delay(120)
            retryFocus.focusWhenReady()
        }
    }

    val data = state.data
    val hero = heroOverride?.let { ov -> data?.live?.firstOrNull { it.id == ov.id } ?: ov } ?: data?.live?.firstOrNull { it.now != null } ?: data?.live?.firstOrNull()

    Column(modifier = Modifier.fillMaxSize()) {
        HomeHeader(profile, now)
        when {
            state.loading && data == null -> HomeSkeleton()
            state.error != null && data == null -> ErrorState(
                message = state.error ?: "Could not load your home screen.",
                modifier = Modifier.fillMaxSize(),
                onRetry = { vm.load() },
                retryFocusRequester = retryFocus,
            )
            data != null -> HomeContent(
                data = data,
                hero = hero,
                now = now,
                firstFocus = firstFocus,
                onHeroOverride = { heroOverride = it },
                onOpenLive = onOpenLive,
                onOpenRecording = onOpenRecording,
                onOpenRecordingDetail = onOpenRecordingDetail,
                onOpenGuide = onOpenGuide,
            )
        }
    }
}

@Composable
private fun HomeHeader(profile: StoredProfile, now: Long) {
    val hour = now.toInstant().atZone(ZoneId.systemDefault()).hour
    val greeting = when {
        hour < 12 -> "Good morning"
        hour < 18 -> "Good afternoon"
        else -> "Good evening"
    }
    val dateLabel = now.toInstant().atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Home", style = MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
            Spacer(Modifier.height(2.dp))
            Text("$greeting, ${profile.displayName}", style = MaterialTheme.typography.bodyLarge, color = TvColors.TextSecondary)
        }
        Text(dateLabel, style = MaterialTheme.typography.labelMedium, color = TvColors.TextMuted)
    }
}

@Composable
private fun HomeContent(
    data: HomeResponse,
    hero: ChannelDto?,
    now: Long,
    firstFocus: FocusRequester,
    onHeroOverride: (ChannelDto) -> Unit,
    onOpenLive: (Int) -> Unit,
    onOpenRecording: (Int) -> Unit,
    onOpenRecordingDetail: (Int) -> Unit,
    onOpenGuide: () -> Unit,
) {
    val firstShelf = when {
        data.continueWatching.isNotEmpty() -> "continue"
        data.live.isNotEmpty() -> "live"
        data.upcoming.isNotEmpty() -> "upcoming"
        data.recent.isNotEmpty() -> "recent"
        else -> null
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (hero != null) {
            item(key = "hero") {
                HeroBanner(hero, now)
            }
        }
        if (data.continueWatching.isNotEmpty()) {
            item(key = "continue") {
                HomeShelf(title = "Continue watching", subtitle = "Pick up where you left off") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(data.continueWatching, key = { _, r -> "cw-${r.id}" }) { index, rec ->
                            RecordingLandscapeCard(
                                recording = rec,
                                onClick = { onOpenRecording(rec.id) },
                                focusRequester = if (firstShelf == "continue" && index == 0) firstFocus else null,
                                now = now,
                            )
                        }
                    }
                }
            }
        }
        if (data.live.isNotEmpty()) {
            item(key = "live") {
                HomeShelf(
                    title = "Live TV",
                    subtitle = "Favourites first · press OK on a channel to watch",
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(data.live, key = { _, c -> "live-${c.id}" }) { index, channel ->
                            LiveChannelCard(
                                channel = channel,
                                onClick = { onOpenLive(channel.id) },
                                onFocused = { onHeroOverride(channel) },
                                focusRequester = if (firstShelf == "live" && index == 0) firstFocus else null,
                                now = now,
                            )
                        }
                    }
                }
            }
        }
        if (data.upcoming.isNotEmpty()) {
            item(key = "upcoming") {
                HomeShelf(title = "Coming up", subtitle = "Scheduled to record") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(data.upcoming, key = { _, r -> "up-${r.id}" }) { index, rec ->
                            RecordingLandscapeCard(
                                recording = rec,
                                onClick = { onOpenRecordingDetail(rec.id) },
                                focusRequester = if (firstShelf == "upcoming" && index == 0) firstFocus else null,
                                now = now,
                            )
                        }
                    }
                }
            }
        }
        if (data.recent.isNotEmpty()) {
            item(key = "recent") {
                HomeShelf(title = "Recently recorded", subtitle = "From your shared DVR library") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(22.dp),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(data.recent, key = { _, r -> "recent-${r.id}" }) { index, rec ->
                            RecordingLandscapeCard(
                                recording = rec,
                                onClick = { onOpenRecordingDetail(rec.id) },
                                focusRequester = if (firstShelf == "recent" && index == 0) firstFocus else null,
                                now = now,
                            )
                        }
                    }
                }
            }
        }
        if (firstShelf == null) {
            item(key = "empty") {
                EmptyState(
                    title = "Nothing here yet",
                    message = "Browse the TV guide to find something to watch or record.",
                    icon = Icons.Rounded.LiveTv,
                    modifier = Modifier.fillMaxWidth().height(320.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeShelf(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = title, subtitle = subtitle)
        Spacer(Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun HeroBanner(channel: ChannelDto, now: Long) {
    val accent = TvColors.AccentPalette[(channel.name.hashCode().let { if (it < 0) -it else it }) % TvColors.AccentPalette.size]
    val program = channel.now
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(214.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.42f), Color(0xFF111B30), TvColors.Surface),
                ),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(TvColors.BackgroundDeep.copy(alpha = 0.15f), TvColors.Background.copy(alpha = 0.55f)),
                    ),
                ),
        )
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tag("ON NOW", color = accent)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "CH ${channel.number.ifBlank { "—" }} · ${channel.name}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TvColors.TextSecondary,
                        letterSpacing = 1.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (program != null) {
                    Text(
                        program.title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = TvColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            clockRange(program.startMs(), program.endMs()),
                            style = MaterialTheme.typography.titleSmall,
                            color = TvColors.TextSecondary,
                        )
                        val ep = program.episodeLabel()
                        if (ep != null) {
                            Spacer(Modifier.width(10.dp))
                            Text(ep, style = MaterialTheme.typography.labelMedium, color = TvColors.PrimaryBright)
                        }
                        if (program.isNew) {
                            Spacer(Modifier.width(10.dp))
                            Tag("NEW", color = TvColors.Success)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ProgressBar(
                        fraction = program.progressAt(now),
                        modifier = Modifier.fillMaxWidth(0.72f),
                        height = 4.dp,
                        color = accent,
                    )
                    Spacer(Modifier.height(8.dp))
                    program.description?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    channel.next?.let { nxt ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Next · ${nxt.startMs().let { clockRange(it, nxt.endMs()) }} · ${nxt.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TvColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(channel.name, style = MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text("Live channel · no guide data available", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
                }
            }
            Spacer(Modifier.width(22.dp))
            Box(
                modifier = Modifier
                    .size(124.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                LogoArtwork(
                    url = channel.logoUrl,
                    name = channel.name,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(22.dp),
                    padding = 16.dp,
                )
            }
        }
    }
}

@Composable
private fun HomeSkeleton() {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(214.dp), shape = RoundedCornerShape(24.dp))
        ShimmerBox(modifier = Modifier.width(220.dp).height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            repeat(4) {
                ShimmerBox(modifier = Modifier.width(204.dp).height(200.dp), shape = RoundedCornerShape(20.dp))
            }
        }
        ShimmerBox(modifier = Modifier.width(260.dp).height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            repeat(3) {
                ShimmerBox(modifier = Modifier.width(286.dp).height(214.dp), shape = RoundedCornerShape(20.dp))
            }
        }
    }
}
