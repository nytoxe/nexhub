package app.jarvis.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jarvis.JarvisApp
import app.jarvis.assistant.Phase
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Bandeau du bas de l'écran : ondes animées par le son réel, « Je vous écoute »
 * et le texte qui s'écrit pendant que l'utilisateur parle.
 */
@Composable
fun ListeningPanel(app: JarvisApp, visible: Boolean, onClose: () -> Unit) {
    val state by app.engine.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val shown by animateFloatAsState(if (visible && entered) 1f else 0f, tween(PANEL_ANIMATION_MS), label = "entrée")
    val color by animateColorAsState(when (state.phase) { Phase.CONFIRMING -> Hud.Amber; Phase.THINKING -> Hud.Blue; else -> Hud.Cyan }, tween(300), label = "couleur")
    fun level() = if (state.phase == Phase.SPEAKING) app.speaker.level.value else maxOf(app.microphone.level.value, app.uiLevel.value)

    val title = when {
        state.error != null -> "Un problème est survenu"
        state.phase == Phase.IDLE -> "J.A.R.V.I.S"
        else -> statusText(state, settings)
    }
    val body = when {
        state.error != null -> state.error.orEmpty()
        state.phase == Phase.LISTENING -> state.heard.ifBlank { state.reply }
        state.phase == Phase.THINKING -> state.reply.ifBlank { state.heard }
        state.phase == Phase.CONFIRMING -> state.confirm.orEmpty()
        else -> state.reply.ifBlank { state.heard }
    }

    Box(Modifier.fillMaxWidth().graphicsLayer { alpha = shown; translationY = (1 - shown) * size.height * 0.5f }, Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.28f to Hud.Black.copy(alpha = 0.88f), 1f to Hud.Black))
                .clickable(onClickLabel = "Arrêter et fermer", enabled = state.phase != Phase.CONFIRMING, onClick = onClose)
                .padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
        ) {
            Waves(color, state.phase, ::level, Modifier.fillMaxWidth().height(76.dp))
            Text(title, color = color, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (body.isNotBlank()) Text(
                // Une longue dictée défile : on garde toujours les derniers mots à l'écran.
                if (state.phase == Phase.LISTENING && body.length > 150) "…" + body.takeLast(150).substringAfter(' ') else body,
                Modifier.widthIn(max = 520.dp), if (state.phase == Phase.THINKING && state.reply.isBlank()) Hud.Muted else Hud.Ice,
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis,
            )
            if (state.phase == Phase.CONFIRMING) Row(Modifier.widthIn(max = 420.dp).padding(top = 6.dp), Arrangement.spacedBy(10.dp)) {
                Secondary("Annuler", Modifier.weight(1f), color = Hud.Ice) { app.engine.answerConfirm(false) }
                Primary("Confirmer", Modifier.weight(1f)) { app.engine.answerConfirm(true) }
            }
        }
    }
}

const val PANEL_ANIMATION_MS = 260

/** Ondes superposées : calmes dans le silence, amples quand la voix monte. */
@Composable
private fun Waves(color: Color, phase: Phase, level: () -> Float, modifier: Modifier) {
    val read by rememberUpdatedState(level)
    val current by rememberUpdatedState(phase)
    var t by remember { mutableFloatStateOf(0f) }
    var loud by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            t += dt * if (current == Phase.THINKING) 2.2f else 1f
            val target = if (current == Phase.THINKING) 0.28f else read()
            loud += (target - loud) * (dt * if (target > loud) 20f else 6f).coerceAtMost(1f)
        }
    }
    Canvas(modifier) {
        val middle = size.height * 0.55f
        val lines = listOf(Triple(color, 1f, 1.6f), Triple(Hud.Blue, 0.72f, 2.3f), Triple(Hud.Ice, 0.42f, 3.1f), Triple(color, 0.55f, 1.1f))
        lines.forEachIndexed { k, (tint, scale, frequency) ->
            val amplitude = size.height * 0.42f * scale * (0.10f + 0.90f * loud)
            val path = Path()
            val steps = 72
            for (i in 0..steps) {
                val x = i / steps.toFloat()
                val envelope = sin(PI.toFloat() * x).pow(2)
                val y = middle + amplitude * envelope * sin(2 * PI.toFloat() * frequency * x + t * (3.2f + k) * if (k % 2 == 0) 1 else -1)
                if (i == 0) path.moveTo(0f, y) else path.lineTo(x * size.width, y)
            }
            val brush = Brush.horizontalGradient(0f to Color.Transparent, 0.5f to tint, 1f to Color.Transparent)
            drawPath(path, brush, 0.22f, Stroke(9.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            drawPath(path, brush, 0.95f, Stroke(2.2.dp.toPx(), cap = StrokeCap.Round), blendMode = BlendMode.Plus)
        }
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.10f + 0.25f * loud), Color.Transparent), Offset(size.width / 2, middle), size.width * 0.3f), size.width * 0.3f, Offset(size.width / 2, middle))
    }
}
