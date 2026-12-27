package xyz.vember31.tv.ui.screens

import xyz.vember31.tv.ui.components.focusWhenReady
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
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
import androidx.compose.ui.input.pointer.pointerInput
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
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.progressAt
import xyz.vember31.tv.data.resumePositionMs
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.toInstant
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.components.EmptyState
import xyz.vember31.tv.ui.components.ErrorState
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.components.LiveChannelCard
import xyz.vember31.tv.ui.components.LogoArtwork
import xyz.vember31.tv.ui.components.ProgressBar
import xyz.vember31.tv.ui.components.RecordingLandscapeCard
import xyz.vember31.tv.ui.components.SectionHeader
import xyz.vember31.tv.ui.components.ShimmerBox
import xyz.vember31.tv.ui.components.Tag
import xyz.vember31.tv.ui.components.TvButton
import xyz.vember31.tv.ui.components.TvButtonStyle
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
    onOpenRecordings: () -> Unit,
    onSwitchProfile: () -> Unit,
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
        HomeHeader(profile, now, onSwitchProfile)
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
                onOpenRecordings = onOpenRecordings,
            )
        }
    }
}

@Composable
private fun HomeHeader(profile: StoredProfile, now: Long, onSwitchProfile: () -> Unit) {
    val ui = LocalDeviceUi.current
    val hour = now.toInstant().atZone(ZoneId.systemDefault()).hour
    val greeting = when {
        hour < 12 -> "Good morning"
        hour < 18 -> "Good afternoon"
        else -> "Good evening"
    }
    val dateLabel = now.toInstant().atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))
    if (ui.isTv) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = ui.horizontalPadding, end = ui.horizontalPadding, top = ui.topPadding, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Home", style = MaterialTheme.typography.headlineLarge, color = TvColors.TextPrimary)
                Spacer(Modifier.height(2.dp))
                Text("$greeting, ${profile.displayName}", style = MaterialTheme.typography.bodyLarge, color = TvColors.TextSecondary)
            }
            Text(dateLabel, style = MaterialTheme.typography.labelMedium, color = TvColors.TextMuted, maxLines = 1)
        }
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ui.horizontalPadding, end = ui.horizontalPadding, top = ui.topPadding, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                dateLabel.uppercase(Locale.US),
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp),
                color = TvColors.PrimaryBright,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "$greeting, ${profile.displayName}",
                style = if (ui.isCompact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = TvColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Live TV, your DVR and more",
                style = MaterialTheme.typography.bodySmall,
                color = TvColors.TextMuted,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(12.dp))
        val accent = TvColors.AccentPalette[profile.colorIndex % TvColors.AccentPalette.size]
        FocusableCard(
            onClick = onSwitchProfile,
            modifier = Modifier.size(46.dp),
            shape = CircleShape,
            focusedScale = 1.08f,
            background = TvColors.SurfaceElevated,
            borderColor = accent.copy(alpha = 0.55f),
            focusRingColor = accent,
            contentPadding = PaddingValues(4.dp),
        ) { _ ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.65f)))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    profile.initials,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF070A12),
                )
            }
        }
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
    onOpenRecordings: () -> Unit,
) {
    val ui = LocalDeviceUi.current
    val hPad = ui.horizontalPadding
    val shelfGap = if (ui.isCompact) 12.dp else 22.dp
    val firstShelf = when {
        data.continueWatching.isNotEmpty() -> "continue"
        data.live.isNotEmpty() -> "live"
        data.upcoming.isNotEmpty() -> "upcoming"
        data.recent.isNotEmpty() -> "recent"
        else -> null
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = hPad, end = hPad, top = 4.dp, bottom = if (ui.isCompact) 20.dp else 28.dp),
        verticalArrangement = Arrangement.spacedBy(if (ui.isCompact) 12.dp else 16.dp),
    ) {
        if (hero != null) {
            item(key = "hero") {
                HeroBanner(hero, now, onClick = { onOpenLive(hero.id) })
            }
        }
        if (data.continueWatching.isNotEmpty()) {
            item(key = "continue") {
                HomeShelf(title = "Continue watching", subtitle = "Pick up where you left off") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(shelfGap),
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
                    subtitle = if (ui.isTv) "Favourites first · press OK on a channel to watch" else "Favourites first · tap a channel to watch",
                    trailing = { HomeShelfLink(if (ui.isCompact) "Guide" else "Full guide", onOpenGuide) },
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 12.dp else 18.dp),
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
                HomeShelf(
                    title = "Coming up",
                    subtitle = "Scheduled to record",
                    trailing = { HomeShelfLink(if (ui.isCompact) "DVR" else "Recordings", onOpenRecordings) },
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(shelfGap),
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
                HomeShelf(
                    title = "Recently recorded",
                    subtitle = "From your shared DVR library",
                    trailing = { HomeShelfLink("See all", onOpenRecordings) },
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(shelfGap),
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
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EmptyState(
                        title = "Nothing here yet",
                        message = "Browse the TV guide to find live channels, schedule recordings and build your DVR library.",
                        icon = Icons.Rounded.LiveTv,
                        modifier = Modifier.fillMaxWidth().height(if (ui.isCompact) 200.dp else 280.dp),
                    )
                    TvButton("Open TV guide", onClick = onOpenGuide)
                }
            }
        }
    }
}

@Composable
private fun HomeShelfLink(text: String, onClick: () -> Unit) {
    TvButton(text = text, onClick = onClick, style = TvButtonStyle.Ghost)
}

@Composable
private fun HomeShelf(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = title,
            subtitle = subtitle,
            trailing = trailing?.let { block -> { block() } },
        )
        Spacer(Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun HeroBanner(channel: ChannelDto, now: Long, onClick: () -> Unit = {}) {
    val ui = LocalDeviceUi.current
    val compact = ui.isCompact
    val accent = TvColors.AccentPalette[(channel.name.hashCode().let { if (it < 0) -it else it }) % TvColors.AccentPalette.size]
    val program = channel.now
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 240.dp else 268.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.50f), Color(0xFF111B30), TvColors.Surface),
                ),
            )
            .then(
                if (ui.isTouch) Modifier.pointerInput(channel.id) { detectTapGestures(onTap = { onClick() }) } else Modifier,
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.28f), Color.Transparent),
                        radius = 520f,
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.7f to TvColors.Background.copy(alpha = 0.35f),
                        1f to TvColors.Background.copy(alpha = 0.72f),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = if (compact) 16.dp else 26.dp,
                    vertical = if (compact) 14.dp else 18.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tag("ON NOW", color = accent)
                    Spacer(Modifier.width(if (compact) 8.dp else 10.dp))
                    Text(
                        "CH ${channel.number.ifBlank { "—" }} · ${channel.name}",
                        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                        color = TvColors.TextSecondary,
                        letterSpacing = if (compact) 0.sp else 1.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.height(if (compact) 5.dp else 7.dp))
                if (program != null) {
                    Text(
                        program.title,
                        style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                        color = TvColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            clockRange(program.startMs(), program.endMs()),
                            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleSmall,
                            color = TvColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        program.episodeLabel()?.let { ep ->
                            Spacer(Modifier.width(if (compact) 6.dp else 10.dp))
                            Text(ep, style = MaterialTheme.typography.labelSmall, color = TvColors.PrimaryBright, maxLines = 1)
                        }
                        if (program.isNew && !compact) {
                            Spacer(Modifier.width(10.dp))
                            Tag("NEW", color = TvColors.Success)
                        }
                    }
                    Spacer(Modifier.height(if (compact) 6.dp else 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val fraction = program.progressAt(now)
                        ProgressBar(
                            fraction = fraction,
                            modifier = Modifier.weight(1f),
                            height = 5.dp,
                            color = accent,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${(fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = TvColors.TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    val nxt = channel.next
                    if (nxt != null) {
                        Spacer(Modifier.height(5.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "NEXT",
                                style = MaterialTheme.typography.labelSmall,
                                color = TvColors.PrimaryBright,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "${nxt.startMs().let { clockRange(it, nxt.endMs()) }} · ${nxt.title}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TvColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else if (!compact) {
                        program.description?.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.height(5.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = TvColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Text(
                        channel.name,
                        style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                        color = TvColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Live channel · no guide data available", style = MaterialTheme.typography.bodyMedium, color = TvColors.TextSecondary)
                }
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(TvColors.Primary)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFF05101F),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Watch now",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 19.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF05101F),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(if (compact) 12.dp else 22.dp))
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 104.dp else 170.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(accent.copy(alpha = 0.34f), Color.Transparent))),
                )
                Box(
                    modifier = Modifier
                        .size(if (compact) 80.dp else 132.dp)
                        .clip(RoundedCornerShape(if (compact) 18.dp else 24.dp))
                        .background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    LogoArtwork(
                        url = channel.logoUrl,
                        name = channel.name,
                        modifier = Modifier.fillMaxSize(),
                        shape = RoundedCornerShape(if (compact) 18.dp else 24.dp),
                        padding = if (compact) 10.dp else 16.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeSkeleton() {
    val ui = LocalDeviceUi.current
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = ui.horizontalPadding, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(if (ui.isCompact) 14.dp else 22.dp),
    ) {
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(if (ui.isCompact) 240.dp else 268.dp), shape = RoundedCornerShape(24.dp))
        ShimmerBox(modifier = Modifier.width(if (ui.isCompact) 150.dp else 220.dp).height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 12.dp else 18.dp)) {
            repeat(if (ui.isCompact) 3 else 4) {
                ShimmerBox(modifier = Modifier.width(if (ui.isCompact) 164.dp else 204.dp).height(if (ui.isCompact) 184.dp else 204.dp), shape = RoundedCornerShape(20.dp))
            }
        }
        ShimmerBox(modifier = Modifier.width(if (ui.isCompact) 180.dp else 260.dp).height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(if (ui.isCompact) 12.dp else 22.dp)) {
            repeat(3) {
                ShimmerBox(modifier = Modifier.width(if (ui.isCompact) 236.dp else 286.dp).height(if (ui.isCompact) 180.dp else 220.dp), shape = RoundedCornerShape(20.dp))
            }
        }
    }
}
