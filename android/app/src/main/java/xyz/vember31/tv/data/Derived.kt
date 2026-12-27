package xyz.vember31.tv.data

import java.util.Locale
import kotlin.math.roundToInt

fun ProgramDto.startMs(): Long = start.epochMs()
fun ProgramDto.endMs(): Long = end.epochMs()
fun ProgramDto.durationMs(): Long = (endMs() - startMs()).coerceAtLeast(0)
fun ProgramDto.progressAt(now: Long): Float {
    val s = startMs()
    val e = endMs()
    if (e <= s || now <= s) return 0f
    if (now >= e) return 1f
    return ((now - s).toFloat() / (e - s).toFloat()).coerceIn(0f, 1f)
}
fun ProgramDto.episodeLabel(): String? = when {
    season != null && episode != null -> String.format(Locale.US, "S%02dE%02d", season, episode)
    episode != null -> String.format(Locale.US, "E%02d", episode)
    else -> null
}
fun ProgramDto.isAiringAt(now: Long): Boolean = startMs() <= now && endMs() > now
fun ProgramDto.isFutureAt(now: Long): Boolean = endMs() > now
fun ProgramDto.timeRange(): String = startMs().timeRangeLabel(endMs())

fun RecordingDto.startMs(): Long = start.epochMs()
fun RecordingDto.endMs(): Long = end.epochMs()
fun RecordingDto.durationMs(): Long = (endMs() - startMs()).coerceAtLeast(0)
fun RecordingDto.episodeLabel(): String? = when {
    season != null && episode != null -> String.format(Locale.US, "S%02dE%02d", season, episode)
    episode != null -> String.format(Locale.US, "E%02d", episode)
    else -> null
}
fun RecordingDto.isTerminal(): Boolean = status in setOf("completed", "stopped", "interrupted", "failed")
fun RecordingDto.isScheduled(): Boolean = !isInProgress && !isTerminal()
fun RecordingDto.progressFraction(): Float? {
    val p = progress ?: return null
    if (p.durationMs > 0) return (p.positionMs.toFloat() / p.durationMs.toFloat()).coerceIn(0f, 1f)
    val total = durationMs()
    if (total > 0) return (p.positionMs.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    return null
}
fun RecordingDto.resumePositionMs(): Long? {
    val p = progress ?: return null
    if (p.completed) return null
    if (p.positionMs < 5_000) return null
    val total = if (p.durationMs > 0) p.durationMs else durationMs()
    if (total > 0 && p.positionMs >= total - 15_000) return null
    return p.positionMs
}
fun RecordingDto.hasSkipMarkers(): Boolean = comskip?.let { it.mode == "mark" && it.markers.isNotEmpty() } == true

/** True while the BFF reports a queued or actively evaluating comskip run. */
val ComskipDto.isActive: Boolean
    get() = phase == "queued" || phase == "running" || status == "queued" || status == "running"

val ComskipDto.isNotRun: Boolean
    get() = phase == "not_run" || (phase.isBlank() && status.isBlank() && markers.isEmpty())

val ComskipDto.effectivePhase: String
    get() = when {
        phase.isNotBlank() -> phase
        status == "completed" && skipped -> "skipped"
        status.isNotBlank() -> status
        else -> "not_run"
    }

fun ComskipDto.lastRunMs(): Long? = (lastRunAt ?: finishedAt)?.epochMs()?.takeIf { it > 0 }

fun ComskipDto.triggerLabel(): String = when (trigger) {
    "manual" -> "Manual run"
    "auto" -> "Automatic after recording"
    else -> ""
}

fun ComskipDto.reasonLabel(): String = when {
    reason.isBlank() -> ""
    reason == "comskip_not_installed" || reason.startsWith("comskip_not_installed") -> "Comskip is not installed on the Dispatcharr server."
    reason == "no_commercials" || reason == "no_commercials_detected" -> "No commercials were detected in this recording."
    reason == "comskip_failed" || reason.startsWith("comskip_failed") -> "Comskip failed while analysing the recording."
    reason == "edl_not_found" -> "Comskip finished without producing an EDL marker file."
    reason == "duration_unknown" -> "Could not determine the recording duration."
    reason == "timed_out" -> "Comskip did not finish in time."
    else -> reason.replace('_', ' ')
}

/** Progress through a live in-progress recording from wall-clock time. */
fun RecordingDto.inProgressFraction(now: Long = nowMs()): Float {
    val s = startMs()
    val e = endMs()
    if (e <= s) return 0f
    return ((now - s).toFloat() / (e - s).toFloat()).coerceIn(0f, 1f)
}

fun likePercent(part: Long, total: Long): Int {
    if (total <= 0) return 0
    return ((part.toDouble() / total.toDouble()) * 100).roundToInt().coerceIn(0, 100)
}
