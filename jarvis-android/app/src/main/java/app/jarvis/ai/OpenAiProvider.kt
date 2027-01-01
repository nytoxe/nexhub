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
    private var model: String,
    private val key: String,
    private val openRouter: Boolean = false,
    /** Prend le relais si le premier modèle traîne ou tombe en panne. */
    private var backup: String? = null,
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
        val next = backup ?: return attempt(request, onText)
        var spoken = false
        return try {
            attempt(request) { spoken = true; onText(it) }
        } catch (e: LlmException) {
            if (spoken || !(e.slow || e.retryable)) throw e
            model = next
            backup = null
            attempt(request, onText)
        }
    }

    private suspend fun attempt(request: LlmRequest, onText: (String) -> Unit): LlmTurn {
        val payload = buildJsonObject {
            put("model", model)
            put("stream", true)
            if (openRouter) {
                // Un assistant vocal doit répondre vite : serveur le plus réactif, réflexion courte.
                putJsonObject("provider") { put("sort", "latency") }
                // Les modèles « flash-lite » sont déjà réglés au minimum d'origine.
                if ("flash-lite" !in model) putJsonObject("reasoning") { put("effort", "low") }
                // Sans plafond, OpenRouter exige assez de crédit pour la plus longue réponse possible.
                put("max_tokens", 4000)
            }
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
            withWatchdog(if (backup != null) 5_000 else if (openRouter) 15_000 else 30_000) { alive ->
            http.preparePost("$baseUrl/chat/completions") {
                if (key.isNotEmpty()) header("Authorization", "Bearer $key")
                contentType(ContentType.Application.Json)
                setBody(payload.toString())
            }.execute { response ->
                if (!response.status.isSuccess()) throw response.toLlmException()
                val text = StringBuilder()
                val calls = mutableListOf<Pair<Int, PendingCall>>()
                var extra: JsonObject? = null
                val reasoning = mutableListOf<JsonObject>()
                var reason: String? = null
                response.eachSseData { data ->
                    if (data == "[DONE]") return@eachSseData false
                    val chunk = AppJson.parseToJsonElement(data).jsonObject
                    (chunk["error"] as? JsonObject)?.let { throw LlmException("Erreur du service d'IA : ${it["message"].str()?.take(200)}") }
                    val choice = (chunk["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return@eachSseData true
                    (choice["error"] as? JsonObject)?.let { throw LlmException("Erreur du service d'IA : ${it["message"].str()?.take(200)}") }
                    choice["finish_reason"].str()?.let { reason = it }
                    val delta = choice["delta"] as? JsonObject ?: return@eachSseData true
                    delta["content"].str()?.takeIf { it.isNotEmpty() }?.let { started = true; alive(); text.append(it); onText(it) }
                    (delta["extra_content"] as? JsonObject)?.let { extra = it }
                    (delta["reasoning_details"] as? JsonArray)?.forEach { (it as? JsonObject)?.let { part -> addReasoning(reasoning, part) } }
                    (delta["tool_calls"] as? JsonArray)?.forEach { element ->
                        alive()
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
                    true
                }
                if (reason == null && text.isEmpty() && calls.isEmpty()) throw LlmException("Le service d'IA a renvoyé une réponse vide.", retryable = true)
                calls.forEachIndexed { i, (_, c) -> if (c.id.isEmpty()) c.id = "call_$i" }

                val wire = buildJsonObject {
                    put("role", "assistant")
                    if (text.isNotEmpty() || calls.isEmpty()) put("content", text.toString())
                    extra?.let { put("extra_content", it) }
                    // À renvoyer tel quel : sans lui, certains modèles refusent la suite après un outil.
                    if (reasoning.isNotEmpty()) put("reasoning_details", JsonArray(reasoning))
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
    }

    /** Recolle les fragments d'un même bloc de réflexion reçus au fil du flux. */
    private fun addReasoning(all: MutableList<JsonObject>, part: JsonObject) {
        val last = all.lastOrNull()
        val joined = listOf("text", "summary")
        if (last == null || last["type"] != part["type"] || last["index"] != part["index"] || joined.none { it in last && it in part || part["signature"].str() != null }) {
            all += part
            return
        }
        val merged = last.toMutableMap()
        part.forEach { (k, v) ->
            if (k in joined) merged[k] = JsonPrimitive(last[k].str().orEmpty() + v.str().orEmpty())
            else if (v.str() != null || k !in merged) merged[k] = v
        }
        all[all.lastIndex] = JsonObject(merged)
    }

    override suspend fun listModels(): List<String> = withRetry({ false }) {
        val response = http.get("$baseUrl/models") { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
        if (!response.status.isSuccess()) throw response.toLlmException()
        val excluded = listOf("embed", "whisper", "tts", "image", "imagen", "veo", "moderation", "dall-e", "audio", "realtime", "transcribe", "ocr", "guard", "lyria", "aqa")
        AppJson.parseToJsonElement(response.bodyAsText()).jsonObject["data"]!!.jsonArray
            .filter { !openRouter || (it.jsonObject["supported_parameters"] as? JsonArray).orEmpty().any { p -> p.str() == "tools" } }
            .mapNotNull { (it.jsonObject["id"] as? JsonPrimitive)?.content?.removePrefix("models/") }
            .filter { id -> !id.endsWith(":batch") && excluded.none { it in id.lowercase() } }
            .distinct().sorted()
    }
}
