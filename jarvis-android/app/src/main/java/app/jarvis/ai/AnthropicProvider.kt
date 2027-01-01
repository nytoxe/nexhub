package app.jarvis.ai

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** API Messages d'Anthropic, en streaming. */
class AnthropicProvider(
    private val http: HttpClient,
    private val baseUrl: String,
    private val model: String,
    private val key: String,
    private val effort: String,
) : LlmProvider {

    override val supportsNativeWebSearch = true

    // Modèles pour lesquels Anthropic propose un relais automatique en cas de refus.
    private val hasFallback = listOf("fable-5", "opus-5", "sonnet-5-5", "sonnet-5-6").any { it in model }
    private val hasEffort = listOf("claude-3", "haiku-4", "sonnet-4-5", "sonnet-4-0", "opus-4-0", "opus-4-1").none { it in model }

    private fun HttpRequestBuilder.auth() {
        header("x-api-key", key)
        header("anthropic-version", "2026-10-21")
    }

    override fun userMessage(text: String) = buildJsonObject { put("role", "user"); put("content", text) }
    override fun assistantMessage(text: String) = buildJsonObject { put("role", "assistant"); put("content", text) }

    override fun toolReplies(replies: List<ToolReply>) = listOf(buildJsonObject {
        put("role", "user")
        putJsonArray("content") {
            replies.forEach { r ->
                addJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", r.call.id)
                    put("content", r.text)
                    if (!r.ok) put("is_error", true)
                }
            }
        }
    })

    private fun body(request: LlmRequest) = buildJsonObject {
        put("model", model)
        put("max_tokens", 16000)
        put("stream", true)
        putJsonObject("cache_control") { put("type", "ephemeral") }
        put("system", request.system)
        if (hasEffort) putJsonObject("output_config") { put("effort", effort) }
        if (hasFallback) put("fallbacks", "default")
        put("messages", JsonArray(request.messages))
        putJsonArray("tools") {
            request.tools.forEach { t ->
                addJsonObject { put("name", t.name); put("description", t.description); put("input_schema", t.schema) }
            }
            if (request.nativeWebSearch) addJsonObject {
                put("type", "web_search_20250305"); put("name", "web_search"); put("max_uses", 4)
                putJsonObject("user_location") { put("type", "approximate"); put("country", "FR") }
            }
        }
    }

    override suspend fun stream(request: LlmRequest, onText: (String) -> Unit): LlmTurn {
        var started = false
        return withRetry({ started }) {
            http.preparePost("$baseUrl/messages") {
                auth()
                if (hasFallback) header("anthropic-beta", "server-side-fallback-2026-07-01")
                contentType(ContentType.Application.Json)
                setBody(body(request).toString())
            }.execute { response ->
                if (!response.status.isSuccess()) throw response.toLlmException()
                val blocks = sortedMapOf<Int, Block>()
                var stop: String? = null
                var finished = false
                response.eachSseData { data ->
                    val event = AppJson.parseToJsonElement(data).jsonObject
                    val index = event["index"]?.jsonPrimitive?.intOrNull ?: 0
                    when (event["type"].str()) {
                        "content_block_start" -> blocks[index] = Block(event["content_block"]!!.jsonObject)
                        "content_block_delta" -> {
                            val delta = event["delta"]!!.jsonObject
                            blocks[index]?.apply(delta)
                            if (delta["type"].str() == "text_delta") {
                                started = true
                                onText(delta["text"].str().orEmpty())
                            }
                        }
                        "message_delta" -> event["delta"]?.jsonObject?.get("stop_reason").str()?.let { stop = it }
                        "message_stop" -> finished = true
                        "error" -> {
                            val type = event["error"]?.jsonObject?.get("type").str()
                            throw LlmException("Le service d'IA a interrompu sa réponse.", retryable = type == "overloaded_error" || type == "api_error")
                        }
                    }
                    !finished
                }
                if (!finished) throw LlmException("Connexion coupée pendant la réponse de l'IA.", retryable = true)
                finish(blocks.values.map { it.build() }, stop)
            }
        }
    }

    private fun finish(all: List<JsonObject>, stop: String?): LlmTurn {
        // Après un relais en cours de route, les blocs internes du premier modèle ne se renvoient pas.
        val boundary = all.indexOfLast { it["type"].str() == "fallback" }
        val content = all.filterIndexed { i, b ->
            val type = b["type"].str()
            val emptyText = type == "text" && b["text"].str().isNullOrBlank()
            !emptyText && (i >= boundary || type in setOf("text", "fallback"))
        }
        val calls = content.filter { it["type"].str() == "tool_use" }.map {
            ToolCall(it["id"].str().orEmpty(), it["name"].str().orEmpty(), it["input"] as? JsonObject)
        }
        val text = content.filter { it["type"].str() == "text" }.joinToString("") { it["text"].str().orEmpty() }
        val wire = buildJsonObject { put("role", "assistant"); put("content", JsonArray(content)) }
        return LlmTurn(wire, text, calls, when (stop) {
            "tool_use" -> Stop.TOOLS
            "pause_turn" -> Stop.PAUSED
            "max_tokens", "model_context_window_exceeded" -> Stop.TRUNCATED
            "refusal" -> Stop.REFUSED
            else -> Stop.DONE
        })
    }

    override suspend fun listModels(): List<String> = withRetry({ false }) {
        val response = http.get("$baseUrl/models?limit=100") { auth() }
        if (!response.status.isSuccess()) throw response.toLlmException()
        AppJson.parseToJsonElement(response.bodyAsText()).jsonObject["data"]!!.jsonArray
            .mapNotNull { it.jsonObject["id"].str() }
    }

    /** Reconstitue un bloc de contenu à l'identique à partir de ses fragments. */
    private class Block(private val start: JsonObject) {
        private val text = StringBuilder()
        private val thinking = StringBuilder()
        private val signature = StringBuilder()
        private val input = StringBuilder()
        private val citations = mutableListOf<JsonElement>()

        fun apply(delta: JsonObject) {
            when (delta["type"].str()) {
                "text_delta" -> text.append(delta["text"].str().orEmpty())
                "thinking_delta" -> thinking.append(delta["thinking"].str().orEmpty())
                "signature_delta" -> signature.append(delta["signature"].str().orEmpty())
                "input_json_delta" -> input.append(delta["partial_json"].str().orEmpty())
                "citations_delta" -> delta["citation"]?.let { citations += it }
            }
        }

        fun build(): JsonObject {
            val out = start.toMutableMap()
            fun append(field: String, extra: StringBuilder) {
                if (extra.isNotEmpty()) out[field] = JsonPrimitive(start[field].str().orEmpty() + extra)
            }
            append("text", text); append("thinking", thinking); append("signature", signature)
            if (input.isNotEmpty()) {
                out["input"] = runCatching { AppJson.parseToJsonElement(input.toString()).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            }
            if (citations.isNotEmpty()) out["citations"] = buildJsonArray { citations.forEach { add(it) } }
            return JsonObject(out)
        }
    }
}
