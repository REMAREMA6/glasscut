package dev.glasscut.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/* Black and white only: every colour in the app is a grey. */
private val Scheme = darkColorScheme(
    primary = Color.White, onPrimary = Color.Black,
    secondary = Color.White, onSecondary = Color.Black,
    primaryContainer = Color(0xFF2A2A2A), onPrimaryContainer = Color.White,
    secondaryContainer = Color(0xFF2A2A2A), onSecondaryContainer = Color.White,
    background = Color.Black, onBackground = Color.White,
    surface = Color.Black, onSurface = Color.White,
    surfaceVariant = Color(0xFF1C1C1C), onSurfaceVariant = Color(0xFFD0D0D0),
    outline = Color(0xFF8A8A8A), error = Color.White, onError = Color.Black,
)

val LocalHaze = compositionLocalOf<HazeState?> { null }

@Composable
fun GlassTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, content = content)

/** Soft white light on black, which the glass panels blur. */
@Composable
fun GlassBackdrop(state: HazeState) {
    Box(
        Modifier
            .fillMaxSize()
            .hazeSource(state)
            .background(Color.Black)
            .drawBehind {
                fun orb(x: Float, y: Float, r: Float, a: Float) {
                    val c = Offset(size.width * x, size.height * y)
                    drawCircle(
                        Brush.radialGradient(listOf(Color.White.copy(alpha = a), Color.Transparent), c, size.width * r),
                        size.width * r, c,
                    )
                }
                orb(0.05f, 0.08f, 0.75f, 0.35f)
                orb(1f, 0.55f, 0.65f, 0.22f)
                orb(0.2f, 0.98f, 0.8f, 0.28f)
            }
    )
}

/** Frosted panel: blur, a faint white tint and a thin bright edge. */
@Composable
fun Modifier.glass(radius: Int = 20): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    val state = LocalHaze.current
    val style = HazeStyle(
        backgroundColor = Color.Black,
        tint = HazeTint(Color.White.copy(alpha = 0.08f)),
        blurRadius = 24.dp,
    )
    val base = clip(shape)
    val frosted = if (state != null) base.hazeEffect(state, style) else base.background(Color.White.copy(alpha = 0.08f))
    return frosted.border(
        1.dp,
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.10f))),
        shape,
    )
}
