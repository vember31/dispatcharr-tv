package xyz.vember31.tv.ui.components

import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.delay

/**
 * Requests focus, retrying briefly while the target node is still being
 * attached by composition/layout. Avoids the "FocusRequester is not
 * initialized" race on slow TV boxes where a fixed delay is not enough.
 */
suspend fun FocusRequester.focusWhenReady(attempts: Int = 12, delayMs: Long = 60) {
    repeat(attempts) {
        val focused = runCatching { requestFocus() }.isSuccess
        if (focused) return
        delay(delayMs)
    }
}
