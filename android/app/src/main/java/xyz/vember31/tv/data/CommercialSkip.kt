package xyz.vember31.tv.data

/**
 * Decides whether playback is inside a comskip commercial marker that should
 * be skipped, and where to jump. Pure so it can be unit tested without a
 * player. `suppressedUntil` maps marker index -> epoch millis until which the
 * viewer has asked us not to auto-skip that break (after Undo).
 */
fun findCommercialSkip(
    positionMs: Long,
    durationMs: Long,
    markers: List<MarkerDto>,
    suppressedUntil: Map<Int, Long>,
    nowMs: Long,
): Pair<Int, Long>? {
    for ((index, marker) in markers.withIndex()) {
        if (marker.endMs <= marker.startMs) continue
        if ((suppressedUntil[index] ?: 0L) > nowMs) continue
        if (positionMs >= marker.startMs - 250 && positionMs < marker.endMs - 800) {
            val target = if (durationMs > 0) {
                minOf(marker.endMs + 150, (durationMs - 500).coerceAtLeast(marker.endMs))
            } else {
                marker.endMs + 150
            }
            return index to target
        }
    }
    return null
}
