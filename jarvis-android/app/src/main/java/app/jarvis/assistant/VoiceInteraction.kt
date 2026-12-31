package app.jarvis.assistant

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import app.jarvis.JarvisApp
import app.jarvis.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Rôle « assistant numérique » d'Android. Une fois JARVIS choisi, le système
 * maintient ce service en vie et l'autorise à écouter et à ouvrir des écrans
 * pendant qu'une autre application est affichée.
 */
class JarvisInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        val app = application as JarvisApp
        if (app.settings.value.wakeEnabled) JarvisService.startOrInvite(app)
    }
}

class JarvisSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?) = JarvisSession(this)
}

/** Appui long sur Accueil ou geste d'assistant : JARVIS écoute aussitôt. */
class JarvisSession(private val service: JarvisSessionService) : VoiceInteractionSession(service) {
    override fun onCreate() {
        super.onCreate()
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val app = service.application as JarvisApp
        if (app.microphone.hasPermission()) JarvisService.start(app)
        if (!app.settings.value.overlay || !Settings.canDrawOverlays(app) || !app.microphone.hasPermission()) {
            startAssistantActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        app.engine.toggleTalk()
        finish()
    }
}

/** Met la reconnaissance vocale française locale de JARVIS à disposition d'Android. */
class JarvisRecognitionService : RecognitionService() {
    private var job: Job? = null
    private var channel: Channel<FloatArray>? = null

    override fun onStartListening(intent: Intent, callback: Callback) {
        val app = application as JarvisApp
        if (!app.microphone.hasPermission()) { runCatching { callback.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }; return }
        if (app.engine.state.value.phase != Phase.IDLE) { runCatching { callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) }; return }
        val audio = app.microphone.openCapture()
        channel = audio
        job = app.scope.launch {
            fun bundle(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
            try {
                callback.readyForSpeech(Bundle())
                var begun = false
                val text = app.recognizer.transcribe(audio, noSpeech = 6f) { partial ->
                    if (!begun) { begun = true; callback.beginningOfSpeech() }
                    callback.partialResults(bundle(partial))
                }
                callback.endOfSpeech()
                if (text.isBlank()) callback.error(SpeechRecognizer.ERROR_NO_MATCH) else callback.results(bundle(text))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { callback.error(SpeechRecognizer.ERROR_CLIENT) }
            } finally {
                app.microphone.closeCapture(audio)
            }
        }
    }

    override fun onCancel(callback: Callback) { job?.cancel(); stopCapture() }
    override fun onStopListening(callback: Callback) = stopCapture()
    override fun onDestroy() { job?.cancel(); stopCapture(); super.onDestroy() }

    private fun stopCapture() {
        channel?.let { (application as JarvisApp).microphone.closeCapture(it) }
        channel = null
    }
}
