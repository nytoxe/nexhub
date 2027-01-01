package app.jarvis.assistant

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import app.jarvis.ai.Brain
import android.app.ActivityManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import app.jarvis.JarvisApp
import app.jarvis.ai.LlmException
import app.jarvis.ai.LocalCommands
import app.jarvis.automation.Scheduler
import app.jarvis.automation.ToolContext
import app.jarvis.core.SttEngine
import app.jarvis.core.normalized
import app.jarvis.data.Conversation
import app.jarvis.data.Message
import app.jarvis.data.Schedule
import app.jarvis.voice.SentenceSplitter
import app.jarvis.voice.SpeechException
import app.jarvis.voice.WakePhrase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Phase { IDLE, LISTENING, THINKING, SPEAKING, CONFIRMING }

data class EngineState(
    val phase: Phase = Phase.IDLE,
    /** Ce que JARVIS entend, en direct. */
    val heard: String = "",
    val reply: String = "",
    /** Outil en cours d'exécution. */
    val activity: String? = null,
    val confirm: String? = null,
    val error: String? = null,
    val conversationId: Long? = null,
    val inConversation: Boolean = false,
    val wakeActive: Boolean = false,
    val wakePausedReason: String? = null,
    val lastWakeAt: Long = 0,
    /** Temps réel entre la fin de la phrase et la première syllabe de la réponse. */
    val lastDelayMs: Long = 0,
)

/** Chef d'orchestre : écoute → compréhension → action → réponse → retour en veille. */
class AssistantEngine(private val app: JarvisApp) {
    private val scope get() = app.scope
    private val mic get() = app.microphone
    private val speaker get() = app.speaker
    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state

    private var job: Job? = null
    private var unloadJob: Job? = null
    @Volatile private var pendingConfirm: CompletableDeferred<Boolean>? = null
    @Volatile private var muteWake = false
    @Volatile private var systemSttRunning = false
    @Volatile private var pauseReason: String? = null
    @Volatile private var serviceRunning = false

    val local = LocalCommands { app.deviceTools.installedApps().map { it.label } }

    init {
        mic.onWake = ::onWake
        mic.onError = { message ->
            _state.update { it.copy(error = message, wakeActive = false) }
            // Micro occupé ou refusé : on patiente avant de réessayer, pour ne pas vider la batterie.
            scope.launch { delay(MIC_RETRY); refreshWake() }
        }
    }

    // --- Veille -------------------------------------------------------------

    fun onServiceState(running: Boolean) {
        serviceRunning = running
        refreshWake()
        if (running) preload()
    }

    /** Garde les moteurs vocaux prêts, sauf si le téléphone manque de mémoire. */
    private fun preload() {
        if (memoryTight()) return
        scope.launch { runCatching { app.recognizer.warm() }; speaker.warm(); app.deviceTools.installedApps() }
    }

    private fun memoryTight(): Boolean {
        val info = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return info.lowMemory || info.availMem < 900_000_000
    }

    fun setPauseReason(reason: String?) { pauseReason = reason; refreshWake() }

    /** Active ou coupe la détection du mot-clé selon les réglages et la situation. */
    fun refreshWake() {
        val s = app.settings.value
        val phase = _state.value.phase
        val allowed = s.wakeEnabled && serviceRunning && pauseReason == null && mic.hasPermission()
        val now = allowed && !systemSttRunning && (phase == Phase.IDLE || phase == Phase.LISTENING || s.bargeIn)
        mic.configureWake(s.wakePhrase, s.wakeSensitivity)
        mic.setSpotting(now)
        _state.update { it.copy(wakeActive = allowed, wakePausedReason = pauseReason) }
    }

    /** Appelé sur le fil du micro : on ouvre la capture sans attendre pour ne rien perdre de la commande. */
    private fun onWake() {
        if (muteWake) return
        _state.update { it.copy(lastWakeAt = System.currentTimeMillis()) }
        if (tuning) return
        startSession(mic.openCapture(PREROLL), fromWake = true)
    }

    /** Pendant le réglage de la sensibilité, une détection ne déclenche pas de conversation. */
    @Volatile var tuning = false

    // --- Commandes de l'interface ----------------------------------------------

    fun toggleTalk() {
        when (_state.value.phase) {
            Phase.LISTENING -> stop()
            else -> startSession(null, fromWake = false)
        }
    }

    fun startConversation() = startSession(null, fromWake = false, conversation = true)

    @Synchronized
    fun stop() {
        pendingConfirm?.complete(false)
        val current = job
        job = scope.launch { current?.cancelAndJoin(); finish() }
    }

    fun answerConfirm(yes: Boolean) { pendingConfirm?.complete(yes) }

    fun clearError() = _state.update { it.copy(error = null) }

    fun openConversation(id: Long?) = _state.update { it.copy(conversationId = id, reply = "", heard = "") }

    @Synchronized
    fun sendText(text: String) {
        val previous = job
        pendingConfirm?.complete(false)
        job = scope.launch {
            previous?.cancelAndJoin()
            session {
                val answer = handle(text, voice = false)
                if (app.settings.value.speakTypedReplies && answer.text.isNotBlank()) say(answer.text)
            }
        }
    }

    /** Annonce vocale d'un rappel, si JARVIS est disponible. */
    fun announce(s: Schedule) {
        if (s.kind != Scheduler.REMINDER || !app.settings.value.announceReminders) return
        if (_state.value.phase != Phase.IDLE || !(serviceRunning || app.launcher.inForeground)) return
        synchronized(this) { job = scope.launch { session { say("Rappel : ${s.label}") } } }
    }

    fun preview(text: String) {
        synchronized(this) { val p = job; job = scope.launch { p?.cancelAndJoin(); session { say(text) } } }
    }

    // --- Session vocale -----------------------------------------------------------

    @Synchronized
    private fun startSession(initial: Channel<FloatArray>?, fromWake: Boolean, conversation: Boolean = false) {
        val previous = job
        // Redire le mot-clé pendant une conversation continue ne doit pas y mettre fin.
        val keepTalking = conversation || _state.value.inConversation
        pendingConfirm?.complete(false)
        // Le service garde le micro ouvert si l'utilisateur change d'application en parlant.
        if (!serviceRunning && app.launcher.inForeground && mic.hasPermission()) JarvisService.start(app)
        job = scope.launch {
            previous?.cancelAndJoin()
            session { talk(initial, fromWake, keepTalking) }
        }
    }

    private suspend fun session(block: suspend () -> Unit) {
        unloadJob?.cancel()
        _state.update { it.copy(error = null, heard = "", reply = "", activity = null) }
        speaker.duckOthers(true)
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Jarvis", "Session : ${e.javaClass.simpleName}")
            _state.update { it.copy(error = (e as? SpeechException)?.message ?: "Une erreur interne est survenue.") }
        } finally {
            finish()
        }
    }

    private fun finish() {
        speaker.duckOthers(false)
        muteWake = false
        draft?.cancel()
        draft = null
        systemSttRunning = false
        pendingConfirm = null
        _state.update { it.copy(phase = Phase.IDLE, activity = null, confirm = null, inConversation = false) }
        refreshWake()
        unloadJob?.cancel()
        unloadJob = scope.launch {
            // Gardés en mémoire tant qu'il y a de la place : le prochain « Jarvis » répond aussitôt.
            do delay(UNLOAD_AFTER) while (serviceRunning && !memoryTight())
            app.recognizer.unload()
            speaker.unload()
        }
    }

    private fun phase(p: Phase) {
        _state.update { it.copy(phase = p) }
        refreshWake()
    }

    private suspend fun talk(initial: Channel<FloatArray>?, fromWake: Boolean, conversationMode: Boolean) {
        val s = app.settings.value
        var conversation = conversationMode || s.continuousConversation
        _state.update { it.copy(inConversation = conversation) }
        if (fromWake) app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
        if (s.chime) speaker.chime(up = true)

        // Pendant que l'utilisateur parle, on prépare la suite : connexion à l'IA et voix.
        scope.launch { app.brain.warm() }
        scope.launch { speaker.warm() }

        var capture = initial
        var greeted = !fromWake
        var patience = if (fromWake) 3f else 7f
        while (true) {
            _state.update { it.copy(heard = "") }
            phase(Phase.LISTENING)
            val started = System.currentTimeMillis()
            drafts = 0
            val text = listen(capture, patience, speculate = true)
            spokenAt = System.currentTimeMillis()
            capture = null
            if (text.isBlank()) {
                val waited = System.currentTimeMillis() - started
                // Certains moteurs rendent la main trop tôt : on réécoute jusqu'au bout du délai.
                if (conversation && greeted && waited in 1000..(patience * 1000).toLong() - 1000) {
                    patience -= waited / 1000f
                    continue
                }
                if (greeted) break
                greeted = true
                patience = 7f
                say(if (s.userName.isBlank()) "Oui ?" else "Oui, ${s.userName} ?")
                continue
            }
            greeted = true
            val answer = handle(text, voice = true)
            if (answer.end) break
            if (answer.startConversation) { conversation = true; _state.update { it.copy(inConversation = true) } }
            // Une question de JARVIS appelle une réponse, sans redire le mot-clé.
            if (!conversation && !answer.text.trimEnd().endsWith("?")) break
            patience = if (conversation) CONVERSATION_SILENCE else 6f
        }
        if (s.chime) speaker.chime(up = false)
    }

    private suspend fun listen(opened: Channel<FloatArray>?, noSpeech: Float, pause: Float = app.settings.value.endPause, speculate: Boolean = false): String {
        val s = app.settings.value
        val partial: (String) -> Unit = { t -> _state.update { it.copy(heard = t) } }
        // Juste après le mot-clé, seule la reconnaissance locale possède le début de la phrase.
        if (opened == null && s.sttEngine == SttEngine.GOOGLE && app.systemRecognizer.isAvailable()) {
            systemSttRunning = true
            refreshWake()
            delay(200) // le temps que notre micro soit libéré
            try {
                return app.systemRecognizer.listen(pause, partial) { app.uiLevel.value = it }
            } catch (e: SpeechException) {
                _state.update { it.copy(error = e.message + " Passage à la reconnaissance locale.") }
            } finally {
                systemSttRunning = false
                app.uiLevel.value = 0f
                refreshWake()
            }
        }
        if (!mic.hasPermission()) throw SpeechException("L'autorisation du micro n'est pas accordée.")
        val channel = opened ?: mic.openCapture()
        try {
            val clean: (String) -> String = if (opened != null) { t -> WakePhrase.strip(t, s.wakePhrase) } else { t -> WakePhrase.stripIfPresent(t, s.wakePhrase) }
            return app.recognizer.transcribe(
                channel, noSpeech,
                pause = { pause },
                onLull = { t -> if (speculate) prepareAnswer(t) },
                clean = clean, onPartial = partial,
            )
        } finally {
            mic.closeCapture(channel)
        }
    }

    @Volatile private var draft: Brain.Draft? = null
    @Volatile private var drafts = 0
    @Volatile private var spokenAt = 0L

    /** L'utilisateur marque une pause : on interroge déjà l'IA. S'il reprend, cette réponse est jetée. */
    private fun prepareAnswer(text: String) {
        if (draft?.userText?.normalized() == text.normalized()) return
        draft?.cancel()
        draft = null
        if (drafts >= MAX_DRAFTS || !app.brain.isConfigured() || local.parse(text) != null) return
        drafts++
        val history = runBlocking { currentConversation()?.let { app.db.conversations().recent(it, HISTORY) }.orEmpty() }
        draft = app.brain.draft(scope, history, text, app.launcher.inForeground)
    }

    private fun takeDraft(text: String): Brain.Draft? {
        val d = draft
        draft = null
        if (d == null || d.userText.normalized() == text.normalized()) return d
        d.cancel()
        return null
    }

    /** Premier son de la réponse : mémorise le délai réellement ressenti. */
    private fun markSpoken() {
        val since = spokenAt
        spokenAt = 0
        if (since > 0) scope.launch {
            val started = withTimeoutOrNull(20_000) { speaker.level.first { it > 0f }; System.currentTimeMillis() } ?: return@launch
            _state.update { it.copy(lastDelayMs = started - since) }
        }
    }

    private suspend fun say(text: String) {
        guardWake(text)
        phase(Phase.SPEAKING)
        _state.update { it.copy(reply = text) }
        markSpoken()
        // Une panne de la voix ne doit pas interrompre l'échange : la réponse reste affichée.
        try { speaker.say(text) } catch (e: SpeechException) { _state.update { it.copy(error = e.message) } }
    }

    /** Si JARVIS prononce lui-même le mot-clé, il ne doit pas se réveiller tout seul. */
    private fun guardWake(text: String) {
        if (app.settings.value.wakePhrase.normalized() in text.normalized()) muteWake = true
    }

    // --- Traitement d'une demande -----------------------------------------------------

    private class Answer(val text: String, val end: Boolean = false, val startConversation: Boolean = false)

    /** Conversation ouverte, ou la dernière si elle est récente. */
    private suspend fun currentConversation(): Long? = _state.value.conversationId
        ?: app.db.conversations().latest()?.takeIf { System.currentTimeMillis() - it.updatedAt < RESUME_WINDOW }?.id

    private suspend fun conversation(firstText: String): Long {
        currentConversation()?.let { id ->
            _state.update { it.copy(conversationId = id) }
            return id
        }
        val id = app.db.conversations().insert(Conversation(title = firstText.take(60)))
        _state.update { it.copy(conversationId = id) }
        return id
    }

    fun newConversation() {
        scope.launch {
            val id = app.db.conversations().insert(Conversation(title = "Nouvelle conversation"))
            openConversation(id)
        }
    }

    private suspend fun handle(text: String, voice: Boolean): Answer {
        muteWake = false
        _state.update { it.copy(heard = text, reply = "", error = null) }
        phase(Phase.THINKING)
        val prepared = takeDraft(text)
        val dao = app.db.conversations()
        val conv = conversation(text)
        val history = dao.recent(conv, HISTORY)
        if (history.isEmpty()) dao.rename(conv, text.take(60))
        dao.insert(Message(conversationId = conv, role = "user", text = text))
        dao.touch(conv)

        suspend fun finishWith(reply: String, role: String = "assistant", end: Boolean = false, start: Boolean = false, speak: Boolean = voice): Answer {
            _state.update { it.copy(reply = reply, activity = null) }
            dao.insert(Message(conversationId = conv, role = role, text = reply))
            if (speak) say(reply)
            return Answer(reply, end, start)
        }

        val ctx = ToolContext(
            voice, app.launcher.inForeground, text,
            confirmer = { summary -> confirm(summary, voice) },
            onStart = { label -> _state.update { it.copy(activity = label) } },
        )
        when (val quick = local.parse(text)) {
            is LocalCommands.Run -> {
                val outcome = app.tools.run(quick.tool, quick.args, ctx)
                return finishWith(if (outcome.ok) quick.reply else outcome.text)
            }
            is LocalCommands.Say -> return finishWith(quick.text)
            LocalCommands.SilenceTimer -> {
                if (app.scheduler.silence()) return finishWith("C'est arrêté.")
                val timers = app.db.schedules().listActive().filter { it.kind == Scheduler.TIMER }
                if (timers.isEmpty()) return finishWith("Aucun minuteur n'est en cours.")
                if (timers.size == 1) { app.scheduler.cancel(timers[0].id); return finishWith("Minuteur annulé.") }
            }
            LocalCommands.End -> { app.scheduler.silence(); return finishWith("À votre service.", end = true) }
            LocalCommands.Conversation -> return finishWith("Avec plaisir. Je vous écoute.", start = true)
            LocalCommands.Present -> return finishWith("Je suis là. Que puis-je faire pour vous ?")
            null -> {}
        }

        if (!app.brain.isConfigured()) {
            return finishWith("Mon intelligence artificielle n'est pas encore reliée. Ouvrez les paramètres et ajoutez une clé API. En attendant, je peux gérer les commandes simples, comme un minuteur ou la lampe.", role = "error")
        }
        return coroutineScope {
            val out = if (voice) VoiceReply(this) else null
            activeVoice = out
            try {
                val shown = StringBuilder()
                val reply = app.brain.respond(history, text, ctx,
                    onText = { t ->
                        shown.append(t)
                        _state.update { it.copy(reply = shown.toString(), activity = null) }
                        out?.add(t)
                    },
                    onRound = { out?.flushSentence(); if (shown.isNotEmpty()) shown.append("\n\n") },
                    draft = prepared,
                )
                // Ce que le moteur ajoute lui-même (réponse interrompue, etc.) est dit aussi.
                if (out != null && shown.isBlank()) out.add(reply)
                _state.update { it.copy(reply = reply, activity = null) }
                dao.insert(Message(conversationId = conv, role = "assistant", text = reply))
                dao.touch(conv)
                out?.drain()
                Answer(reply)
            } catch (e: LlmException) {
                out?.drain()
                finishWith(e.message ?: "Le service d'IA a échoué.", role = "error")
            } finally {
                activeVoice = null
            }
        }
    }

    @Volatile private var activeVoice: VoiceReply? = null

    /** Prononce la réponse phrase par phrase pendant que l'IA l'écrit encore. */
    private inner class VoiceReply(private val parent: CoroutineScope) {
        private var queue: Channel<String>? = null
        private var speaking: Job? = null
        private val splitter = SentenceSplitter { sentence ->
            guardWake(sentence)
            val q = queue ?: Channel<String>(Channel.UNLIMITED).also { created ->
                queue = created
                speaking = parent.launch {
                    phase(Phase.SPEAKING)
                    markSpoken()
                    try {
                        speaker.speak(created)
                    } catch (e: SpeechException) {
                        _state.update { it.copy(error = e.message) }
                    }
                }
            }
            q.trySend(sentence)
        }

        fun add(text: String) = splitter.add(text)
        fun flushSentence() = splitter.flush()

        suspend fun drain() {
            splitter.flush()
            queue?.close()
            speaking?.join()
            queue = null
            speaking = null
        }
    }

    // --- Confirmation des actions sensibles ------------------------------------------------

    private val yes = Regex("^(?:oui|ouais|ok|okay|d accord|je confirme|confirme|confirmer|vas y|allez y|envoie|envoyer|c est bon|affirmatif|exactement|parfait|go)\\b")
    private val no = Regex("\\b(?:non|annule|annuler|stop|arrete|laisse tomber|pas|attends|jamais)\\b")

    private suspend fun confirm(summary: String, voice: Boolean): Boolean {
        activeVoice?.drain()
        val answer = CompletableDeferred<Boolean>()
        pendingConfirm = answer
        _state.update { it.copy(confirm = summary, activity = null) }
        phase(Phase.CONFIRMING)
        try {
            return coroutineScope {
                val dialog = if (!voice) null else launch {
                    var question = "$summary. Je confirme ?"
                    repeat(3) {
                        guardWake(question)
                        speaker.say(question)
                        val heard = listen(null, 6f, pause = 1f).normalized()
                        when {
                            no.containsMatchIn(heard) -> { answer.complete(false); return@launch }
                            yes.containsMatchIn(heard) -> { answer.complete(true); return@launch }
                        }
                        question = "Dites oui pour confirmer, ou non pour annuler."
                    }
                    answer.complete(false)
                }
                // Sans réponse claire, l'action n'a pas lieu.
                val result = withTimeoutOrNull(if (voice) 60_000 else 120_000) { answer.await() } ?: false
                dialog?.cancel()
                result
            }
        } finally {
            pendingConfirm = null
            _state.update { it.copy(confirm = null) }
            phase(Phase.THINKING)
        }
    }

    private companion object {
        const val PREROLL = 0.6f
        /** En conversation continue, silence après lequel JARVIS se remet en veille. */
        const val CONVERSATION_SILENCE = 30f
        const val HISTORY = 30
        const val MAX_DRAFTS = 3
        const val RESUME_WINDOW = 20 * 60_000L
        const val MIC_RETRY = 20_000L
        const val UNLOAD_AFTER = 90_000L
    }
}
