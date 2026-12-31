package app.jarvis

import android.app.Application
import app.jarvis.ai.Brain
import app.jarvis.assistant.AssistantEngine
import app.jarvis.assistant.OverlayController
import app.jarvis.automation.AgendaTools
import app.jarvis.automation.DeviceTools
import app.jarvis.automation.Launcher
import app.jarvis.automation.MaintenanceWorker
import app.jarvis.automation.NotificationTools
import app.jarvis.automation.Scheduler
import app.jarvis.automation.ToolRegistry
import app.jarvis.automation.WebTools
import app.jarvis.core.Channels
import app.jarvis.core.Secrets
import app.jarvis.core.SettingsStore
import app.jarvis.data.JarvisDb
import app.jarvis.integrations.DiscordApi
import app.jarvis.integrations.DiscordGateway
import app.jarvis.integrations.DiscordTools
import app.jarvis.voice.LocalRecognizer
import app.jarvis.voice.Microphone
import app.jarvis.voice.Speaker
import app.jarvis.voice.SystemRecognizer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Assemble les composants de l'application (injection de dépendances manuelle). */
class JarvisApp : Application() {
    private val guard = CoroutineExceptionHandler { _, e -> android.util.Log.e("Jarvis", "Erreur non gérée : ${e.javaClass.simpleName}") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + guard)

    val settings by lazy { SettingsStore(this, scope) }
    val secrets by lazy { Secrets(this) }
    val db by lazy { JarvisDb.open(this) }

    // Aucune journalisation réseau : les clés API ne peuvent pas apparaître dans les journaux.
    val http by lazy {
        HttpClient(OkHttp) {
            install(HttpTimeout) { connectTimeoutMillis = 15_000; socketTimeoutMillis = 120_000; requestTimeoutMillis = 300_000 }
            install(WebSockets)
        }
    }

    val launcher by lazy { Launcher(this) }
    val scheduler by lazy { Scheduler(this, db) }
    val deviceTools by lazy { DeviceTools(this, launcher) }
    val discordApi by lazy { DiscordApi(http, secrets) }
    val discordGateway by lazy { DiscordGateway(http, secrets, scope) }
    val tools by lazy {
        ToolRegistry(
            db, secrets, settings,
            deviceTools.tools + AgendaTools(this, db, scheduler).tools + NotificationTools(this).tools +
                WebTools(http, secrets).tools + DiscordTools(this, discordApi, discordGateway, settings, launcher).tools,
        )
    }
    val brain by lazy { Brain(http, settings, secrets, db, tools) }

    val microphone by lazy { Microphone(this) }
    val recognizer by lazy { LocalRecognizer(this) }
    val systemRecognizer by lazy { SystemRecognizer(this) }
    val speaker by lazy { Speaker(this, settings, secrets, http) }
    /** Volume fourni par la reconnaissance Google quand elle tient le micro. */
    val uiLevel = MutableStateFlow(0f)

    val engine by lazy { AssistantEngine(this) }
    private val overlay by lazy { OverlayController(this) }

    override fun onCreate() {
        super.onCreate()
        Channels.create(this)
        MaintenanceWorker.schedule(this)
        overlay.start()
        scope.launch { settings.state.collect { engine.refreshWake() } }
    }
}
