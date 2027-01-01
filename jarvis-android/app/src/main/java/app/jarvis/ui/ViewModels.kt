package app.jarvis.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.jarvis.JarvisApp
import app.jarvis.assistant.JarvisService
import app.jarvis.assistant.Phase
import app.jarvis.automation.Outcome
import app.jarvis.automation.ToolContext
import app.jarvis.core.Secrets
import app.jarvis.core.Settings
import app.jarvis.core.normalized
import app.jarvis.data.Memory
import app.jarvis.data.Message
import app.jarvis.data.Schedule
import app.jarvis.data.Task
import app.jarvis.voice.WakePhrase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject

abstract class JarvisViewModel(app: Application) : AndroidViewModel(app) {
    protected val jarvis = app as JarvisApp
    val settings = jarvis.settings.state
    val secrets = jarvis.secrets.present
    protected fun <T> Flow<T>.keep(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initial)
    fun set(change: (Settings) -> Settings) = jarvis.settings.update(change)

    /** Allume ou coupe l'écoute permanente. Le micro doit déjà être autorisé. */
    fun setWake(on: Boolean) {
        set { it.copy(wakeEnabled = on) }
        if (on) JarvisService.start(jarvis)
    }
}

/** Accueil et conversation. */
class AssistantViewModel(app: Application) : JarvisViewModel(app) {
    val engine = jarvis.engine
    val state = engine.state
    val micSilenced = jarvis.microphone.silenced
    val voiceNotice = jarvis.speaker.notice

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages = state.map { it.conversationId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList<Message>()) else jarvis.db.conversations().messages(id) }.keep(emptyList())

    val aiReady = combine(settings, secrets) { _, _ -> jarvis.brain.isConfigured() }.keep(jarvis.brain.isConfigured())
    val next = jarvis.db.schedules().active().map { it.firstOrNull() }.keep(null)

    /** Niveau sonore réel : la voix de JARVIS quand il parle, le micro quand il écoute. */
    fun level(): Float = when (state.value.phase) {
        Phase.SPEAKING -> jarvis.speaker.level.value
        Phase.LISTENING, Phase.CONFIRMING -> maxOf(jarvis.microphone.level.value, jarvis.uiLevel.value, jarvis.speaker.level.value)
        else -> 0f
    }

    fun micAllowed() = jarvis.microphone.hasPermission()
}

class CommandsViewModel(app: Application) : JarvisViewModel(app) {
    val schedules = jarvis.db.schedules().active().keep(emptyList())
    val tasks = jarvis.db.tasks().all().keep(emptyList())
    val outcome = MutableStateFlow<Outcome?>(null)

    fun run(tool: String, args: JsonObject) {
        viewModelScope.launch {
            // L'utilisateur vient d'appuyer sur le bouton : c'est sa confirmation.
            val ctx = ToolContext(voice = false, foregroundUi = true, userText = "", confirmer = { true })
            outcome.value = jarvis.tools.run(tool, args, ctx)
        }
    }

    fun ask(text: String) = jarvis.engine.sendText(text)
    fun cancel(s: Schedule) { viewModelScope.launch { jarvis.scheduler.cancel(s.id) } }
    fun addTask(title: String) { viewModelScope.launch { jarvis.db.tasks().insert(Task(title = title.trim())) } }
    fun toggle(t: Task) { viewModelScope.launch { jarvis.db.tasks().update(t.copy(done = !t.done)) } }
    fun delete(t: Task) { viewModelScope.launch { jarvis.db.tasks().delete(t) } }
}

class MemoryViewModel(app: Application) : JarvisViewModel(app) {
    val query = MutableStateFlow("")
    val category = MutableStateFlow<String?>(null)
    val memories = combine(jarvis.db.memories().all(), query, category) { all, q, c ->
        all.filter { (c == null || it.category == c) && (q.isBlank() || q.normalized() in it.content.normalized()) }
    }.keep(emptyList())

    fun save(existing: Memory?, category: String, content: String) {
        viewModelScope.launch {
            if (existing == null) jarvis.db.memories().insert(Memory(category = category, content = content.trim()))
            else jarvis.db.memories().update(existing.copy(category = category, content = content.trim(), updatedAt = System.currentTimeMillis()))
        }
    }

    fun delete(m: Memory) { viewModelScope.launch { jarvis.db.memories().delete(m) } }
    fun clear() { viewModelScope.launch { jarvis.db.memories().clear() } }
}

class HistoryViewModel(app: Application) : JarvisViewModel(app) {
    val conversations = jarvis.db.conversations().all().keep(emptyList())
    val actions = jarvis.db.actions().all().keep(emptyList())

    fun open(id: Long) = jarvis.engine.openConversation(id)
    fun delete(id: Long) {
        viewModelScope.launch {
            if (jarvis.engine.state.value.conversationId == id) { jarvis.engine.stop(); jarvis.engine.openConversation(null) }
            jarvis.db.conversations().delete(id)
        }
    }
    fun clearConversations() { jarvis.engine.stop(); jarvis.engine.openConversation(null); viewModelScope.launch { jarvis.db.conversations().clear() } }
    fun clearActions() { viewModelScope.launch { jarvis.db.actions().clear() } }
}

/** Résultat d'une vérification réelle (clé, connexion…). */
data class Check(val running: Boolean = false, val ok: Boolean = false, val text: String = "")

class IntegrationsViewModel(app: Application) : JarvisViewModel(app) {
    val discord = MutableStateFlow(Check())
    val guilds = MutableStateFlow<List<String>>(emptyList())
    val botId = MutableStateFlow<String?>(null)

    fun saveSecret(name: String, value: String) {
        jarvis.secrets.set(name, value)
        if (name == Secrets.DISCORD) {
            jarvis.discordApi.forgetCache(); guilds.value = emptyList(); botId.value = null; discord.value = Check()
            viewModelScope.launch { jarvis.discordGateway.stop() }
            if (value.isNotBlank()) { set { it.copy(discordEnabled = true) }; testDiscord() }
        }
    }

    fun setDiscord(on: Boolean) {
        set { it.copy(discordEnabled = on) }
        if (!on) viewModelScope.launch { jarvis.discordGateway.stop() }
    }

    fun testDiscord() {
        viewModelScope.launch {
            discord.value = Check(running = true)
            discord.value = try {
                val (id, name) = jarvis.discordApi.me()
                jarvis.discordApi.forgetCache()
                val list = jarvis.discordApi.guilds()
                botId.value = id
                guilds.value = list.map { it.name }
                Check(ok = true, text = "Connecté en tant que $name. " + if (list.isEmpty()) "Le bot n'est encore sur aucun serveur : invitez-le." else "Serveurs : ${list.joinToString { it.name }}.")
            } catch (e: Exception) {
                Check(text = e.message?.takeIf { _ -> e is app.jarvis.automation.ToolError } ?: "Discord est injoignable. Vérifiez la connexion Internet.")
            }
        }
    }
}

class SettingsViewModel(app: Application) : JarvisViewModel(app) {
    val ai = MutableStateFlow(Check())
    val models = MutableStateFlow<List<String>>(emptyList())
    val voices = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val voiceCheck = MutableStateFlow(Check())
    val detections = MutableStateFlow(0)
    val lastWakeAt = jarvis.engine.state.map { it.lastWakeAt }.distinctUntilChanged().keep(0)
    val lastDelay = jarvis.engine.state.map { it.lastDelayMs }.distinctUntilChanged().keep(0)
    val wakeActive = jarvis.engine.state.map { it.wakeActive }.distinctUntilChanged().keep(false)
    val micLevel = jarvis.microphone.level
    val voiceNotice = jarvis.speaker.notice

    fun googleAvailable() = jarvis.systemRecognizer.isAvailable()
    fun saveSecret(name: String, value: String) { jarvis.secrets.set(name, value); ai.value = Check() }
    fun resetAi() { ai.value = Check(); models.value = emptyList() }

    private fun message(e: Exception) = when (e) {
        is app.jarvis.ai.LlmException, is app.jarvis.automation.ToolError, is app.jarvis.voice.SpeechException -> e.message.orEmpty()
        else -> "Service injoignable. Vérifiez la connexion Internet."
    }

    fun testAi() {
        viewModelScope.launch {
            ai.value = Check(running = true)
            ai.value = try {
                val started = System.nanoTime()
                val reply = withContext(Dispatchers.IO) { jarvis.brain.test() }
                Check(ok = true, text = "Réponse en ${String.format(java.util.Locale.FRENCH, "%.1f", (System.nanoTime() - started) / 1e9)} s : $reply")
            } catch (e: Exception) { Check(text = message(e)) }
        }
    }

    fun loadModels() {
        viewModelScope.launch {
            ai.value = Check(running = true)
            ai.value = try {
                models.value = withContext(Dispatchers.IO) { jarvis.brain.provider().listModels() }
                Check(ok = true, text = "${models.value.size} modèles disponibles.")
            } catch (e: Exception) { Check(text = message(e)) }
        }
    }

    fun loadVoices() {
        viewModelScope.launch {
            voiceCheck.value = Check(running = true)
            voiceCheck.value = try {
                voices.value = withContext(Dispatchers.IO) { jarvis.speaker.elevenVoices() }
                Check(ok = true, text = "${voices.value.size} voix trouvées.")
            } catch (e: Exception) { Check(text = message(e)) }
        }
    }

    fun preview() = jarvis.engine.preview("Bonjour${settings.value.userName.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()}. Tous les systèmes sont opérationnels.")

    fun validPhrase(p: String) = WakePhrase.isValid(p)

    /** Mode réglage : les détections sont comptées sans lancer de conversation. */
    fun tuning(on: Boolean) { jarvis.engine.tuning = on; if (on) detections.value = 0 }
}
