package xyz.vember31.tv.ui.player

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import xyz.vember31.tv.ui.LocalDeviceUi
import xyz.vember31.tv.ui.components.FocusableCard
import xyz.vember31.tv.ui.theme.TvColors

/** Visible back affordance for full-screen players (especially touch devices where system bars are hidden). */
@Composable
fun PlayerBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalDeviceUi.current.isCompact
    FocusableCard(
        onClick = onClick,
        modifier = modifier.size(if (isPhone) 42.dp else 48.dp),
        shape = CircleShape,
        focusedScale = 1.10f,
        background = TvColors.Overlay,
        borderColor = TvColors.Outline,
        borderWidth = 1.dp,
        focusRingColor = TvColors.PrimaryBright,
        contentPadding = PaddingValues(0.dp),
    ) { focused ->
        Icon(
            Icons.Rounded.ArrowBack,
            contentDescription = "Back",
            tint = if (focused) Color.White else TvColors.TextPrimary,
            modifier = Modifier.size(22.dp),
        )
    }
}
