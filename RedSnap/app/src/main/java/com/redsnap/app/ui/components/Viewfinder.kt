package com.redsnap.app.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Les quatre coins du viseur du logo, dessinés sur le bord du composant.
 * À 0, seuls les coins sont visibles ; à 1, ils se rejoignent en un cadre complet.
 */
fun Modifier.viewfinder(
    color: Color,
    radius: Dp,
    stroke: Dp = 3.dp,
    outset: Dp = 0.dp,
    arm: Dp = 18.dp,
    progress: () -> Float = { 0f },
) = drawWithContent {
    drawContent()
    drawViewfinder(color, radius.toPx() + outset.toPx(), stroke.toPx(), outset.toPx(), arm.toPx(), progress())
}

private fun DrawScope.drawViewfinder(
    color: Color, radius: Float, stroke: Float, outset: Float, arm: Float, progress: Float,
) {
    val bounds = Rect(-outset, -outset, size.width + outset, size.height + outset)
    val style = Stroke(stroke, cap = StrokeCap.Round)
    if (progress >= 1f) {
        drawRoundRect(color, bounds.topLeft, bounds.size, CornerRadius(radius), style)
        return
    }
    val sideX = bounds.width - 2 * radius
    val sideY = bounds.height - 2 * radius
    fun armLength(side: Float) = arm.coerceAtMost(side / 2).let { it + (side / 2 - it) * progress }

    // Un coin est un arc de cercle prolongé de chaque côté.
    fun corner(isLeft: Boolean, isTop: Boolean) {
        val dx = if (isLeft) 1f else -1f
        val dy = if (isTop) 1f else -1f
        val x = if (isLeft) bounds.left else bounds.right
        val y = if (isTop) bounds.top else bounds.bottom
        val armX = armLength(sideX)
        val armY = armLength(sideY)
        val path = Path().apply {
            moveTo(x, y + dy * (radius + armY))
            lineTo(x, y + dy * radius)
            quarterArc(x, y, dx, dy, radius)
            lineTo(x + dx * (radius + armX), y)
        }
        drawPath(path, color, style = style)
    }
    corner(isLeft = true, isTop = true)
    corner(isLeft = false, isTop = true)
    corner(isLeft = true, isTop = false)
    corner(isLeft = false, isTop = false)
}

/** Arc de cercle approché par une courbe de Bézier (constante usuelle 0,5523). */
private fun Path.quarterArc(x: Float, y: Float, dx: Float, dy: Float, radius: Float) {
    val k = radius * (1 - 0.5523f)
    cubicTo(x, y + dy * k, x + dx * k, y, x + dx * radius, y)
}
