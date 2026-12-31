package app.jarvis.ai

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

    /**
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
    ): String {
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
            ("user" to SystemPrompt.context(ctx.foregroundUi, ctx.voice, recent) + userText)
        for ((role, text) in turns) {
            if (role != pendingRole) { flush(); pendingRole = role } else pending.append("\n\n")
            pending.append(text)
        }
        flush()

        val answer = StringBuilder()
        repeat(MAX_ROUNDS) {
            val turn = provider.stream(LlmRequest(system, messages, specs, nativeSearch), onText)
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
                    val replies = turn.calls.map { call ->
                        val outcome = tools.execute(call, ctx)
                        ToolReply(call, outcome.text, outcome.ok)
                    }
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

    private companion object { const val MAX_ROUNDS = 12 }
}
