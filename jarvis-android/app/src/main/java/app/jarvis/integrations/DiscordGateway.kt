package app.jarvis.integrations

import app.jarvis.ai.AppJson
import app.jarvis.automation.ToolError
import app.jarvis.core.Secrets
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.random.Random

/**
 * Connexion temps réel officielle (Gateway). Sert à deux choses : savoir qui est
 * en vocal, et faire entrer ou sortir le BOT d'un salon vocal. Aucun son n'est
 * envoyé ni reçu : la voix Discord exige un chiffrement de bout en bout (DAVE)
 * que JARVIS n'implémente pas.
 */
class DiscordGateway(private val http: HttpClient, private val secrets: Secrets, private val scope: CoroutineScope) {
    private val mutex = Mutex()
    private var session: WebSocketSession? = null
    private var reader: Job? = null
    private var botId = ""
    private var sequence: JsonElement = JsonNull
    private val names = HashMap<String, String>()
    /** serveur → (utilisateur → salon) */
    private val voice = HashMap<String, HashMap<String, String>>()
    private val loaded = MutableStateFlow<Set<String>>(emptySet())
    private val version = MutableStateFlow(0)

    private val _botChannel = MutableStateFlow<Pair<String, String>?>(null)
    /** Salon vocal où se trouve le bot (serveur, salon), confirmé par Discord. */
    val botChannel: StateFlow<Pair<String, String>?> = _botChannel

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull

    private suspend fun ensureConnected() {
        if (session != null && reader?.isActive == true) return
        disconnect()
        val token = secrets.get(Secrets.DISCORD) ?: throw ToolError("Aucun jeton de bot Discord n'est enregistré.")
        val ready = CompletableDeferred<String?>()
        val ws = http.webSocketSession("wss://gateway.discord.gg/?v=10&encoding=json")
        session = ws
        reader = scope.launch {
            var heartbeat: Job? = null
            try {
                for (frame in ws.incoming) {
                    if (frame !is Frame.Text) continue
                    val msg = AppJson.parseToJsonElement(frame.readText()).jsonObject
                    msg["s"]?.takeIf { it !is JsonNull }?.let { sequence = it }
                    when (msg["op"].text()) {
                        "10" -> {
                            val interval = msg["d"]!!.jsonObject["heartbeat_interval"].text()!!.toLong()
                            heartbeat = launch {
                                delay((interval * Random.nextDouble()).toLong())
                                while (true) { ws.send(Frame.Text(buildJsonObject { put("op", 1); put("d", sequence) }.toString())); delay(interval) }
                            }
                            ws.send(Frame.Text(buildJsonObject {
                                put("op", 2)
                                putJsonObject("d") {
                                    put("token", token); put("intents", 1 or (1 shl 7)) // serveurs + états vocaux
                                    putJsonObject("properties") { put("os", "android"); put("browser", "jarvis"); put("device", "jarvis") }
                                }
                            }.toString()))
                        }
                        "1" -> ws.send(Frame.Text(buildJsonObject { put("op", 1); put("d", sequence) }.toString()))
                        "7", "9" -> { ready.complete("Discord a demandé une reconnexion, réessayez."); ws.close() }
                        "0" -> onEvent(msg["t"].text(), msg["d"]!!.jsonObject, ready)
                    }
                }
            } catch (_: Exception) {
            } finally {
                heartbeat?.cancel()
                ready.complete("La connexion temps réel à Discord a été refusée. Vérifiez le jeton du bot.")
                _botChannel.value = null
            }
        }
        val error = withTimeoutOrNull(12_000) { ready.await() to true } ?: ("Discord n'a pas répondu à temps." to false)
        error.first?.let { disconnect(); throw ToolError(it) }
    }

    @Synchronized
    private fun onEvent(type: String?, d: JsonObject, ready: CompletableDeferred<String?>) {
        fun remember(member: JsonObject?) {
            val user = member?.get("user") as? JsonObject ?: return
            names[user["id"].text() ?: return] = member["nick"].text() ?: user["global_name"].text() ?: user["username"].text().orEmpty()
        }
        fun state(guild: String, s: JsonObject) {
            val user = s["user_id"].text() ?: return
            remember(s["member"] as? JsonObject)
            val channel = s["channel_id"].text()
            val map = voice.getOrPut(guild) { HashMap() }
            if (channel == null) map.remove(user) else map[user] = channel
            if (user == botId) {
                if (channel != null) _botChannel.value = guild to channel
                else if (_botChannel.value?.first == guild) _botChannel.value = null
            }
        }
        when (type) {
            "READY" -> { botId = d["user"]!!.jsonObject["id"].text()!!; voice.clear(); loaded.value = emptySet(); ready.complete(null) }
            "GUILD_CREATE" -> {
                val guild = d["id"].text()!!
                (d["members"] as? JsonArray)?.forEach { remember(it.jsonObject) }
                (d["voice_states"] as? JsonArray)?.forEach { state(guild, it.jsonObject) }
                loaded.value += guild
            }
            "VOICE_STATE_UPDATE" -> d["guild_id"].text()?.let { state(it, d) }
        }
        version.value++
    }

    private suspend fun requestVoice(guild: String, channel: String?) {
        session!!.send(Frame.Text(buildJsonObject {
            put("op", 4)
            putJsonObject("d") {
                put("guild_id", guild); put("channel_id", channel?.let(::JsonPrimitive) ?: JsonNull)
                put("self_mute", true); put("self_deaf", true)
            }
        }.toString()))
    }

    /** Fait entrer le bot ; vrai uniquement si Discord a confirmé sa présence. */
    suspend fun joinVoice(guild: String, channel: String): Boolean = mutex.withLock {
        ensureConnected()
        requestVoice(guild, channel)
        withTimeoutOrNull(8_000) { _botChannel.first { it == guild to channel } } != null
    }

    suspend fun leaveVoice(): Boolean = mutex.withLock {
        val current = _botChannel.value ?: return@withLock false
        requestVoice(current.first, null)
        val left = withTimeoutOrNull(8_000) { _botChannel.first { it == null } } == null && _botChannel.value == null
        disconnect()
        left
    }

    /** Salon → membres présents. */
    suspend fun whoIsInVoice(guild: String): Map<String, List<String>> = mutex.withLock {
        ensureConnected()
        withTimeoutOrNull(8_000) { loaded.first { guild in it } } ?: throw ToolError("Discord n'a pas envoyé l'état de ce serveur à temps.")
        val result = synchronized(this) {
            voice[guild].orEmpty().filterKeys { it != botId }.entries.groupBy({ it.value }, { names[it.key] ?: "membre ${it.key}" })
        }
        if (_botChannel.value == null) disconnect()
        result
    }

    private suspend fun disconnect() {
        reader?.cancel(); reader = null
        runCatching { session?.close() }
        session = null
        _botChannel.value = null
    }

    suspend fun stop() = mutex.withLock { disconnect() }
}
