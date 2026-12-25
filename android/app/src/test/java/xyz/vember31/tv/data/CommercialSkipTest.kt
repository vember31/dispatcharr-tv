package xyz.vember31.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommercialSkipTest {
    private val markers = listOf(
        MarkerDto(startMs = 10_000, endMs = 30_000),
        MarkerDto(startMs = 60_000, endMs = 90_000),
    )

    @Test
    fun `skips to end of marker when inside a break`() {
        val decision = findCommercialSkip(positionMs = 12_000, durationMs = 300_000, markers = markers, suppressedUntil = emptyMap(), nowMs = 1_000)
        assertEquals(0, decision?.first)
        assertEquals(30_150L, decision?.second)
    }

    @Test
    fun `does not trigger before the start window`() {
        assertNull(findCommercialSkip(positionMs = 8_000, durationMs = 300_000, markers = markers, suppressedUntil = emptyMap(), nowMs = 1_000))
    }

    @Test
    fun `does not retrigger near the break end`() {
        // Avoid an endless skip loop if the seek lands a little short of the edge.
        assertNull(findCommercialSkip(positionMs = 29_500, durationMs = 300_000, markers = markers, suppressedUntil = emptyMap(), nowMs = 1_000))
    }

    @Test
    fun `honours undo suppression per marker`() {
        val suppressed = mapOf(0 to 5_000L)
        assertNull(findCommercialSkip(positionMs = 12_000, durationMs = 300_000, markers = markers, suppressedUntil = suppressed, nowMs = 4_000))
        val afterExpiry = findCommercialSkip(positionMs = 12_000, durationMs = 300_000, markers = markers, suppressedUntil = suppressed, nowMs = 5_001)
        assertEquals(0, afterExpiry?.first)
        // A different break still skips while the first is suppressed.
        val second = findCommercialSkip(positionMs = 61_000, durationMs = 300_000, markers = markers, suppressedUntil = suppressed, nowMs = 4_000)
        assertEquals(1, second?.first)
        assertEquals(90_150L, second?.second)
    }

    @Test
    fun `clamps target to the recording duration`() {
        val list = listOf(MarkerDto(startMs = 9_000, endMs = 10_000))
        val decision = findCommercialSkip(positionMs = 9_100, durationMs = 10_000, markers = list, suppressedUntil = emptyMap(), nowMs = 1_000)
        assertEquals(0, decision?.first)
        assertEquals(10_000L, decision?.second)
    }

    @Test
    fun `unknown duration still skips past the marker`() {
        val decision = findCommercialSkip(positionMs = 61_000, durationMs = 0, markers = markers, suppressedUntil = emptyMap(), nowMs = 1_000)
        assertEquals(1, decision?.first)
        assertEquals(90_150L, decision?.second)
    }
}
