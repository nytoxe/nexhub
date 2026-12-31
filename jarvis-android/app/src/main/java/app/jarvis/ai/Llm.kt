package app.jarvis.ai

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
class LlmException(message: String, val retryable: Boolean = false, val retryAfter: Long? = null) : Exception(message)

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
        ProviderInfo("openrouter", "OpenRouter", "Une seule clé pour des centaines de modèles.",
            "https://openrouter.ai/api/v1", "openrouter/auto", "https://openrouter.ai/keys"),
        ProviderInfo(CUSTOM, "Serveur personnalisé", "Toute API compatible OpenAI, en HTTPS.",
            "", "", ""),
    )

    fun info(id: String) = all.firstOrNull { it.id == id } ?: all.first()

    fun create(http: HttpClient, id: String, baseUrl: String, model: String, key: String, effort: String): LlmProvider =
        if (id == ANTHROPIC) AnthropicProvider(http, baseUrl, model, key, effort)
        else OpenAiProvider(http, baseUrl, model, key)
}

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

/** Lit un flux SSE et transmet chaque charge « data: ». */
internal suspend fun HttpResponse.eachSseData(block: suspend (String) -> Unit) {
    val channel = bodyAsChannel()
    val data = StringBuilder()
    while (true) {
        val line = channel.readUTF8Line() ?: break
        when {
            line.startsWith("data:") -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substring(5).removePrefix(" "))
            }
            line.isEmpty() && data.isNotEmpty() -> { block(data.toString()); data.clear() }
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
        402 -> "Crédit épuisé chez le fournisseur d'IA"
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
        } catch (e: IOException) {
            if (started() || attempt >= 1) throw LlmException("Connexion au service d'IA impossible. Vérifiez Internet.")
            delay(800)
        }
        attempt++
    }
}
