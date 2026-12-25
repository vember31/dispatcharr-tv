package xyz.vember31.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.vember31.tv.ui.theme.TvColors

@Composable
fun PlayerToast(
    text: String,
    modifier: Modifier = Modifier,
    accent: Color = TvColors.Primary,
) {
    val ui = LocalDeviceUi.current
    Box(
        modifier = modifier
            .then(if (ui.isTouch) Modifier.padding(horizontal = 12.dp) else Modifier)
            .clip(RoundedCornerShape(999.dp))
            .background(TvColors.SurfaceHigh)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(
                horizontal = if (ui.isCompact) 16.dp else 22.dp,
                vertical = if (ui.isCompact) 10.dp else 12.dp,
            ),
    ) {
        Text(
            text,
            style = if (ui.isCompact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
            color = TvColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
    }
}
