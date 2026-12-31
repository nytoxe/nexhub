package app.jarvis.ai

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** API « chat completions », commune à OpenAI, Gemini, Mistral, Groq, OpenRouter et aux serveurs compatibles. */
class OpenAiProvider(
    private val http: HttpClient,
    private val baseUrl: String,
    private val model: String,
    private val key: String,
) : LlmProvider {

    override fun userMessage(text: String) = buildJsonObject { put("role", "user"); put("content", text) }
    override fun assistantMessage(text: String) = buildJsonObject { put("role", "assistant"); put("content", text) }

    override fun toolReplies(replies: List<ToolReply>) = replies.map { r ->
        buildJsonObject {
            put("role", "tool")
            put("tool_call_id", r.call.id)
            put("content", if (r.ok) r.text else "ÉCHEC : ${r.text}")
        }
    }

    private class PendingCall(var fields: JsonObject) {
        var id = ""
        var name = ""
        val args = StringBuilder()
    }

    override suspend fun stream(request: LlmRequest, onText: (String) -> Unit): LlmTurn {
        val payload = buildJsonObject {
            put("model", model)
            put("stream", true)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", request.system) }
                request.messages.forEach { add(it) }
            }
            if (request.tools.isNotEmpty()) putJsonArray("tools") {
                request.tools.forEach { t ->
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") { put("name", t.name); put("description", t.description); put("parameters", t.schema) }
                    }
                }
            }
        }
        var started = false
        return withRetry({ started }) {
            http.preparePost("$baseUrl/chat/completions") {
                if (key.isNotEmpty()) header("Authorization", "Bearer $key")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }.execute { response ->
                if (!response.status.isSuccess()) throw response.toLlmException()
                val text = StringBuilder()
                val calls = mutableListOf<Pair<Int, PendingCall>>()
                var extra: JsonObject? = null
                var reason: String? = null
                response.eachSseData { data ->
                    if (data == "[DONE]") return@eachSseData
                    val chunk = AppJson.parseToJsonElement(data).jsonObject
                    (chunk["error"] as? JsonObject)?.let { throw LlmException("Erreur du service d'IA : ${it["message"].str()?.take(200)}") }
                    val choice = (chunk["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return@eachSseData
                    choice["finish_reason"].str()?.let { reason = it }
                    val delta = choice["delta"] as? JsonObject ?: return@eachSseData
                    delta["content"].str()?.takeIf { it.isNotEmpty() }?.let { started = true; text.append(it); onText(it) }
                    (delta["extra_content"] as? JsonObject)?.let { extra = it }
                    (delta["tool_calls"] as? JsonArray)?.forEach { element ->
                        val part = element.jsonObject
                        val index = part["index"]?.jsonPrimitive?.intOrNull ?: 0
                        val id = part["id"].str().orEmpty()
                        // Certains serveurs donnent le même index à plusieurs appels : l'identifiant tranche.
                        var call = calls.lastOrNull { it.first == index }?.second
                        if (call == null || (id.isNotEmpty() && call.id.isNotEmpty() && call.id != id)) {
                            call = PendingCall(part)
                            calls += index to call
                        } else {
                            call.fields = JsonObject(call.fields + part.filterKeys { it !in setOf("index", "id", "type", "function") })
                        }
                        if (id.isNotEmpty()) call.id = id
                        val function = part["function"] as? JsonObject
                        if (call.name.isEmpty()) call.name = function?.get("name").str().orEmpty()
                        call.args.append(function?.get("arguments").str().orEmpty())
                    }
                }
                if (reason == null && text.isEmpty() && calls.isEmpty()) throw LlmException("Le service d'IA a renvoyé une réponse vide.", retryable = true)
                calls.forEachIndexed { i, (_, c) -> if (c.id.isEmpty()) c.id = "call_$i" }

                val wire = buildJsonObject {
                    put("role", "assistant")
                    if (text.isNotEmpty() || calls.isEmpty()) put("content", text.toString())
                    extra?.let { put("extra_content", it) }
                    if (calls.isNotEmpty()) putJsonArray("tool_calls") {
                        calls.forEach { (_, c) ->
                            addJsonObject {
                                // Conserve les champs opaques (signatures de réflexion de Gemini).
                                c.fields.filterKeys { it !in setOf("index", "id", "type", "function") }.forEach { (k, v) -> put(k, v) }
                                put("id", c.id)
                                put("type", "function")
                                putJsonObject("function") { put("name", c.name); put("arguments", c.args.toString().ifBlank { "{}" }) }
                            }
                        }
                    }
                }
                val parsed = calls.map { (_, c) ->
                    ToolCall(c.id, c.name, runCatching { AppJson.parseToJsonElement(c.args.toString().ifBlank { "{}" }).jsonObject }.getOrNull())
                }
                LlmTurn(wire, text.toString(), parsed, when {
                    reason == "content_filter" -> Stop.REFUSED
                    reason == "length" -> Stop.TRUNCATED
                    parsed.isNotEmpty() -> Stop.TOOLS
                    else -> Stop.DONE
                })
            }
        }
    }

    override suspend fun listModels(): List<String> = withRetry({ false }) {
        val response = http.get("$baseUrl/models") { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
        if (!response.status.isSuccess()) throw response.toLlmException()
        val excluded = listOf("embed", "whisper", "tts", "image", "imagen", "veo", "moderation", "dall-e", "audio", "realtime", "transcribe", "ocr", "guard", "lyria", "aqa")
        AppJson.parseToJsonElement(response.bodyAsText()).jsonObject["data"]!!.jsonArray
            .mapNotNull { (it.jsonObject["id"] as? JsonPrimitive)?.content?.removePrefix("models/") }
            .filter { id -> excluded.none { it in id.lowercase() } }
            .distinct().sorted()
    }
}
