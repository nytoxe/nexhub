package app.jarvis.ai

import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicLong
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.HttpClient
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

val AppJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

class ToolSpec(val name: String, val description: String, val schema: JsonObject)
class ToolCall(val id: String, val name: String, val args: JsonObject?)
class ToolReply(val call: ToolCall, val text: String, val ok: Boolean)

enum class Stop { DONE, TOOLS, PAUSED, TRUNCATED, REFUSED }

/** Réponse d'un aller-retour. [wire] est le message exact à renvoyer au fournisseur. */
class LlmTurn(val wire: JsonObject, val text: String, val calls: List<ToolCall>, val stop: Stop)

class LlmRequest(
    val system: String,
    val messages: List<JsonObject>,
    val tools: List<ToolSpec>,
    val nativeWebSearch: Boolean = false,
)

/** Erreur dont le message est destiné à l'utilisateur. */
class LlmException(message: String, val retryable: Boolean = false, val retryAfter: Long? = null, val slow: Boolean = false) : Exception(message)

/**
 * Un fournisseur d'IA. Chaque implémentation garde son propre format de messages
 * (« wire ») : les blocs opaques (réflexion, signatures) sont renvoyés tels quels.
 */
interface LlmProvider {
    val supportsNativeWebSearch: Boolean get() = false
    fun userMessage(text: String): JsonObject
    fun assistantMessage(text: String): JsonObject
    fun toolReplies(replies: List<ToolReply>): List<JsonObject>
    suspend fun stream(request: LlmRequest, onText: (String) -> Unit): LlmTurn
    suspend fun listModels(): List<String>
}

class ProviderInfo(
    val id: String,
    val name: String,
    val note: String,
    val baseUrl: String,
    val defaultModel: String,
    val keyUrl: String,
)

object Providers {
    const val ANTHROPIC = "anthropic"
    const val CUSTOM = "custom"
    const val OPENROUTER = "openrouter"

    val all = listOf(
        ProviderInfo("gemini", "Google Gemini", "Clé créée sur Google AI Studio.",
            "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-flash-latest", "https://aistudio.google.com/apikey"),
        ProviderInfo(ANTHROPIC, "Claude (Anthropic)", "Recherche web intégrée. Paiement à l'usage.",
            "https://api.anthropic.com/v1", "claude-opus-5-6", "https://platform.claude.com/settings/keys"),
        ProviderInfo("openai", "OpenAI", "Paiement à l'usage.",
            "https://api.openai.com/v1", "", "https://platform.openai.com/api-keys"),
        ProviderInfo("mistral", "Mistral AI", "Fournisseur français.",
            "https://api.mistral.ai/v1", "mistral-medium-latest", "https://console.mistral.ai/api-keys"),
        ProviderInfo("groq", "Groq", "Réponses très rapides.",
            "https://api.groq.com/openai/v1", "", "https://console.groq.com/keys"),
        ProviderInfo(OPENROUTER, "OpenRouter", "Une seule clé pour des centaines de modèles. Demande du crédit, sauf avec un modèle gratuit.",
            "https://openrouter.ai/api/v1", "google/gemini-3.5-flash-lite", "https://openrouter.ai/keys"),
        ProviderInfo(CUSTOM, "Serveur personnalisé", "Toute API compatible OpenAI, en HTTPS.",
            "", "", ""),
    )

    fun info(id: String) = all.firstOrNull { it.id == id } ?: all.first()

    fun create(http: HttpClient, id: String, baseUrl: String, model: String, key: String, effort: String): LlmProvider =
        if (id == ANTHROPIC) AnthropicProvider(http, baseUrl, model, key, effort)
        else OpenAiProvider(http, baseUrl, model, key, openRouter = id == OPENROUTER,
            backup = "google/gemini-3.1-flash-lite".takeIf { id == OPENROUTER && model == info(id).defaultModel })
}

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

/** Lit un flux SSE et transmet chaque charge « data: », tant que [block] renvoie vrai. */
internal suspend fun HttpResponse.eachSseData(block: suspend (String) -> Boolean) {
    val channel = bodyAsChannel()
    val data = StringBuilder()
    while (true) {
        val line = channel.readUTF8Line() ?: break
        when {
            line.startsWith("data:") -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substring(5).removePrefix(" "))
            }
            line.isEmpty() && data.isNotEmpty() -> { if (!block(data.toString())) return; data.clear() }
        }
    }
    if (data.isNotEmpty()) block(data.toString())
}

internal suspend fun HttpResponse.toLlmException(): LlmException {
    val body = runCatching { bodyAsText() }.getOrDefault("")
    val detail = runCatching {
        var root = AppJson.parseToJsonElement(body)
        if (root is kotlinx.serialization.json.JsonArray) root = root.first()
        val error = (root as JsonObject)["error"]
        (error as? JsonObject)?.get("message").str() ?: error.str() ?: root["message"].str()
    }.getOrNull()?.take(220).orEmpty()
    val code = status.value
    val reason = when (code) {
        400, 422 -> "Demande refusée par le fournisseur d'IA"
        401 -> "Clé API invalide ou absente"
        402 -> "Crédit insuffisant chez le fournisseur d'IA : ajoutez du crédit, ou choisissez un modèle gratuit dans les paramètres"
        403 -> "Accès refusé par le fournisseur d'IA"
        404 -> "Modèle introuvable : choisissez-en un autre dans les paramètres"
        413 -> "Conversation trop longue : démarrez-en une nouvelle"
        429 -> "Limite d'utilisation atteinte chez le fournisseur d'IA"
        in 500..599 -> "Le service d'IA est momentanément indisponible"
        else -> "Erreur $code du service d'IA"
    }
    return LlmException(
        if (detail.isEmpty()) "$reason." else "$reason ($detail)",
        retryable = code == 429 || code >= 500,
        retryAfter = headers["retry-after"]?.toLongOrNull(),
    )
}

private const val TOO_SLOW = "Le modèle d'IA met trop de temps à répondre. Réessayez, ou choisissez un modèle plus rapide dans les paramètres."
private const val SILENCE_MS = 20_000L

/**
 * Interrompt une réponse qui n'avance pas. Les délais réseau n'y suffisent pas :
 * certains services envoient des signaux de présence sans jamais répondre.
 */
internal suspend fun <T> withWatchdog(firstOutputMs: Long, block: suspend (alive: () -> Unit) -> T): T = coroutineScope {
    val deadline = AtomicLong(System.nanoTime() + firstOutputMs * 1_000_000)
    val guard = launch {
        while (System.nanoTime() < deadline.get()) delay(500)
        throw LlmException(TOO_SLOW, slow = true)
    }
    try { block { deadline.set(System.nanoTime() + SILENCE_MS * 1_000_000) } } finally { guard.cancel() }
}

/** Réessaie les pannes passagères, uniquement tant que rien n'a encore été reçu. */
internal suspend fun <T> withRetry(started: () -> Boolean, block: suspend () -> T): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            val wait = e.retryAfter ?: (1L shl attempt)
            if (!e.retryable || started() || attempt >= 2 || wait > 10) throw e
            delay(wait * 1000)
        } catch (e: HttpRequestTimeoutException) {
            throw LlmException(TOO_SLOW, slow = true)
        } catch (e: java.net.SocketTimeoutException) {
            throw LlmException(TOO_SLOW, slow = true)
        } catch (e: IOException) {
            if (started() || attempt >= 1) throw LlmException("Connexion au service d'IA impossible. Vérifiez Internet.")
            delay(800)
        }
        attempt++
    }
}
