package xyz.vember31.tv.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideViewModelTest {
    @Test
    fun `now window starts at the current half hour`() {
        val half = 30 * 60 * 1000L
        val now = 1_798_000_000_123L
        val start = GuideViewModel.defaultStart(now)
        assertEquals(0L, start % half)
        assertTrue(start <= now)
        assertTrue(now - start < half)
    }

    @Test
    fun `now window contains the current instant`() {
        val now = 1_798_123_456_789L
        val start = GuideViewModel.defaultStart(now)
        val end = start + GuideViewModel.WINDOW_MS
        assertTrue(now in start until end)
    }
}
