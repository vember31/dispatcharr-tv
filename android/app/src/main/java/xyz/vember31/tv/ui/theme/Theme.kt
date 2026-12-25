package xyz.vember31.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object TvColors {
    val Background = Color(0xFF070A12)
    val BackgroundDeep = Color(0xFF04060C)
    val Surface = Color(0xFF0F1524)
    val SurfaceElevated = Color(0xFF172035)
    val SurfaceHigh = Color(0xFF212D48)
    val Outline = Color(0xFF2A3654)
    val OutlineSoft = Color(0xFF1C263D)
    val Primary = Color(0xFF6EA8FF)
    val PrimaryBright = Color(0xFF9CC6FF)
    val PrimaryDeep = Color(0xFF2F5FA8)
    val Secondary = Color(0xFFFFB86B)
    val Live = Color(0xFFFF5C6C)
    val Success = Color(0xFF62D39B)
    val TextPrimary = Color(0xFFF5F7FB)
    val TextSecondary = Color(0xFFA8B3C8)
    val TextMuted = Color(0xFF71809B)
    val ScrimTop = Color(0xE6070A12)
    val ScrimBottom = Color(0xF2070A12)
    val Overlay = Color(0xCC070A12)

    val AccentPalette = listOf(
        Color(0xFF6EA8FF),
        Color(0xFFFFB86B),
        Color(0xFF62D39B),
        Color(0xFFC792EA),
        Color(0xFFFF7E9B),
        Color(0xFF5ED3E8),
    )

    val BackgroundGradient = Brush.verticalGradient(
        listOf(Color(0xFF0B1120), Background, BackgroundDeep),
    )
    val HeroScrim = Brush.verticalGradient(
        0f to Color(0x66070A12),
        0.45f to Color(0x99070A12),
        1f to Color(0xF5070A12),
    )
    val RowFade = Brush.horizontalGradient(
        0f to Color(0x00070A12),
        0.5f to Color(0xFF070A12),
        1f to Color(0xFF070A12),
    )
    val CardScrim = Brush.verticalGradient(
        0f to Color.Transparent,
        0.55f to Color(0x33070A12),
        1f to Color(0xF2070A12),
    )
    val SurfaceGradient = Brush.linearGradient(
        listOf(Color(0xFF182238), Color(0xFF0D1322)),
    )
    val PrimaryGlow = Brush.radialGradient(
        listOf(Primary.copy(alpha = 0.35f), Color.Transparent),
    )
}

private val TvTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 52.sp, lineHeight = 58.sp, letterSpacing = (-0.5).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 48.sp, letterSpacing = (-0.4).sp),
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.2).sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 27.sp, lineHeight = 33.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 23.sp, lineHeight = 29.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 21.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 18.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 20.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.4.sp),
)

private val TvColorScheme = darkColorScheme(
    primary = TvColors.Primary,
    onPrimary = Color(0xFF06101F),
    primaryContainer = TvColors.PrimaryDeep,
    onPrimaryContainer = TvColors.TextPrimary,
    secondary = TvColors.Secondary,
    onSecondary = Color(0xFF241300),
    tertiary = TvColors.Success,
    background = TvColors.Background,
    onBackground = TvColors.TextPrimary,
    surface = TvColors.Surface,
    onSurface = TvColors.TextPrimary,
    surfaceVariant = TvColors.SurfaceElevated,
    onSurfaceVariant = TvColors.TextSecondary,
    outline = TvColors.Outline,
    outlineVariant = TvColors.OutlineSoft,
    error = TvColors.Live,
    onError = Color.White,
    scrim = Color.Black,
)

private val TvShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
fun DispatchTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TvColorScheme,
        typography = TvTypography,
        shapes = TvShapes,
        content = content,
    )
}
