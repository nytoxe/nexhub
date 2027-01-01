package app.jarvis.core

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class SttEngine { LOCAL, GOOGLE }
enum class TtsEngine { NEURAL, SYSTEM, ELEVENLABS }

@Serializable
data class Settings(
    val userName: String = "",
    // Écoute
    val wakeEnabled: Boolean = false,
    /** L'écoute permanente a été activée d'office une première fois. */
    val wakeIntroduced: Boolean = false,
    val wakePhrase: String = "Jarvis",
    val wakeSensitivity: Float = 0.55f,
    val listenScreenOff: Boolean = true,
    val pauseOnLowBattery: Boolean = true,
    val bargeIn: Boolean = true,
    val continuousConversation: Boolean = false,
    /** Silence, en secondes, avant de considérer que la phrase est finie. */
    val endPause: Float = 2f,
    val chime: Boolean = true,
    val overlay: Boolean = true,
    val sttEngine: SttEngine = SttEngine.LOCAL,
    // Voix
    val ttsEngine: TtsEngine = TtsEngine.NEURAL,
    val neuralVoice: Int = 5,
    val speechRate: Float = 1.1f,
    val elevenVoiceId: String = "",
    val speakTypedReplies: Boolean = false,
    // Intelligence artificielle
    val provider: String = "gemini",
    val models: Map<String, String> = emptyMap(),
    val customBaseUrl: String = "",
    val effort: String = "low",
    // Mémoire
    val memoryEnabled: Boolean = true,
    val autoMemory: Boolean = true,
    val historyDays: Int = 0,
    // Intégrations
    val webEnabled: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val calendarEnabled: Boolean = true,
    val contactsEnabled: Boolean = true,
    val discordEnabled: Boolean = false,
    val discordUserId: String = "",
    val discordDefaultGuild: String = "",
    val announceReminders: Boolean = true,
)

private val Context.store by preferencesDataStore("settings")

class SettingsStore(private val context: Context, private val scope: CoroutineScope) {
    private val key = stringPreferencesKey("json")
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }
    private val writes = Mutex()
    private val _state: MutableStateFlow<Settings>

    init {
        val saved = runBlocking { context.store.data.first()[key] }
        _state = MutableStateFlow(
            saved?.let { runCatching { json.decodeFromString(Settings.serializer(), it) }.getOrNull() } ?: Settings()
        )
    }

    val state: StateFlow<Settings> get() = _state
    val value: Settings get() = _state.value

    fun update(change: (Settings) -> Settings) {
        _state.update(change)
        scope.launch {
            writes.withLock { context.store.edit { it[key] = json.encodeToString(Settings.serializer(), _state.value) } }
        }
    }
}
