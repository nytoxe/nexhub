package com.redsnap.app.ui.theme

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
import com.redsnap.app.R

object RedSnapColors {
    val Red = Color(0xFFFF3040)
    val Black = Color(0xFF101010)
    val Surface = Color(0xFF1B1B1B)
    val SurfaceHigh = Color(0xFF282828)
    val White = Color(0xFFFFFFFF)
    val Muted = Color(0xFFA6A6A6)
}

/** Réservée au nom REDSNAP. */
val WordmarkFont = FontFamily(Font(R.font.unbounded_extrabold, FontWeight.ExtraBold))

private val Manrope = FontFamily(
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
)

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Float = 0f) = TextStyle(
    fontFamily = Manrope,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = spacing.sp,
)

private val typography = Typography(
    headlineSmall = style(24, 30, FontWeight.ExtraBold, -0.3f),
    titleLarge = style(20, 26, FontWeight.ExtraBold, -0.2f),
    titleMedium = style(17, 24, FontWeight.SemiBold),
    bodyLarge = style(16, 24, FontWeight.Medium),
    bodyMedium = style(15, 22, FontWeight.Medium),
    bodySmall = style(13, 19, FontWeight.Medium),
    labelLarge = style(16, 20, FontWeight.ExtraBold, 0.4f),
    labelMedium = style(13, 18, FontWeight.SemiBold),
    labelSmall = style(12, 16, FontWeight.ExtraBold, 0.4f),
)

@Composable
fun RedSnapTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RedSnapColors.Red,
            onPrimary = RedSnapColors.White,
            background = RedSnapColors.Black,
            onBackground = RedSnapColors.White,
            surface = RedSnapColors.Black,
            onSurface = RedSnapColors.White,
            onSurfaceVariant = RedSnapColors.Muted,
            surfaceContainerHigh = RedSnapColors.Surface,
            surfaceContainerHighest = RedSnapColors.SurfaceHigh,
            outline = RedSnapColors.Muted,
            error = RedSnapColors.Red,
        ),
        typography = typography,
        content = content,
    )
}
