package app.jarvis.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reconnaissance vocale française en continu, sans Internet. */
class LocalRecognizer(private val context: Context) {
    private val mutex = Mutex()
    private var recognizer: OnlineRecognizer? = null

    private fun load() = recognizer ?: OnlineRecognizer(
        context.assets,
        OnlineRecognizerConfig(
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig("asr/encoder.onnx", "asr/decoder.onnx", "asr/joiner.onnx"),
                tokens = "asr/tokens.txt",
                numThreads = 2,
                modelType = "zipformer2",
            ),
            enableEndpoint = false,
        ),
    ).also { recognizer = it }

    /**
     * Transcrit jusqu'à une pause de [pause] secondes. Les durées sont mesurées sur
     * le son lui-même : le temps de chargement du modèle ne fait rien perdre.
     */
    suspend fun transcribe(
        audio: ReceiveChannel<FloatArray>,
        noSpeech: Float,
        pause: (String) -> Float = { 2f },
        onLull: (String) -> Unit = {},
        clean: (String) -> String = { it },
        onPartial: (String) -> Unit,
    ): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            val engine = load()
            val stream = engine.createStream()
            try {
                var heard = 0f
                var changedAt = 0f
                var text = ""
                var limit = 2f
                var lull = false
                for (chunk in audio) {
                    coroutineContext.ensureActive()
                    stream.acceptWaveform(chunk, SAMPLE_RATE)
                    heard += chunk.size.toFloat() / SAMPLE_RATE
                    while (engine.isReady(stream)) engine.decode(stream)
                    val now = clean(engine.getResult(stream).text.trim())
                    if (now != text) { text = now; changedAt = heard; limit = pause(text); lull = false; onPartial(text) }
                    if (text.isEmpty() && heard > noSpeech) return@withLock ""
                    if (text.isNotEmpty() && !lull && heard - changedAt > LULL) { lull = true; onLull(text) }
                    if (text.isNotEmpty() && heard - changedAt > limit) break
                    if (heard > MAX_SECONDS) break
                }
                stream.acceptWaveform(FloatArray(SAMPLE_RATE * 3 / 5), SAMPLE_RATE)
                stream.inputFinished()
                while (engine.isReady(stream)) engine.decode(stream)
                clean(engine.getResult(stream).text.trim())
            } finally {
                stream.release()
            }
        }
    }

    /** Charge le modèle d'avance. */
    suspend fun warm() { withContext(Dispatchers.Default) { mutex.withLock { load() } } }

    /** Rend la mémoire vive aux autres applications. Sans effet pendant une transcription. */
    fun unload() {
        if (mutex.tryLock()) try { recognizer?.release(); recognizer = null } finally { mutex.unlock() }
    }

    private companion object { const val MAX_SECONDS = 60f; const val LULL = 0.5f }
}

class SpeechException(message: String) : Exception(message)

/** Reconnaissance vocale du téléphone (Google), via l'API SpeechRecognizer d'Android. */
class SystemRecognizer(private val context: Context) {

    /** Le service de reconnaissance installé, en écartant le nôtre. */
    private fun component(): ComponentName? =
        context.packageManager.queryIntentServices(Intent("android.speech.RecognitionService"), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .filter { it.packageName != context.packageName }
            .sortedByDescending { when (it.packageName) { "com.google.android.googlequicksearchbox" -> 3; "com.google.android.tts" -> 2; "com.google.android.as" -> 1; else -> 0 } }
            .firstOrNull()

    fun isAvailable() = component() != null

    suspend fun listen(pause: Float, onPartial: (String) -> Unit, onLevel: (Float) -> Unit): String = withContext(Dispatchers.Main) {
        val service = component() ?: throw SpeechException("Aucune reconnaissance vocale Google sur ce téléphone.")
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context, service)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    override fun onResults(results: Bundle?) { if (cont.isActive) cont.resume(best(results)) }
                    override fun onPartialResults(partial: Bundle?) { best(partial).takeIf { it.isNotEmpty() }?.let(onPartial) }
                    override fun onRmsChanged(db: Float) = onLevel(((db + 2f) / 12f).coerceIn(0f, 1f))
                    override fun onError(error: Int) {
                        if (!cont.isActive) return
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> cont.resume("")
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                                cont.resumeWithException(SpeechException("La reconnaissance Google n'a pas pu joindre Internet."))
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> cont.resumeWithException(SpeechException("Google n'a pas accès au micro."))
                            else -> cont.resumeWithException(SpeechException("La reconnaissance Google a échoué (code $error)."))
                        }
                    }
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                recognizer.startListening(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
                        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, (pause * 1000).toInt())
                        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, (pause * 1000).toInt())
                )
            }
        } finally {
            recognizer.destroy()
        }
    }
}
