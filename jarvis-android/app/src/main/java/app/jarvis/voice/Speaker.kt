package app.jarvis.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.jarvis.core.Secrets
import app.jarvis.core.Settings
import app.jarvis.core.SettingsStore
import app.jarvis.core.TtsEngine
import app.jarvis.core.forSpeech
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.sqrt

/** Découpe un texte reçu au fil de l'eau en phrases prêtes à être prononcées. */
class SentenceSplitter(private val out: (String) -> Unit) {
    private val buffer = StringBuilder()
    private var first = true

    fun add(text: String) {
        buffer.append(text)
        while (true) {
            val cut = findCut() ?: return
            emit(buffer.substring(0, cut))
            buffer.delete(0, cut)
        }
    }

    private fun findCut(): Int? {
        for (i in 0 until buffer.length - 1) {
            val c = buffer[i]
            if (c == '\n' && i > 0) return i + 1
            if ((c == '.' || c == '!' || c == '?' || c == '…') && buffer[i + 1].isWhitespace() && i >= 10) return i + 1
            // Première réponse : on démarre dès une virgule pour réduire l'attente.
            if (first && c == ',' && buffer[i + 1].isWhitespace() && i >= 45) return i + 1
        }
        return null
    }

    fun flush() { emit(buffer.toString()); buffer.clear() }

    private fun emit(raw: String) {
        val text = raw.forSpeech()
        if (text.any { it.isLetterOrDigit() }) { first = false; out(text) }
    }
}

/** La voix de JARVIS : neuronale locale, voix du système, ou ElevenLabs. */
class Speaker(
    private val context: Context,
    private val settings: SettingsStore,
    private val secrets: Secrets,
    private val http: HttpClient,
) {
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null

    private val neuralLock = Mutex()
    private var neural: OfflineTts? = null
    private var system: TextToSpeech? = null

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level

    private val _notice = MutableStateFlow<String?>(null)
    /** Explique un éventuel changement automatique de voix. */
    val notice: StateFlow<String?> = _notice
    private var slowCount = 0
    @Volatile private var neuralTooSlow = false

    /** Baisse le son du jeu ou de la musique pendant l'échange. */
    @Synchronized
    fun duckOthers(on: Boolean) {
        if (on && focus == null) {
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes).setOnAudioFocusChangeListener { }.build()
                .also { audioManager.requestAudioFocus(it) }
        } else if (!on) {
            focus?.let { audioManager.abandonAudioFocusRequest(it) }
            focus = null
        }
    }

    /** Charge la voix d'avance, pour parler dès que la réponse arrive. */
    suspend fun warm() {
        runCatching {
            when {
                settings.value.ttsEngine == TtsEngine.NEURAL && !neuralTooSlow -> withContext(Dispatchers.Default) { neuralLock.withLock { loadNeural() } }
                settings.value.ttsEngine == TtsEngine.SYSTEM -> systemEngine()
            }
        }
    }

    suspend fun say(text: String) {
        val queue = Channel<String>(Channel.UNLIMITED)
        SentenceSplitter { queue.trySend(it) }.apply { add(text); flush() }
        queue.close()
        speak(queue)
    }

    /** Prononce les phrases dès qu'elles arrivent ; rend la main à la fin de la lecture. */
    suspend fun speak(sentences: ReceiveChannel<String>) {
        val s = settings.value
        try {
            when {
                s.ttsEngine == TtsEngine.ELEVENLABS && Secrets.ELEVENLABS in secrets.present.value && s.elevenVoiceId.isNotBlank() ->
                    speakPcm(sentences, 24000) { text, emit -> eleven(s, text, emit) }
                s.ttsEngine == TtsEngine.NEURAL && !neuralTooSlow -> speakNeural(sentences, s)
                else -> speakSystem(sentences, s)
            }
        } finally {
            _level.value = 0f
        }
    }

    // --- Voix neuronale locale -------------------------------------------------

    private fun loadNeural() = neural ?: OfflineTts(
        context.assets,
        OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = "tts/duration_predictor.int8.onnx",
                    textEncoder = "tts/text_encoder.int8.onnx",
                    vectorEstimator = "tts/vector_estimator.int8.onnx",
                    vocoder = "tts/vocoder.int8.onnx",
                    ttsJson = "tts/tts.json",
                    unicodeIndexer = "tts/unicode_indexer.bin",
                    voiceStyle = "tts/voice.bin",
                ),
                numThreads = 2,
            ),
        ),
    ).also { neural = it }

    private suspend fun speakNeural(sentences: ReceiveChannel<String>, s: Settings) {
        val rate = withContext(Dispatchers.Default) { neuralLock.withLock { loadNeural().sampleRate() } }
        speakPcm(sentences, rate) { text, emit ->
            val scope = this
            withContext(Dispatchers.Default) {
                neuralLock.withLock {
                    val started = System.nanoTime()
                    var produced = 0
                    loadNeural().generateWithConfigAndCallback(
                        text, GenerationConfig(sid = s.neuralVoice, speed = s.speechRate, numSteps = 5, extra = mapOf("lang" to "fr"))
                    ) { samples ->
                        produced += samples.size
                        // La copie est nécessaire : le tableau appartient au moteur natif.
                        if (scope.isActive && emit(samples.copyOf())) 1 else 0
                    }
                    checkSpeed((System.nanoTime() - started) / 1e9, produced.toDouble() / rate)
                }
            }
        }
    }

    private fun checkSpeed(elapsed: Double, audio: Double) {
        if (audio < 1.0) return
        slowCount = if (elapsed > audio * 1.3) slowCount + 1 else 0
        if (slowCount >= 2) {
            neuralTooSlow = true
            _notice.value = "La voix neuronale était trop lente sur ce téléphone : JARVIS utilise la voix du système jusqu'au prochain démarrage."
        }
    }

    // --- ElevenLabs --------------------------------------------------------------

    private suspend fun eleven(s: Settings, text: String, emit: (FloatArray) -> Boolean) {
        val key = secrets.get(Secrets.ELEVENLABS).orEmpty()
        http.preparePost("https://api.elevenlabs.io/v1/text-to-speech/${s.elevenVoiceId}/stream?output_format=pcm_24000") {
            header("xi-api-key", key)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("text", text); put("model_id", "eleven_flash_v2_5"); put("language_code", "fr") }.toString())
        }.execute { response ->
            if (!response.status.isSuccess()) {
                _notice.value = "ElevenLabs a refusé la demande (code ${response.status.value}) : vérifiez la clé, la voix et le crédit."
                throw SpeechException("ElevenLabs indisponible")
            }
            val channel = response.bodyAsChannel()
            val bytes = ByteArray(9600)
            var held = 0
            while (true) {
                val n = channel.readAvailable(bytes, held, bytes.size - held)
                if (n < 0) break
                val total = held + n
                val samples = FloatArray(total / 2) { i -> ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xFF)) / 32768f }
                held = total % 2
                if (held == 1) bytes[0] = bytes[total - 1]
                if (samples.isNotEmpty() && !emit(samples)) break
            }
        }
    }

    suspend fun elevenVoices(): List<Pair<String, String>> {
        val response = http.get("https://api.elevenlabs.io/v1/voices") { header("xi-api-key", secrets.get(Secrets.ELEVENLABS).orEmpty()) }
        if (!response.status.isSuccess()) throw SpeechException("ElevenLabs a refusé la clé (code ${response.status.value}).")
        return app.jarvis.ai.AppJson.parseToJsonElement(response.bodyAsText()).jsonObject["voices"]!!.jsonArray.map {
            val v = it.jsonObject
            (v["voice_id"] as kotlinx.serialization.json.JsonPrimitive).content to (v["name"] as kotlinx.serialization.json.JsonPrimitive).content
        }
    }

    // --- Lecture audio commune ----------------------------------------------------

    private suspend fun speakPcm(
        sentences: ReceiveChannel<String>,
        rate: Int,
        synth: suspend kotlinx.coroutines.CoroutineScope.(String, (FloatArray) -> Boolean) -> Unit,
    ) {
        val pcm = Channel<FloatArray>(4)
        val leftover = mutableListOf<String>()
        coroutineScope {
            val producer = launch {
                try {
                    for (text in sentences) {
                        try {
                            synth(text) { pcm.trySendBlocking(it).isSuccess }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Le moteur choisi est en panne : la suite sera dite par la voix du système.
                            leftover += text
                            for (rest in sentences) leftover += rest
                            break
                        }
                    }
                } finally {
                    pcm.close()
                }
            }
            try {
                withContext(Dispatchers.IO) { play(pcm, rate) }
            } finally {
                pcm.cancel()
                producer.cancel()
            }
        }
        if (leftover.isNotEmpty()) {
            val queue = Channel<String>(Channel.UNLIMITED)
            leftover.forEach { queue.trySend(it) }
            queue.close()
            speakSystem(queue, settings.value)
        }
    }

    private suspend fun play(pcm: ReceiveChannel<FloatArray>, rate: Int) {
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build()
            )
            .setBufferSizeInBytes(maxOf(min, rate)) // environ 250 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            var written = 0L
            val step = rate / 20
            for (samples in pcm) {
                var offset = 0
                while (offset < samples.size) {
                    kotlin.coroutines.coroutineContext.let { if (!it.isActive) throw CancellationException() }
                    val n = minOf(step, samples.size - offset)
                    var energy = 0f
                    for (i in offset until offset + n) energy += samples[i] * samples[i]
                    _level.value = (sqrt(energy / n) * 5f).coerceIn(0f, 1f)
                    val w = track.write(samples, offset, n, AudioTrack.WRITE_BLOCKING)
                    if (w <= 0) return
                    offset += w
                    written += w
                }
            }
            // Un court silence force la fin du tampon à sortir, puis on attend la dernière syllabe.
            track.write(FloatArray(rate / 5), 0, rate / 5, AudioTrack.WRITE_BLOCKING)
            val deadline = System.currentTimeMillis() + 3000
            while ((track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < written && System.currentTimeMillis() < deadline) delay(30)
        } finally {
            withContext(NonCancellable) {
                runCatching { track.pause(); track.flush() }
                track.release()
            }
        }
    }

    // --- Voix du système ------------------------------------------------------------

    private suspend fun systemEngine(): TextToSpeech = system ?: withContext(Dispatchers.Main) {
        val ready = CompletableDeferred<Int>()
        val tts = TextToSpeech(context) { ready.complete(it) }
        if (ready.await() != TextToSpeech.SUCCESS) { tts.shutdown(); throw SpeechException("Aucune synthèse vocale n'est disponible sur ce téléphone.") }
        tts.language = Locale.FRANCE
        tts.setAudioAttributes(attributes)
        // Préfère la meilleure voix française installée, sans connexion.
        runCatching {
            tts.voices?.filter { it.locale.language == "fr" && !it.isNetworkConnectionRequired && "notInstalled" !in it.features }
                ?.maxWithOrNull(compareBy({ it.quality }, { it.locale.country == "FR" }))?.let { tts.voice = it }
        }
        system = tts
        tts
    }

    private suspend fun speakSystem(sentences: ReceiveChannel<String>, s: Settings) {
        val tts = systemEngine()
        tts.setSpeechRate(s.speechRate)
        val waiting = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { _level.value = 0.5f }
            override fun onDone(id: String?) { waiting[id]?.complete(Unit) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { waiting[id]?.complete(Unit) }
            override fun onError(id: String?, code: Int) { waiting[id]?.complete(Unit) }
            override fun onStop(id: String?, interrupted: Boolean) { waiting[id]?.complete(Unit) }
        })
        try {
            var n = 0
            for (text in sentences) {
                val id = "s${n++}"
                waiting[id] = CompletableDeferred()
                if (tts.speak(text, TextToSpeech.QUEUE_ADD, Bundle(), id) != TextToSpeech.SUCCESS) waiting[id]?.complete(Unit)
            }
            waiting.values.toList().forEach { it.await() }
        } finally {
            tts.stop()
        }
    }

    /** Libère la mémoire vive quand JARVIS n'a pas parlé depuis un moment. */
    fun unload() {
        if (neuralLock.tryLock()) try { neural?.release(); neural = null } finally { neuralLock.unlock() }
        system?.shutdown(); system = null
    }

    /** Petit signal sonore, généré sans fichier audio. */
    fun chime(up: Boolean) {
        val rate = 24000
        val notes = if (up) floatArrayOf(880f, 1318f) else floatArrayOf(988f, 659f)
        val each = rate * 70 / 1000
        val samples = ShortArray(each * 2) { i ->
            val t = (i % each).toFloat() / each
            val envelope = kotlin.math.sin(Math.PI * t)
            (kotlin.math.sin(2 * Math.PI * notes[i / each] * i / rate) * envelope * 5200).toInt().toShort()
        }
        runCatching {
            val track = AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(samples.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
            track.write(samples, 0, samples.size)
            track.notificationMarkerPosition = samples.size - 1
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) = t.release()
                override fun onPeriodicNotification(t: AudioTrack) {}
            }, android.os.Handler(android.os.Looper.getMainLooper()))
            track.play()
        }
    }
}
