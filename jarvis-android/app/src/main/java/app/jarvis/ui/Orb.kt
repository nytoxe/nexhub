package app.jarvis.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.jarvis.assistant.Phase
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Le cœur de JARVIS : ses anneaux suivent l'état, ses barres suivent le son réel. */
@Composable
fun Orb(phase: Phase, active: Boolean, level: () -> Float, modifier: Modifier = Modifier) {
    val color by animateColorAsState(
        when {
            phase == Phase.CONFIRMING -> Hud.Amber
            phase == Phase.THINKING -> Hud.Blue
            phase == Phase.IDLE && !active -> Color(0xFF2B6C8C)
            else -> Hud.Cyan
        }, tween(450), label = "couleur",
    )
    val speed by rememberUpdatedState(when (phase) { Phase.IDLE -> 0.35f; Phase.LISTENING -> 0.8f; Phase.THINKING -> 3f; Phase.SPEAKING -> 1.2f; Phase.CONFIRMING -> 0.5f })
    val read by rememberUpdatedState(level)
    var t by remember { mutableFloatStateOf(0f) }
    var loud by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            t += dt * speed
            val target = read()
            loud += (target - loud) * (dt * if (target > loud) 22f else 7f).coerceAtMost(1f)
        }
    }

    Canvas(modifier) {
        val r = size.minDimension / 2
        val c = center
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.20f + loud * 0.25f), Color.Transparent), c, r), r, c)

        // Barres de son, disposées en couronne.
        val bars = 72
        val inner = r * 0.60f
        for (i in 0 until bars) {
            val a = i / bars.toFloat() * 2 * PI.toFloat() - PI.toFloat() / 2
            val wave = 0.5f + 0.5f * sin(i * 0.62f + t * 6f) * cos(i * 0.23f - t * 3.4f)
            val h = r * (0.025f + 0.20f * loud * wave)
            val dir = Offset(cos(a), sin(a))
            drawLine(color.copy(alpha = 0.45f + 0.55f * loud), c + dir * inner, c + dir * (inner + h), 2.5.dp.toPx(), StrokeCap.Round)
        }

        ring(c, r * 0.94f, color.copy(alpha = 0.35f), 1.dp.toPx(), 0f, 360f)
        for (i in 0 until 60) {
            val a = i * 6f / 180f * PI.toFloat() + t * 0.10f
            val dir = Offset(cos(a), sin(a))
            val long = i % 5 == 0
            drawLine(color.copy(alpha = if (long) 0.7f else 0.28f), c + dir * (r * if (long) 0.885f else 0.905f), c + dir * (r * 0.925f), 1.5.dp.toPx())
        }
        for (k in 0..2) ring(c, r * 0.84f, color.copy(alpha = 0.85f), 3.dp.toPx(), t * 40f + k * 120f, 62f)
        for (k in 0..1) ring(c, r * 0.52f, color.copy(alpha = 0.7f), 2.dp.toPx(), -t * 65f + k * 180f, 110f)
        ring(c, r * 0.46f, color.copy(alpha = 0.3f), 6.dp.toPx(), t * 25f, 250f)

        val pulse = r * (0.29f + 0.012f * sin(t * 3f) + 0.05f * loud)
        drawCircle(Brush.radialGradient(0f to Hud.Ice, 0.35f to color, 1f to color.copy(alpha = 0.05f), center = c, radius = pulse), pulse, c)
        drawCircle(color, pulse, c, style = Stroke(1.5.dp.toPx()))
    }
}

private fun DrawScope.ring(c: Offset, radius: Float, color: Color, width: Float, start: Float, sweep: Float) =
    drawArc(color, start, sweep, false, Offset(c.x - radius, c.y - radius), Size(radius * 2, radius * 2), style = Stroke(width, cap = StrokeCap.Butt))
