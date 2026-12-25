package xyz.vember31.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceUiTest {
    @Test
    fun `tv keeps ten foot padding and is not compact`() {
        val tv = DeviceUi(isTv = true, screenWidthDp = 960, screenHeightDp = 540)
        assertFalse(tv.isTouch)
        assertFalse(tv.isCompact)
        assertFalse(tv.isNarrow)
        assertEquals(32, tv.horizontalPadding.value.toInt())
        assertEquals(16, tv.topPadding.value.toInt())
    }

    @Test
    fun `portrait phone is compact and narrow`() {
        val phone = DeviceUi(isTv = false, screenWidthDp = 360, screenHeightDp = 800)
        assertTrue(phone.isTouch)
        assertTrue(phone.isCompact)
        assertTrue(phone.isNarrow)
        assertEquals(16, phone.horizontalPadding.value.toInt())
        assertEquals(12, phone.topPadding.value.toInt())
    }

    @Test
    fun `landscape phone stays compact but is not narrow`() {
        val phone = DeviceUi(isTv = false, screenWidthDp = 800, screenHeightDp = 360)
        assertTrue(phone.isTouch)
        assertTrue(phone.isCompact)
        assertFalse(phone.isNarrow)
    }

    @Test
    fun `tablet uses medium padding and wide layout`() {
        val tablet = DeviceUi(isTv = false, screenWidthDp = 800, screenHeightDp = 1280)
        assertTrue(tablet.isTouch)
        assertFalse(tablet.isCompact)
        assertFalse(tablet.isNarrow)
        assertEquals(24, tablet.horizontalPadding.value.toInt())
        assertEquals(12, tablet.topPadding.value.toInt())
    }
}
