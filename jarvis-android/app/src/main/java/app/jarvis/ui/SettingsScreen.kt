package app.jarvis.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.jarvis.BuildConfig
import app.jarvis.R
import app.jarvis.ai.Providers
import app.jarvis.core.Secrets
import app.jarvis.core.Settings
import app.jarvis.core.SttEngine
import app.jarvis.core.TtsEngine
import java.util.Locale

@Composable
fun SettingsScreen(p: Permissions, onSetup: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val secrets by vm.secrets.collectAsStateWithLifecycle()
    fun set(change: (Settings) -> Settings) = vm.set(change)

    Screen("Paramètres") {
        item { Panel(onClick = onSetup) { Text("Mise en route et autorisations", style = MaterialTheme.typography.titleMedium); Note(if (p.ready(s)) "Tout est accordé." else "Des autorisations manquent.") } }

        item { SectionTitle("Intelligence artificielle") }
        item { AiPanel(p, vm, s, secrets) }

        item { SectionTitle("Écoute") }
        item {
            Panel {
                Toggle("Écoute permanente", "Réveil par le mot-clé, même dans un jeu. Le son est analysé sur le téléphone et n'est pas enregistré.", s.wakeEnabled) { on -> if (on) p.withMic { vm.setWake(true) } else vm.setWake(false) }
                PhraseEditor(s, vm)
                Tuner(s, vm)
                PauseSlider(s, vm)
                Toggle("Écouter écran éteint", "Consomme davantage de batterie.", s.listenScreenOff) { v -> set { it.copy(listenScreenOff = v) } }
                Toggle("Pause sous 15 % de batterie", null, s.pauseOnLowBattery) { v -> set { it.copy(pauseOnLowBattery = v) } }
                Toggle("Couper la parole à JARVIS", "Dites le mot-clé pendant qu'il parle. Peu fiable si le haut-parleur est fort.", s.bargeIn) { v -> set { it.copy(bargeIn = v) } }
                Toggle("Conversation continue", "Il réécoute après chaque réponse, jusqu'à 30 secondes de silence ou « merci ». Ensuite, dites le mot-clé.", s.continuousConversation) { v -> set { it.copy(continuousConversation = v) } }
                Toggle("Animation par-dessus les applications", "En bas de l'écran, avec votre texte écrit en direct.", s.overlay) { v -> set { it.copy(overlay = v) } }
                Toggle("Signal sonore", null, s.chime) { v -> set { it.copy(chime = v) } }
                Text("Reconnaissance vocale", style = MaterialTheme.typography.titleSmall)
                Choices { Choice("Sur le téléphone", s.sttEngine == SttEngine.LOCAL) { set { it.copy(sttEngine = SttEngine.LOCAL) } }
                    if (vm.googleAvailable()) Choice("Service Google", s.sttEngine == SttEngine.GOOGLE) { set { it.copy(sttEngine = SttEngine.GOOGLE) } } }
                Note("Juste après le mot-clé, la reconnaissance se fait toujours sur le téléphone.")
            }
        }

        item { SectionTitle("Voix de JARVIS") }
        item { VoicePanel(p, vm, s, secrets) }

        item { SectionTitle("Vous et vos données") }
        item {
            Panel {
                Field(s.userName, "Comment JARVIS vous appelle") { v -> set { it.copy(userName = v.take(40)) } }
                Toggle("Annoncer les rappels à voix haute", null, s.announceReminders) { v -> set { it.copy(announceReminders = v) } }
                Text("Conserver l'historique", style = MaterialTheme.typography.titleSmall)
                Choices { listOf(0 to "Toujours", 7 to "7 jours", 30 to "30 jours", 90 to "90 jours").forEach { (d, t) -> Choice(t, s.historyDays == d) { set { it.copy(historyDays = d) } } } }
                Note("L'historique, la mémoire et les réglages restent sur ce téléphone. Vos demandes et le contexte utile sont envoyés au fournisseur d'IA choisi.")
            }
        }
        item { Note("JARVIS ${BuildConfig.VERSION_NAME}. Moteurs vocaux : sherpa-onnx, Kroko (Banafo) et Supertonic. Usage personnel.") }
    }
}

@Composable
private fun Choices(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun AiPanel(p: Permissions, vm: SettingsViewModel, s: Settings, secrets: Set<String>) {
    val check by vm.ai.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val info = Providers.info(s.provider)
    val model = s.models[s.provider].orEmpty()
    val saved = Secrets.llm(s.provider) in secrets
    fun setModel(m: String) = vm.set { it.copy(models = it.models + (it.provider to m)) }
    Panel {
        Choices { Providers.all.forEach { x -> Choice(x.name, s.provider == x.id) { vm.set { it.copy(provider = x.id) }; vm.resetAi() } } }
        Note(info.note)
        if (s.provider == Providers.CUSTOM) Field(s.customBaseUrl, "Adresse de l'API", help = "Exemple : https://mon-serveur.fr/v1") { v -> vm.set { it.copy(customBaseUrl = v.trim()) } }
        SecretField("Clé API ${info.name}", saved) { vm.saveSecret(Secrets.llm(s.provider), it) }
        if (info.keyUrl.isNotBlank() && !saved) LinkRow(R.drawable.ic_key, "Créer une clé chez ${info.name}") { p.open(Intent(Intent.ACTION_VIEW, Uri.parse(info.keyUrl))) }
        Field(model, "Modèle", help = if (info.defaultModel.isNotBlank()) "Vide : ${info.defaultModel}" else "Chargez la liste pour en choisir un.") { setModel(it.trim()) }
        if (s.provider == Providers.OPENROUTER) Choices {
            Choice("Rapide (conseillé)", model.isBlank()) { setModel("") }
            Choice("Gratuit", model == "openrouter/free") { setModel("openrouter/free") }
        }
        if (model == "openrouter/free") Note("Plus lent et limité en nombre de demandes. Certains hébergeurs gratuits peuvent conserver vos échanges.")
        if (models.isNotEmpty()) Choices { models.filter { model.isBlank() || model in models || model in it }.take(80).forEach { m -> Choice(m, m == model) { setModel(m) } } }
        if (s.provider == Providers.ANTHROPIC) {
            Text("Profondeur de réflexion", style = MaterialTheme.typography.titleSmall)
            Choices { listOf("low" to "Rapide", "medium" to "Équilibrée", "high" to "Approfondie").forEach { (id, t) -> Choice(t, s.effort == id) { vm.set { it.copy(effort = id) } } } }
        }
        val usable = saved || s.provider == Providers.CUSTOM
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Secondary("Tester", enabled = usable && !check.running, onClick = vm::testAi)
            Secondary("Liste des modèles", enabled = usable && !check.running, onClick = vm::loadModels)
        }
        CheckText(check)
    }
}

@Composable
private fun PhraseEditor(s: Settings, vm: SettingsViewModel) {
    var phrase by remember(s.wakePhrase) { mutableStateOf(s.wakePhrase) }
    val changed = phrase.trim() != s.wakePhrase
    Field(phrase, "Mot-clé", help = if (changed && !vm.validPhrase(phrase)) "Entre 4 et 30 lettres, sans chiffre." else "« Jarvis » ou « Jarvis, réveille-toi » fonctionnent tous les deux avec « Jarvis ».") { phrase = it }
    if (changed) Primary("Utiliser ce mot-clé", enabled = vm.validPhrase(phrase)) { vm.set { it.copy(wakePhrase = phrase.trim()) } }
}

@Composable
private fun PauseSlider(s: Settings, vm: SettingsViewModel) {
    var value by remember(s.endPause) { mutableFloatStateOf(s.endPause) }
    Text("Attente après votre phrase : ${String.format(Locale.FRENCH, "%.1f", value)} s", style = MaterialTheme.typography.titleSmall)
    Slider(value, { value = it }, valueRange = 1f..5f, steps = 7, onValueChangeFinished = { vm.set { it.copy(endPause = value) } })
    Note("Silence nécessaire avant que JARVIS réponde. Augmentez s'il vous coupe, diminuez pour aller plus vite. Le service Google peut ne pas en tenir compte.")
}

/** Réglage de la sensibilité avec retour en direct du micro et du détecteur. */
@Composable
private fun Tuner(s: Settings, vm: SettingsViewModel) {
    var value by remember(s.wakeSensitivity) { mutableFloatStateOf(s.wakeSensitivity) }
    var testing by remember { mutableStateOf(false) }
    val level by vm.micLevel.collectAsStateWithLifecycle()
    val last by vm.lastWakeAt.collectAsStateWithLifecycle()
    val active by vm.wakeActive.collectAsStateWithLifecycle()
    val count by vm.detections.collectAsStateWithLifecycle()
    var from by remember { mutableStateOf(0L) }
    LaunchedEffect(last) { if (testing && last > from) vm.detections.value++ }
    DisposableEffect(Unit) { onDispose { vm.tuning(false) } }

    Text("Sensibilité du mot-clé", style = MaterialTheme.typography.titleSmall)
    Slider(value, { value = it }, onValueChangeFinished = { vm.set { it.copy(wakeSensitivity = value) } })
    Note("À gauche, moins de réveils par erreur. À droite, il entend mieux de loin ou pendant un jeu.")
    if (testing) {
        LinearProgressIndicator({ level }, Modifier.fillMaxWidth(), Hud.Cyan, Hud.PanelHigh)
        Note(if (!active) "Le détecteur ne tourne pas : vérifiez le micro et l'écoute permanente." else if (count == 0) "Dites « ${s.wakePhrase} »…" else "Mot-clé reconnu $count fois.", if (active) Hud.Cyan else Hud.Amber)
    }
    Secondary(if (testing) "Terminer l'essai" else "Essayer le mot-clé", enabled = s.wakeEnabled || testing) {
        testing = !testing
        from = System.currentTimeMillis()
        vm.tuning(testing)
    }
}

@Composable
private fun VoicePanel(p: Permissions, vm: SettingsViewModel, s: Settings, secrets: Set<String>) {
    val voices by vm.voices.collectAsStateWithLifecycle()
    val check by vm.voiceCheck.collectAsStateWithLifecycle()
    val notice by vm.voiceNotice.collectAsStateWithLifecycle()
    var rate by remember(s.speechRate) { mutableFloatStateOf(s.speechRate) }
    Panel {
        Choices {
            Choice("Neuronale, hors ligne", s.ttsEngine == TtsEngine.NEURAL) { vm.set { it.copy(ttsEngine = TtsEngine.NEURAL) } }
            Choice("Voix du téléphone", s.ttsEngine == TtsEngine.SYSTEM) { vm.set { it.copy(ttsEngine = TtsEngine.SYSTEM) } }
            Choice("ElevenLabs", s.ttsEngine == TtsEngine.ELEVENLABS) { vm.set { it.copy(ttsEngine = TtsEngine.ELEVENLABS) } }
        }
        when (s.ttsEngine) {
            TtsEngine.NEURAL -> Choices { (5..9).forEach { v -> Choice("Homme ${v - 4}", s.neuralVoice == v) { vm.set { it.copy(neuralVoice = v) } } }; (0..4).forEach { v -> Choice("Femme ${v + 1}", s.neuralVoice == v) { vm.set { it.copy(neuralVoice = v) } } } }
            TtsEngine.SYSTEM -> Note("La plus légère. Utilise la synthèse vocale installée dans Android.")
            TtsEngine.ELEVENLABS -> {
                val saved = Secrets.ELEVENLABS in secrets
                Note("La plus naturelle. Demande Internet et un compte ElevenLabs : le texte des réponses leur est envoyé.")
                SecretField("Clé ElevenLabs", saved) { vm.saveSecret(Secrets.ELEVENLABS, it) }
                if (saved) Secondary("Charger mes voix", enabled = !check.running, onClick = vm::loadVoices)
                else LinkRow(R.drawable.ic_key, "Créer une clé ElevenLabs") { p.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://elevenlabs.io/app/settings/api-keys"))) }
                CheckText(check)
                if (voices.isNotEmpty()) Choices { voices.forEach { (id, name) -> Choice(name, s.elevenVoiceId == id) { vm.set { it.copy(elevenVoiceId = id) } } } }
            }
        }
        Text("Vitesse : ${String.format(Locale.FRENCH, "%.2f", rate)}", style = MaterialTheme.typography.titleSmall)
        Slider(rate, { rate = it }, valueRange = 0.7f..1.6f, onValueChangeFinished = { vm.set { it.copy(speechRate = rate) } })
        Secondary("Écouter un extrait", onClick = vm::preview)
        val delay by vm.lastDelay.collectAsStateWithLifecycle()
        if (delay > 0) Note("Dernière réponse : ${String.format(Locale.FRENCH, "%.1f", delay / 1000f)} s entre la fin de l'écoute et le premier mot.", Hud.Cyan)
        notice?.let { Note(it, Hud.Amber) }
        Toggle("Lire aussi les réponses aux messages écrits", null, s.speakTypedReplies) { v -> vm.set { it.copy(speakTypedReplies = v) } }
    }
}
