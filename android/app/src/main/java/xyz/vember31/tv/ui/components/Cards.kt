package xyz.vember31.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.vember31.tv.data.ChannelDto
import xyz.vember31.tv.data.ProgramDto
import xyz.vember31.tv.data.RecordingDto
import xyz.vember31.tv.data.clockLabel
import xyz.vember31.tv.data.durationLabel
import xyz.vember31.tv.data.durationMs
import xyz.vember31.tv.data.endMs
import xyz.vember31.tv.data.isScheduled
import xyz.vember31.tv.data.startMs
import xyz.vember31.tv.data.episodeLabel
import xyz.vember31.tv.data.hasSkipMarkers
import xyz.vember31.tv.data.inProgressFraction
import xyz.vember31.tv.data.isActive
import xyz.vember31.tv.data.nowMs
import xyz.vember31.tv.data.positionLabel
import xyz.vember31.tv.data.progressFraction
import xyz.vember31.tv.data.progressAt
import xyz.vember31.tv.data.progressFraction
import xyz.vember31.tv.data.resumePositionMs
import xyz.vember31.tv.data.timeRange
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.theme.TvColors

@Composable
fun ProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 4.dp,
    trackColor: Color = Color.White.copy(alpha = 0.16f),
    color: Color = TvColors.Primary,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(height)
                .clip(RoundedCornerShape(999.dp))
                .background(color),
        )
    }
}

@Composable
fun LiveChannelCard(
    channel: ChannelDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    onClickLong: (() -> Unit)? = null,
    now: Long = nowMs(),
) {
    val compact = LocalDeviceUi.current.isCompact
    FocusableCard(
        onClick = onClick,
        onClickLong = onClickLong,
        modifier = modifier.width(if (compact) 164.dp else 204.dp).height(if (compact) 184.dp else 204.dp),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.06f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        onFocused = onFocused,
        contentPadding = PaddingValues(if (compact) 10.dp else 12.dp),
    ) { focused ->
        Column(modifier = Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = channel.number.ifBlank { "—" },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (focused) TvColors.PrimaryBright else TvColors.TextSecondary,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                if (channel.favorite) {
                    Icon(Icons.Rounded.Favorite, contentDescription = "Favourite", tint = TvColors.Secondary, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LogoArtwork(
                    url = channel.logoUrl,
                    name = channel.name,
                    modifier = Modifier.size(if (compact) 48.dp else 64.dp),
                    shape = RoundedCornerShape(16.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                channel.name,
                style = MaterialTheme.typography.titleMedium,
                color = TvColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val nowProgram = channel.now
            if (nowProgram != null) {
                Text(
                    nowProgram.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProgressBar(fraction = nowProgram.progressAt(now), modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${(0L).durationLabel((nowProgram.endMs() - now).coerceAtLeast(0))} left",
                        style = MaterialTheme.typography.labelSmall,
                        color = TvColors.TextMuted,
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    if (channel.epgAvailable) "No guide data" else "Live channel",
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextMuted,
                )
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun RecordingLandscapeCard(
    recording: RecordingDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    now: Long = nowMs(),
) {
    val compact = LocalDeviceUi.current.isCompact
    FocusableCard(
        onClick = onClick,
        modifier = modifier.width(if (compact) 236.dp else 286.dp),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.055f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        onFocused = onFocused,
        contentPadding = PaddingValues(0.dp),
    ) { _ ->
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)),
            ) {
                PosterArtwork(
                    url = recording.artworkUrl ?: recording.channelLogoUrl,
                    title = recording.title,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(0.dp),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(TvColors.CardScrim),
                )
                RecordingStateOverlay(
                    recording = recording,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                )
                val fraction = recording.progressFraction()
                if (fraction != null) {
                    ProgressBar(
                        fraction = fraction,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        height = 4.dp,
                        color = TvColors.PrimaryBright,
                    )
                }
            }
            Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp)) {
                Text(
                    recording.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    buildString {
                        recording.episodeLabel()?.let { append(it).append(" · ") }
                        if (recording.channelName.isNotBlank()) append(recording.channelName)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TvColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val resume = recording.resumePositionMs()
                Text(
                    when {
                        recording.isInProgress -> "Recording now · started ${recording.startMs().let { it.clockLabel() }}"
                        recording.isScheduled() -> recording.startMs().let { xyz.vember31.tv.data.dayTimeLabel(it) }
                        resume != null -> {
                            val total = recording.progress?.durationMs?.takeIf { it > 0 } ?: recording.durationMs()
                            val left = (total - resume).coerceAtLeast(0)
                            "Resume at ${resume.positionLabel()} · ${(0L).durationLabel(left)} left"
                        }
                        else -> "${recording.startMs().let { xyz.vember31.tv.data.dayTimeLabel(it) }} · ${recording.durationMs().let { d -> (0L).durationLabel(d) }}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (resume != null) TvColors.PrimaryBright else TvColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun RecordingStateOverlay(recording: RecordingDto, modifier: Modifier = Modifier, now: Long = nowMs()) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            recording.isInProgress -> Tag("REC", color = TvColors.Live, icon = Icons.Rounded.FiberManualRecord)
            recording.isScheduled() -> Tag("Scheduled", color = TvColors.Secondary, icon = Icons.Rounded.Schedule)
            recording.comskip?.isActive == true -> Tag("Comskip…", color = TvColors.Primary)
            recording.hasSkipMarkers() -> Tag("Ad-skip", color = TvColors.Success)
            recording.status == "interrupted" -> Tag("Partial", color = TvColors.Secondary)
            else -> Unit
        }
        if (recording.progress?.completed == true) {
            Tag("Watched", color = TvColors.TextSecondary)
        }
    }
}

@Composable
fun PosterGridCard(
    recording: RecordingDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    now: Long = nowMs(),
) {
    FocusableCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        focusedScale = 1.05f,
        background = TvColors.Surface,
        borderColor = TvColors.OutlineSoft,
        focusRequester = focusRequester,
        contentPadding = PaddingValues(0.dp),
    ) { _ ->
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)),
            ) {
                PosterArtwork(
                    url = recording.artworkUrl ?: recording.channelLogoUrl,
                    title = recording.title,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(0.dp),
                )
                Box(Modifier.fillMaxSize().background(TvColors.CardScrim))
                RecordingStateOverlay(recording, Modifier.align(Alignment.TopStart).padding(10.dp), now)
                val fraction = recording.progressFraction()
                if (fraction != null) {
                    ProgressBar(
                        fraction = fraction,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        color = TvColors.PrimaryBright,
                    )
                }
            }
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                Text(
                    recording.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = TvColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    recording.episodeLabel()?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = TvColors.PrimaryBright)
                        Text(" · ", style = MaterialTheme.typography.labelSmall, color = TvColors.TextMuted)
                    }
                    Text(
                        buildString {
                            recording.channelName.takeIf { it.isNotBlank() }?.let { append(it).append(" · ") }
                            append(recording.durationMs().let { d -> (0L).durationLabel(d) })
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TvColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun HeroProgramMeta(program: ProgramDto, modifier: Modifier = Modifier, now: Long = nowMs()) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(program.startMs().let { xyz.vember31.tv.data.clockRange(it, program.endMs()) }, style = MaterialTheme.typography.titleSmall, color = TvColors.TextSecondary)
            if (program.isNew) {
                Spacer(Modifier.width(10.dp))
                Tag("NEW", color = TvColors.Success)
            }
            if (program.isLive) {
                Spacer(Modifier.width(6.dp))
                Tag("LIVE", color = TvColors.Live)
            }
        }
        Spacer(Modifier.height(8.dp))
        ProgressBar(fraction = program.progressAt(now), modifier = Modifier.fillMaxWidth(), height = 5.dp)
    }
}

@Composable
fun PlayGlyph(modifier: Modifier = Modifier, tint: Color = Color(0xFF05101F)) {
    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = tint, modifier = modifier)
}

@Suppress("unused")
private val unusedStar = Icons.Rounded.Star
