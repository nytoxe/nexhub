package app.jarvis.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.jarvis.R

object Hud {
    val Black = Color(0xFF02050A)
    val Panel = Color(0xFF07111C)
    val PanelHigh = Color(0xFF0C1B2B)
    val Line = Color(0xFF17405A)
    val Cyan = Color(0xFF22E3FF)
    val Blue = Color(0xFF1F7BFF)
    val Ice = Color(0xFFE3F8FF)
    val Muted = Color(0xFF8DB2C6)
    val Amber = Color(0xFFFFB547)
    val Red = Color(0xFFFF6B6B)
    val Green = Color(0xFF4BE3A4)

    val Body = FontFamily(
        Font(R.font.rajdhani_regular, FontWeight.Normal), Font(R.font.rajdhani_medium, FontWeight.Medium),
        Font(R.font.rajdhani_semibold, FontWeight.SemiBold), Font(R.font.rajdhani_bold, FontWeight.Bold),
    )
    val Display = FontFamily(Font(R.font.orbitron))
}

private val type = Typography().let {
    fun body(size: Int, line: Int, weight: FontWeight = FontWeight.Medium) = TextStyle(fontFamily = Hud.Body, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)
    it.copy(
        headlineMedium = TextStyle(fontFamily = Hud.Display, fontSize = 22.sp, lineHeight = 28.sp),
        titleLarge = body(22, 26, FontWeight.SemiBold), titleMedium = body(19, 23, FontWeight.SemiBold), titleSmall = body(17, 21, FontWeight.SemiBold),
        bodyLarge = body(18, 24), bodyMedium = body(17, 22), bodySmall = body(15, 19),
        labelLarge = body(17, 20, FontWeight.SemiBold), labelMedium = body(15, 18, FontWeight.SemiBold), labelSmall = body(13, 16, FontWeight.SemiBold),
    )
}

@Composable
fun JarvisTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Hud.Cyan, onPrimary = Hud.Black, secondary = Hud.Blue, onSecondary = Hud.Ice, tertiary = Hud.Amber,
        background = Hud.Black, onBackground = Hud.Ice, surface = Hud.Black, onSurface = Hud.Ice,
        surfaceVariant = Hud.PanelHigh, onSurfaceVariant = Hud.Muted, surfaceContainer = Hud.Panel, surfaceContainerHigh = Hud.PanelHigh,
        surfaceContainerHighest = Hud.PanelHigh, surfaceContainerLow = Hud.Panel, outline = Hud.Line, outlineVariant = Hud.Line, error = Hud.Red, onError = Hud.Black,
    ),
    typography = type,
    content = content,
)
