package app.jarvis.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.jarvis.JarvisApp
import app.jarvis.R
import app.jarvis.assistant.EngineState
import app.jarvis.assistant.Phase
import app.jarvis.automation.Scheduler
import app.jarvis.core.Settings

fun statusText(s: EngineState, settings: Settings) = when (s.phase) {
    Phase.LISTENING -> "Je vous écoute"
    Phase.THINKING -> s.activity ?: "Réflexion"
    Phase.SPEAKING -> "Réponse"
    Phase.CONFIRMING -> "Confirmation"
    Phase.IDLE -> when {
        !settings.wakeEnabled -> "Écoute coupée. Touchez le cercle."
        s.wakePausedReason != null -> "En pause : ${s.wakePausedReason}"
        s.wakeActive -> "Dites « ${settings.wakePhrase} »"
        else -> "Écoute inactive. Touchez le cercle."
    }
}

@Composable
fun HomeScreen(vm: AssistantViewModel, permissions: Permissions, onSetup: () -> Unit, onSettings: () -> Unit, onChat: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val aiReady by vm.aiReady.collectAsStateWithLifecycle()
    val next by vm.next.collectAsStateWithLifecycle()
    val silenced by vm.micSilenced.collectAsStateWithLifecycle()
    val notice by vm.voiceNotice.collectAsStateWithLifecycle()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val orb = min(maxWidth * 0.82f, maxHeight * 0.44f)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).heightIn(min = maxHeight - 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("J.A.R.V.I.S", color = Hud.Ice, style = MaterialTheme.typography.headlineMedium)
                IconAction(if (settings.wakeEnabled) R.drawable.ic_mic else R.drawable.ic_mic_off,
                    if (settings.wakeEnabled) "Couper l'écoute permanente" else "Activer l'écoute permanente", if (settings.wakeEnabled) Hud.Cyan else Hud.Muted) {
                    if (settings.wakeEnabled) vm.setWake(false) else permissions.withMic { vm.setWake(true) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.size(orb).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Parler ou arrêter", role = Role.Button) {
                if (state.phase == Phase.IDLE || state.phase == Phase.LISTENING) permissions.withMic(vm.engine::toggleTalk) else vm.engine.stop()
            }) { Orb(state.phase, state.wakeActive, vm::level, Modifier.fillMaxSize()) }
            Spacer(Modifier.height(8.dp))
            Text(statusText(state, settings), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, if (state.phase == Phase.CONFIRMING) Hud.Amber else Hud.Cyan,
                style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Exchange(state, onChat)
            state.confirm?.let { ConfirmPanel(it, vm.engine::answerConfirm) }
            Spacer(Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.error?.let { Alert(it, vm.engine::clearError) }
                if (silenced) Alert("Une autre application utilise le micro. Android ne le partage pas : JARVIS réécoutera dès qu'il sera libre.")
                notice?.let { Alert(it) }
                if (!aiReady) Panel(accent = Hud.Amber, onClick = onSettings) {
                    Text("Reliez une intelligence artificielle", style = MaterialTheme.typography.titleMedium)
                    Note("Ajoutez une clé API pour discuter librement. Les commandes simples fonctionnent déjà sans elle.")
                }
                if (!permissions.ready(settings)) Panel(onClick = onSetup) {
                    Text("Terminer la mise en route", style = MaterialTheme.typography.titleMedium)
                    Note("Quelques autorisations manquent pour répondre pendant vos jeux.")
                }
                next?.let { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    HudIcon(if (it.kind == Scheduler.TIMER) R.drawable.ic_timer else R.drawable.ic_alarm, size = 18); Note(Scheduler.describe(it)) } }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    if (state.phase == Phase.IDLE) {
                        Primary("Parler", Modifier.weight(1f)) { permissions.withMic(vm.engine::toggleTalk) }
                        Secondary("Conversation continue", Modifier.weight(1f)) { permissions.withMic(vm.engine::startConversation) }
                    } else Secondary("Arrêter", Modifier.weight(1f), onClick = vm.engine::stop)
                }
            }
        }
    }
}

@Composable
private fun Exchange(state: EngineState, onChat: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Ouvrir la conversation", onClick = onChat).padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        if (state.heard.isNotBlank()) Text(state.heard, color = Hud.Muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (state.reply.isNotBlank()) Text(state.reply, color = Hud.Ice, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, maxLines = 7, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Alert(text: String, onClose: (() -> Unit)? = null) = Panel(accent = Hud.Amber) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        HudIcon(R.drawable.ic_warning, tint = Hud.Amber)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        onClose?.let { IconAction(R.drawable.ic_close, "Fermer", onClick = it) }
    }
}

@Composable
fun ConfirmPanel(summary: String, onAnswer: (Boolean) -> Unit) = Panel(accent = Hud.Amber) {
    Text(summary, style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        Secondary("Annuler", Modifier.weight(1f), color = Hud.Ice) { onAnswer(false) }
        Primary("Confirmer", Modifier.weight(1f)) { onAnswer(true) }
    }
}

/** Bandeau compact affiché par-dessus le jeu ou l'application en cours. */
@Composable
fun OverlayHud(app: JarvisApp, onClose: () -> Unit) {
    val state by app.engine.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    fun level() = if (state.phase == Phase.SPEAKING) app.speaker.level.value else maxOf(app.microphone.level.value, app.uiLevel.value)
    Surface(Modifier.fillMaxWidth().padding(horizontal = 10.dp), CutCornerShape(topStart = 14.dp, bottomEnd = 14.dp), Hud.Black.copy(alpha = 0.92f), Hud.Ice,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (state.phase == Phase.CONFIRMING) Hud.Amber else Hud.Line)) {
        Column(Modifier.padding(10.dp), Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Orb(state.phase, true, ::level, Modifier.size(60.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (state.phase == Phase.IDLE) "J.A.R.V.I.S" else statusText(state, settings), color = Hud.Cyan, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val text = state.error ?: state.reply.ifBlank { state.heard }
                    AnimatedVisibility(text.isNotBlank()) { Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                }
                IconAction(R.drawable.ic_close, "Arrêter et fermer", onClick = onClose)
            }
            state.confirm?.let { summary ->
                Text(summary, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Secondary("Annuler", Modifier.weight(1f), color = Hud.Ice) { app.engine.answerConfirm(false) }
                    Primary("Confirmer", Modifier.weight(1f)) { app.engine.answerConfirm(true) }
                }
            }
        }
    }
}
