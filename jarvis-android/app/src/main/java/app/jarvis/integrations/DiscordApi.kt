package app.jarvis.integrations

import app.jarvis.ai.AppJson
import app.jarvis.automation.fail
import app.jarvis.core.Secrets
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** API REST officielle de Discord (v10), avec le jeton d'un bot appartenant à l'utilisateur. */
class DiscordApi(private val http: HttpClient, private val secrets: Secrets) {
    data class Guild(val id: String, val name: String)
    data class Channel(val id: String, val guildId: String, val name: String, val type: Int) {
        val isVoice get() = type == 2 || type == 13
        val isText get() = type in setOf(0, 2, 5, 10, 11, 12, 13)
    }
    data class ApiMessage(val id: String, val author: String, val authorId: String, val content: String, val time: String)

    private var guildCache: Pair<Long, List<Guild>>? = null
    private val channelCache = HashMap<String, Pair<Long, List<Channel>>>()

    fun forgetCache() { guildCache = null; channelCache.clear() }

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull

    private suspend fun call(method: HttpMethod, path: String, body: JsonObject? = null, reason: Map<Int, String> = emptyMap()): JsonElement {
        val token = secrets.get(Secrets.DISCORD) ?: fail("Aucun jeton de bot Discord n'est enregistré (écran Services).")
        repeat(3) {
            val response = http.request("https://discord.com/api/v10$path") {
                this.method = method
                header("Authorization", "Bot $token")
                header("User-Agent", "DiscordBot (https://discord.com/developers, 1.0)")
                if (body != null) { contentType(ContentType.Application.Json); setBody(body.toString()) }
            }
            val text = response.bodyAsText()
            val json = if (text.isBlank()) JsonNull else runCatching { AppJson.parseToJsonElement(text) }.getOrDefault(JsonNull)
            if (response.status.isSuccess()) return json
            val code = response.status.value
            if (code == 429) {
                val wait = ((json as? JsonObject)?.get("retry_after") as? JsonPrimitive)?.doubleOrNull ?: 1.0
                if (wait > 8) fail("Discord limite les demandes : réessayez dans ${wait.toInt()} secondes.")
                delay((wait * 1000).toLong() + 100)
                return@repeat
            }
            reason[code]?.let { fail(it) }
            fail(when (code) {
                401 -> "Discord refuse le jeton du bot : vérifiez-le dans l'écran Services."
                403 -> "Le bot n'a pas la permission nécessaire sur ce serveur ou ce salon."
                404 -> "Discord ne trouve pas cet élément."
                else -> "Discord a renvoyé une erreur (code $code${(json as? JsonObject)?.get("message").text()?.let { m -> " : $m" } ?: ""})."
            })
        }
        fail("Discord limite trop les demandes pour le moment.")
    }

    suspend fun me(): Pair<String, String> = call(HttpMethod.Get, "/users/@me").jsonObject.let { it["id"].text()!! to it["username"].text()!! }

    suspend fun guilds(): List<Guild> {
        guildCache?.takeIf { System.currentTimeMillis() - it.first < TTL }?.let { return it.second }
        return (call(HttpMethod.Get, "/users/@me/guilds") as JsonArray).map { Guild(it.jsonObject["id"].text()!!, it.jsonObject["name"].text()!!) }
            .also { guildCache = System.currentTimeMillis() to it }
    }

    suspend fun channels(guild: String): List<Channel> {
        channelCache[guild]?.takeIf { System.currentTimeMillis() - it.first < TTL }?.let { return it.second }
        return (call(HttpMethod.Get, "/guilds/$guild/channels") as JsonArray).map { it.jsonObject }
            .map { Channel(it["id"].text()!!, guild, it["name"].text().orEmpty(), it["type"].text()!!.toInt()) }
            .also { channelCache[guild] = System.currentTimeMillis() to it }
    }

    suspend fun guildInfo(id: String): JsonObject = call(HttpMethod.Get, "/guilds/$id?with_counts=true").jsonObject

    suspend fun members(guild: String, query: String?): List<String> {
        val path = if (query != null) "/guilds/$guild/members/search?limit=20&query=" + java.net.URLEncoder.encode(query, "UTF-8") else "/guilds/$guild/members?limit=100"
        return (call(HttpMethod.Get, path, reason = mapOf(403 to "Pour lister les membres, activez « Server Members Intent » dans la page Bot du portail développeur Discord.")) as JsonArray).map {
            val o = it.jsonObject
            val user = o["user"]!!.jsonObject
            val shown = o["nick"].text() ?: user["global_name"].text() ?: user["username"].text()
            "$shown (@${user["username"].text()}, identifiant ${user["id"].text()})" + if (user["bot"].text() == "true") " [bot]" else ""
        }
    }

    suspend fun messages(channel: String, limit: Int): List<ApiMessage> =
        (call(HttpMethod.Get, "/channels/$channel/messages?limit=${limit.coerceIn(1, 100)}") as JsonArray).map {
            val o = it.jsonObject
            val author = o["author"]!!.jsonObject
            val attachments = (o["attachments"] as? JsonArray)?.size ?: 0
            val embeds = (o["embeds"] as? JsonArray).orEmpty().mapNotNull { e -> e.jsonObject["title"].text() ?: e.jsonObject["description"].text()?.take(200) }
            val content = buildString {
                append(o["content"].text().orEmpty())
                if (attachments > 0) append(" [$attachments pièce(s) jointe(s)]")
                embeds.forEach { e -> append(" [$e]") }
            }.trim()
            ApiMessage(o["id"].text()!!, author["global_name"].text() ?: author["username"].text()!!, author["id"].text()!!, content, o["timestamp"].text()!!)
        }

    suspend fun send(channel: String, text: String, replyTo: String?): String = call(HttpMethod.Post, "/channels/$channel/messages", buildJsonObject {
        put("content", text)
        // Jamais de @everyone ni de mention de rôle déclenchée par une dictée.
        putJsonObject("allowed_mentions") { putJsonArray("parse") { add(JsonPrimitive("users")) } }
        if (replyTo != null) putJsonObject("message_reference") { put("message_id", replyTo) }
    }).jsonObject["id"].text() ?: fail("Discord n'a pas confirmé l'envoi.")

    /** Salon vocal actuel d'un membre, ou null. */
    suspend fun voiceChannelOf(guild: String, user: String): String? {
        val token = secrets.get(Secrets.DISCORD) ?: return null
        val response = http.request("https://discord.com/api/v10/guilds/$guild/voice-states/$user") {
            header("Authorization", "Bot $token"); header("User-Agent", "DiscordBot (https://discord.com/developers, 1.0)")
        }
        if (response.status.value == 404) return null
        if (!response.status.isSuccess()) fail("Discord n'a pas pu indiquer votre salon vocal actuel (code ${response.status.value}).")
        return AppJson.parseToJsonElement(response.bodyAsText()).jsonObject["channel_id"].text()
    }

    /** Déplace un membre déjà en vocal, ou le déconnecte si [channel] est null (permission « Déplacer des membres »). */
    suspend fun moveMember(guild: String, user: String, channel: String?) {
        call(HttpMethod.Patch, "/guilds/$guild/members/$user", buildJsonObject { put("channel_id", channel?.let(::JsonPrimitive) ?: JsonNull) },
            mapOf(403 to "Le bot a besoin de la permission « Déplacer des membres » sur ce serveur.", 400 to "Vous n'êtes pas connecté à un salon vocal de ce serveur."))
    }

    private companion object { const val TTL = 60_000L }
}
