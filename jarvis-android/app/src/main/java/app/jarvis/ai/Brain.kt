package app.jarvis.ai

import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import app.jarvis.automation.ToolContext
import app.jarvis.automation.ToolRegistry
import app.jarvis.core.Secrets
import app.jarvis.core.SettingsStore
import app.jarvis.data.JarvisDb
import app.jarvis.data.Message
import io.ktor.client.HttpClient
import io.ktor.client.request.head
import kotlinx.serialization.json.JsonObject

/**
 * Le cerveau : envoie la conversation au modèle, exécute les outils qu'il demande
 * et recommence jusqu'à la réponse finale.
 */
class Brain(
    private val http: HttpClient,
    private val settings: SettingsStore,
    private val secrets: Secrets,
    private val db: JarvisDb,
    private val tools: ToolRegistry,
) {
    fun isConfigured(): Boolean {
        val s = settings.value
        return if (s.provider == Providers.CUSTOM) s.customBaseUrl.isNotBlank() && modelName().isNotBlank()
        else Secrets.llm(s.provider) in secrets.present.value && modelName().isNotBlank()
    }

    fun modelName(): String {
        val s = settings.value
        return s.models[s.provider]?.takeIf { it.isNotBlank() } ?: Providers.info(s.provider).defaultModel
    }

    fun provider(): LlmProvider {
        val s = settings.value
        val key = secrets.get(Secrets.llm(s.provider)).orEmpty()
        val base = if (s.provider == Providers.CUSTOM) s.customBaseUrl.trim().trimEnd('/') else Providers.info(s.provider).baseUrl
        if (s.provider == Providers.CUSTOM && !base.startsWith("https://")) throw LlmException("L'adresse du serveur personnalisé doit commencer par https://")
        if (s.provider != Providers.CUSTOM && key.isEmpty()) throw LlmException("Aucune clé API enregistrée pour ${Providers.info(s.provider).name}.")
        return Providers.create(http, s.provider, base, modelName(), key, s.effort)
    }

    /** Ce qui part au fournisseur pour une demande. */
    private class Prepared(val provider: LlmProvider, val system: String, val messages: MutableList<JsonObject>, val specs: List<ToolSpec>, val nativeSearch: Boolean) {
        fun request() = LlmRequest(system, messages, specs, nativeSearch)
    }

    /**
     * Première réponse demandée en avance, pendant que l'utilisateur marque une
     * pause. Rien n'est dit ni exécuté tant qu'elle n'est pas confirmée.
     */
    class Draft internal constructor(val userText: String, private val prepared: Any) {
        internal val chunks = Channel<String>(Channel.UNLIMITED)
        internal val turn = CompletableDeferred<LlmTurn>()
        internal var job: Job? = null
        internal fun origin() = prepared
        fun cancel() { job?.cancel() }
    }

    fun draft(scope: CoroutineScope, history: List<Message>, userText: String, foregroundUi: Boolean): Draft? {
        val ready = CompletableDeferred<Prepared>()
        val draft = Draft(userText, ready)
        draft.job = scope.launch {
            try {
                val p = prepare(history, userText, foregroundUi, voice = true)
                ready.complete(p)
                draft.turn.complete(p.provider.stream(p.request()) { draft.chunks.trySend(it) })
            } catch (e: Throwable) {
                ready.completeExceptionally(e)
                draft.turn.completeExceptionally(e)
                if (e is CancellationException) throw e
            } finally {
                draft.chunks.close()
            }
        }
        return draft
    }

    /**
     * @param draft réponse déjà commencée pour ce même texte, s'il y en a une
     * @param onText fragments de texte, au fil de la réponse
     * @param onRound appelé quand le modèle passe à l'exécution d'outils
     * @return le texte final, tel qu'affiché et mémorisé
     */
    suspend fun respond(
        history: List<Message>,
        userText: String,
        ctx: ToolContext,
        onText: (String) -> Unit,
        onRound: () -> Unit,
        draft: Draft? = null,
    ): String = try {
        @Suppress("UNCHECKED_CAST")
        val p = (draft?.origin() as CompletableDeferred<Prepared>?)?.await() ?: prepare(history, userText, ctx.foregroundUi, ctx.voice)
        loop(p, draft, ctx, onText, onRound)
    } finally {
        draft?.cancel()
    }

    private suspend fun prepare(history: List<Message>, userText: String, foregroundUi: Boolean, voice: Boolean): Prepared {
        val s = settings.value
        val provider = provider()
        val nativeSearch = s.webEnabled && provider.supportsNativeWebSearch && Secrets.TAVILY !in secrets.present.value
        val specs = tools.specs(s, nativeSearch)
        val system = SystemPrompt.build(s, if (s.memoryEnabled) db.memories().list() else emptyList())
        val recent = db.actions().recent(System.currentTimeMillis() - 3 * 3600_000L, 6)

        val messages = mutableListOf<JsonObject>()
        // Alternance stricte utilisateur / assistant, exigée par certains fournisseurs.
        var pendingRole: String? = null
        val pending = StringBuilder()
        fun flush() {
            if (pendingRole == "user") messages += provider.userMessage(pending.toString())
            if (pendingRole == "assistant") messages += provider.assistantMessage(pending.toString())
            pending.clear()
        }
        val turns = history.dropWhile { it.role != "user" }.map { it.role to it.text } +
            ("user" to SystemPrompt.context(foregroundUi, voice, recent) + userText)
        for ((role, text) in turns) {
            if (role != pendingRole) { flush(); pendingRole = role } else pending.append("\n\n")
            pending.append(text)
        }
        flush()
        return Prepared(provider, system, messages, specs, nativeSearch)
    }

    private suspend fun loop(p: Prepared, draft: Draft?, ctx: ToolContext, onText: (String) -> Unit, onRound: () -> Unit): String {
        val provider = p.provider
        val messages = p.messages
        val answer = StringBuilder()
        repeat(MAX_ROUNDS) { round ->
            val turn = if (round == 0 && draft != null) {
                for (text in draft.chunks) onText(text)
                draft.turn.await()
            } else provider.stream(p.request(), onText)
            if (turn.text.isNotBlank()) {
                if (answer.isNotEmpty()) answer.append("\n\n")
                answer.append(turn.text.trim())
            }
            when (turn.stop) {
                Stop.DONE -> return answer.toString().ifBlank { "Je n'ai rien à ajouter." }
                Stop.TRUNCATED -> return "$answer\n\n(Réponse interrompue : elle était trop longue.)".trim()
                Stop.REFUSED -> return if (answer.isEmpty()) "Le modèle d'IA a refusé de répondre à cette demande." else "$answer\n\n(Le modèle a interrompu sa réponse.)"
                Stop.PAUSED -> messages += turn.wire
                Stop.TOOLS -> {
                    onRound()
                    messages += turn.wire
                    suspend fun reply(call: ToolCall) = tools.execute(call, ctx).let { ToolReply(call, it.text, it.ok) }
                    // Les simples lectures se font en même temps ; les actions, une par une et dans l'ordre.
                    val replies = if (turn.calls.size > 1 && turn.calls.all { it.name in READS }) coroutineScope { turn.calls.map { async { reply(it) } }.awaitAll() }
                    else turn.calls.map { reply(it) }
                    messages += provider.toolReplies(replies)
                }
            }
        }
        return "$answer\n\nJe me suis arrêté là : la demande comportait trop d'étapes.".trim()
    }

    /** Ouvre la connexion sécurisée pendant que l'utilisateur parle encore. */
    suspend fun warm() {
        if (!isConfigured()) return
        val s = settings.value
        val base = if (s.provider == Providers.CUSTOM) s.customBaseUrl.trim() else Providers.info(s.provider).baseUrl
        if (base.startsWith("https://")) runCatching { http.head(base) }
    }

    /** Vérifie la clé et le modèle par un vrai échange minimal. */
    suspend fun test(): String {
        val p = provider()
        return p.stream(
            LlmRequest("Réponds en français, en une phrase très courte.", listOf(p.userMessage("Confirme que tu es opérationnel.")), emptyList())
        ) {}.text.trim().ifEmpty { "Connexion établie." }
    }

    private companion object {
        const val MAX_ROUNDS = 12
        val READS = setOf(
            "get_weather", "get_device_status", "web_search", "read_notifications", "list_tasks", "list_timers_and_reminders", "list_calendar_events", "find_contact", "search_memory",
            "discord_list_servers", "discord_server_info", "discord_list_channels", "discord_list_members", "discord_read_messages",
        )
    }
}
