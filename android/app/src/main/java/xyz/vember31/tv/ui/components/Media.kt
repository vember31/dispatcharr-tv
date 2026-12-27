package xyz.vember31.tv.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import xyz.vember31.tv.ui.theme.TvColors
import kotlin.math.abs

@Composable
fun PosterArtwork(
    url: String?,
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    monogramSize: Int = 34,
) {
    val accent = TvColors.AccentPalette[abs((title.hashCode()) % TvColors.AccentPalette.size)]
    var failed by remember(url) { mutableStateOf(false) }
    val hasArtwork = !url.isNullOrBlank()
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.42f), TvColors.SurfaceElevated, TvColors.Surface))),
        contentAlignment = Alignment.Center,
    ) {
        if (!hasArtwork || failed) {
            Text(
                text = monogram(title),
                color = Color.White.copy(alpha = 0.72f),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = monogramSize.sp, fontWeight = FontWeight.Bold),
            )
        }
        if (hasArtwork) {
            AsyncImage(
                model = url,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onState = { state -> failed = state is AsyncImagePainter.State.Error },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun LogoArtwork(
    url: String?,
    name: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    padding: Dp = 8.dp,
    showMonogram: Boolean = true,
) {
    val accent = TvColors.AccentPalette[abs((name.hashCode()) % TvColors.AccentPalette.size)]
    var failed by remember(url) { mutableStateOf(false) }
    val hasLogo = !url.isNullOrBlank()
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f)),
        contentAlignment = Alignment.Center,
    ) {
        // Only fall back to generated initials when there is no logo URL or
        // the image failed to load. Never paint initials behind a real logo:
        // transparent PNGs would otherwise show the letters through them.
        if (showMonogram && (!hasLogo || failed)) {
            Text(
                text = initials(name),
                color = accent,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
        if (hasLogo) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                onState = { state -> failed = state is AsyncImagePainter.State.Error },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        }
    }
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val offset by transition.animateFloat(
        initialValue = -600f,
        targetValue = 1400f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerOffset",
    )
    val brush = Brush.linearGradient(
        colors = listOf(TvColors.SurfaceElevated, TvColors.SurfaceHigh, TvColors.SurfaceElevated),
        start = Offset(offset, 0f),
        end = Offset(offset + 500f, 300f),
    )
    Box(modifier = modifier.clip(shape).background(brush))
}

@Composable
fun QrCode(
    content: String,
    modifier: Modifier = Modifier,
    size: Dp = 260.dp,
) {
    val bitmap: ImageBitmap? = remember(content) {
        runCatching {
            val matrix = QRCodeWriter().encode(
                content,
                BarcodeFormat.QR_CODE,
                512,
                512,
                mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"),
            )
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                val offset = y * w
                for (x in 0 until w) {
                    pixels[offset + x] = if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
                }
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = "Sign-in QR code",
            contentScale = ContentScale.Fit,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White)
                .padding(10.dp),
        )
    }
}

fun monogram(text: String): String {
    val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return when {
        words.isEmpty() -> "TV"
        words.size == 1 -> words[0].take(2).uppercase()
        else -> (words[0].take(1) + words[1].take(1)).uppercase()
    }
}

fun initials(text: String): String {
    val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() && it.first().isLetterOrDigit() }
    return when {
        words.isEmpty() -> "TV"
        words.size == 1 -> words[0].take(2).uppercase()
        else -> (words[0].take(1) + words[1].take(1)).uppercase()
    }
}

@Suppress("unused")
private fun strokeOutline(color: Color, width: Float = 2f): Stroke = Stroke(width = width).also { color.hashCode() }
