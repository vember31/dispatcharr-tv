package xyz.vember31.tv.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Process-wide device class, detected once from the platform before any UI is
 * composed. TV keeps the original D-pad/10-foot behaviour; everything else is
 * treated as a touch device and gets the adaptive phone/tablet presentation.
 */
object DeviceMode {
    @Volatile
    var isTv: Boolean = true
        private set

    fun detect(context: Context): Boolean {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = context.packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
            pm.hasSystemFeature("android.hardware.type.television")
    }

    fun init(context: Context) {
        isTv = detect(context)
    }
}

@Immutable
data class DeviceUi(
    val isTv: Boolean,
    val screenWidthDp: Int,
    val screenHeightDp: Int,
) {
    val isTouch: Boolean get() = !isTv

    /** Phone-sized in either orientation (shortest edge under 600dp). TV is never compact. */
    val isCompact: Boolean get() = !isTv && minOf(screenWidthDp, screenHeightDp) < 600

    /** Portrait-ish narrow window where horizontal rows should stack. TV is never narrow. */
    val isNarrow: Boolean get() = !isTv && screenWidthDp < 600

    val horizontalPadding: Dp
        get() = when {
            isTv -> 32.dp
            isCompact -> 16.dp
            else -> 24.dp
        }

    val topPadding: Dp
        get() = if (isTv) 16.dp else 12.dp
}

val LocalDeviceUi = compositionLocalOf {
    DeviceUi(isTv = true, screenWidthDp = 1920, screenHeightDp = 1080)
}

/**
 * Reserves system bars / display cutouts / IME on phones and tablets. On TV the
 * system bars are hidden and the original edge-to-edge layout is preserved.
 */
@Composable
fun Modifier.adaptiveSafeArea(): Modifier =
    if (LocalDeviceUi.current.isTv) this else this.windowInsetsPadding(WindowInsets.safeDrawing)
