package io.github.chibisueru.hexcloud.shared.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.max
import kotlin.math.sqrt

/*
 * The app's own look (when the colors don't come from the system): the same as the flutterhex
 * Nextcloud, purple #8366DC on a near-black purple, the hex cube's violets for what stands out.
 */

val HexLightColors = lightColorScheme(
    primary = Color(0xFF6A4FC4), onPrimary = Color.White,
    primaryContainer = Color(0xFFE8DEFF), onPrimaryContainer = Color(0xFF22005D),
    inversePrimary = Color(0xFFCDBDFF),
    secondary = Color(0xFF625B71), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8DEF8), onSecondaryContainer = Color(0xFF1E192B),
    tertiary = Color(0xFF8A4A7E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFD7F2), onTertiaryContainer = Color(0xFF390736),
    background = Color(0xFFFDF8FF), onBackground = Color(0xFF1D1A22),
    surface = Color(0xFFFDF8FF), onSurface = Color(0xFF1D1A22),
    surfaceVariant = Color(0xFFE7E0EB), onSurfaceVariant = Color(0xFF49454E),
    surfaceTint = Color(0xFF6A4FC4),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F2FB),
    surfaceContainer = Color(0xFFF2ECF5), surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0EA),
    outline = Color(0xFF7A757F), outlineVariant = Color(0xFFCBC4CF),
)

val HexDarkColors = darkColorScheme(
    // Nextcloud's buttons: #8366DC with white on it.
    primary = Color(0xFF8366DC), onPrimary = Color.White,
    primaryContainer = Color(0xFF33206E), onPrimaryContainer = Color(0xFFE9DDFF),
    inversePrimary = Color(0xFF5A3DB8),
    secondary = Color(0xFFCBBEF0), onSecondary = Color(0xFF2E2350),
    secondaryContainer = Color(0xFF2E2450), onSecondaryContainer = Color(0xFFE6DEFF),
    tertiary = Color(0xFFE7B6E0), onTertiary = Color(0xFF4A1F45),
    tertiaryContainer = Color(0xFF3A1D5C), onTertiaryContainer = Color(0xFFFFD8F3),
    background = Color(0xFF120F17), onBackground = Color(0xFFE8E1F0),
    surface = Color(0xFF120F17), onSurface = Color(0xFFE8E1F0),
    surfaceVariant = Color(0xFF2A2436), onSurfaceVariant = Color(0xFFCAC2D8),
    surfaceTint = Color(0xFF8366DC),
    surfaceContainerLowest = Color(0xFF0D0B11), surfaceContainerLow = Color(0xFF1A1622),
    surfaceContainer = Color(0xFF1F1A2A), surfaceContainerHigh = Color(0xFF292336),
    surfaceContainerHighest = Color(0xFF342D42),
    outline = Color(0xFF938BA3), outlineVariant = Color(0xFF3F384D),
)

/** True where the pages go over [HexBackdrop]: their own backgrounds are then see-through. */
val LocalHexBackdrop = staticCompositionLocalOf { false }

/** A page's background: see-through over the backdrop, the surface color otherwise. */
@Composable
fun pageColor(): Color = if (LocalHexBackdrop.current) Color.Transparent else MaterialTheme.colorScheme.surface

/** The whole app's background: with the app's own dark look, the glows and hex grid of the Nextcloud login. */
@Composable
fun AppSurface(content: @Composable () -> Unit) {
    val backdrop = LocalHexBackdrop.current
    Box(Modifier.fillMaxSize()) {
        if (backdrop) HexBackdrop(Modifier.fillMaxSize())
        // See-through gives no text color of its own: the surface's is said outright.
        Surface(Modifier.fillMaxSize(), color = if (backdrop) Color.Transparent else MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface, content = content)
    }
}

/**
 * Near-black purple with three soft violet glows (top left, right, bottom) and a faint hex grid
 * that fades out downward: the flutterhex Nextcloud's background, drawn to fit any size.
 */
@Composable
fun HexBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawRect(Color(0xFF120F17))
        val unit = max(size.width, size.height) / 2560f
        fun glow(x: Float, y: Float, r: Float, c: Color, a: Float) {
            val center = Offset(x * size.width, y * size.height)
            val radius = r * unit
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = a), c.copy(alpha = 0f)), center, radius), radius, center)
        }
        glow(0.12f, 0.10f, 760f, Color(0xFF4B2A9E), 0.75f)
        glow(0.90f, 0.36f, 720f, Color(0xFF2E1F6E), 0.8f)
        glow(0.49f, 0.87f, 640f, Color(0xFF3A1D5C), 0.6f)
        // The hex grid: pointy-top cells, strongest at the top middle.
        val side = 34f * unit.coerceAtLeast(0.6f)
        val w = side * sqrt(3f)
        val rowH = side * 1.5f
        val hex = Path()
        var row = 0
        var y = 0f
        while (y < size.height * 0.8f + side) {
            val shift = if (row % 2 == 1) w / 2 else 0f
            var x = -w + shift
            while (x < size.width + w) {
                hex.moveTo(x, y - side)
                hex.lineTo(x + w / 2, y - side / 2); hex.lineTo(x + w / 2, y + side / 2)
                hex.lineTo(x, y + side); hex.lineTo(x - w / 2, y + side / 2); hex.lineTo(x - w / 2, y - side / 2); hex.close()
                x += w
            }
            y += rowH; row++
        }
        drawPath(hex, Brush.radialGradient(
            0.2f to Color(0xFFBEA0FF).copy(alpha = 0.07f), 0.8f to Color(0xFFBEA0FF).copy(alpha = 0f),
            center = Offset(size.width / 2, 0f), radius = max(size.width, size.height) * 0.9f,
        ), style = Stroke(1.5f * unit.coerceAtLeast(0.6f)))
    }
}
