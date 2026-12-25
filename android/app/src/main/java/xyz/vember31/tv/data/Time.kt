package xyz.vember31.tv.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

fun String.instantOrNull(): Instant? = try {
    if (isBlank()) null else Instant.parse(this)
} catch (_: Exception) {
    null
}

fun String.epochMs(): Long = instantOrNull()?.toEpochMilli() ?: 0L

fun Long.toInstant(): Instant = Instant.ofEpochMilli(this)

fun Long.isToday(nowMs: Long = System.currentTimeMillis()): Boolean {
    val zone = ZoneId.systemDefault()
    return toInstant().atZone(zone).toLocalDate() == nowMs.toInstant().atZone(zone).toLocalDate()
}

fun Long.clockLabel(): String =
    toInstant().atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))

fun Long.shortTimeLabel(): String =
    toInstant().atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm", Locale.US))

fun Long.dayLabel(nowMs: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val date = toInstant().atZone(zone).toLocalDate()
    val today = nowMs.toInstant().atZone(zone).toLocalDate()
    return when {
        date == today -> "Today"
        date == today.plusDays(1) -> "Tomorrow"
        date == today.minusDays(1) -> "Yesterday"
        date.isAfter(today) && date.isBefore(today.plusDays(7)) ->
            date.format(DateTimeFormatter.ofPattern("EEEE", Locale.US))
        else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US))
    }
}

fun Long.dateTimeLabel(): String = "${dayLabel()} · ${clockLabel()}"

fun Long.timeRangeLabel(endMs: Long): String {
    val zone = ZoneId.systemDefault()
    val s = toInstant().atZone(zone)
    val e = endMs.toInstant().atZone(zone)
    val dayPrefix = if (isToday() && endMs.isToday()) "" else "${dayLabel()} "
    return dayPrefix + "${s.format(DateTimeFormatter.ofPattern("h:mm", Locale.US))} – ${e.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))}"
}

fun Long.durationLabel(otherMs: Long): String {
    val totalMinutes = abs(otherMs - this) / 60000
    if (totalMinutes < 1) return "<1m"
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

fun Long.positionLabel(): String {
    val totalSeconds = (this / 1000).coerceAtLeast(0)
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun nowMs(): Long = System.currentTimeMillis()

fun startOfLocalDayMs(ms: Long): Long {
    val zone = ZoneId.systemDefault()
    return ms.toInstant().atZone(zone).truncatedTo(ChronoUnit.DAYS).toInstant().toEpochMilli()
}

fun nextHalfHourCeil(ms: Long): Long {
    val step = 30 * 60 * 1000L
    return ((ms + step - 1) / step) * step
}

fun dayOfWeekIndex(date: LocalDate): Int = date.dayOfWeek.value - 1 // Monday=0 .. Sunday=6

@Suppress("unused")
fun DayOfWeek.displayName(): String = getDisplayName(java.time.format.TextStyle.FULL, Locale.US)

fun epochClock(iso: String): String = iso.epochMs().clockLabel()

fun dayTimeLabel(ms: Long): String = "${ms.dayLabel()} · ${ms.clockLabel()}"

fun clockRange(startMs: Long, endMs: Long): String = startMs.timeRangeLabel(endMs)
