package app.jarvis.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Process
import android.util.Log
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

const val SAMPLE_RATE = 16000

/**
 * Accès unique au micro. Un seul fil lit le son et le distribue soit au
 * détecteur de mot d'activation, soit à la reconnaissance vocale. Une seconde de
 * son est toujours gardée en mémoire : on peut donc dire « Jarvis, mets un
 * minuteur » d'une seule traite sans perdre le début de la commande.
 */
class Microphone(private val context: Context) {
    private val lock = Any()
    private var thread: Thread? = null
    private var sink: Channel<FloatArray>? = null
    private var spotting = false
    private var phrase = "Jarvis"
    private var sensitivity = 0.55f
    private var spotterStale = true
    private var spotter: WakeSpotter? = null
    private val history = ArrayDeque<FloatArray>()
    private var historySize = 0

    /** Appelé sur le fil du micro, au moment précis de la détection. */
    @Volatile var onWake: () -> Unit = {}
    @Volatile var onError: (String) -> Unit = {}

    private val _level = MutableStateFlow(0f)
    /** Volume instantané, de 0 à 1, pour l'animation. */
    val level: StateFlow<Float> = _level
    private val _silenced = MutableStateFlow(false)
    /** Vrai quand Android coupe notre micro au profit d'une autre application. */
    val silenced: StateFlow<Boolean> = _silenced

    fun hasPermission() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun configureWake(phrase: String, sensitivity: Float) = synchronized(lock) {
        if (phrase != this.phrase || sensitivity != this.sensitivity) {
            this.phrase = phrase
            this.sensitivity = sensitivity
            spotterStale = true
        }
    }

    fun setSpotting(on: Boolean) = synchronized(lock) {
        spotting = on
        ensureThread()
    }

    /** Ouvre un flux audio, en y plaçant d'abord les [preroll] dernières secondes déjà entendues. */
    fun openCapture(preroll: Float = 0f): Channel<FloatArray> = synchronized(lock) {
        sink?.close()
        val channel = Channel<FloatArray>(Channel.UNLIMITED)
        if (preroll > 0) {
            var wanted = (preroll * SAMPLE_RATE).toInt()
            val chunks = mutableListOf<FloatArray>()
            for (c in history.asReversed()) {
                if (wanted <= 0) break
                chunks += if (c.size <= wanted) c else c.copyOfRange(c.size - wanted, c.size)
                wanted -= c.size
            }
            chunks.asReversed().forEach { channel.trySend(it) }
        }
        sink = channel
        ensureThread()
        channel
    }

    fun closeCapture(channel: Channel<FloatArray>) = synchronized(lock) {
        channel.close()
        if (sink === channel) sink = null
    }

    fun closeAll() = synchronized(lock) {
        sink?.close()
        sink = null
        spotting = false
    }

    private fun ensureThread() {
        if (thread != null || (!spotting && sink == null)) return
        thread = Thread(::run, "jarvis-micro").apply { start() }
    }

    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord? {
        if (!hasPermission()) return null
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            )
            .setBufferSizeInBytes(maxOf(min, SAMPLE_RATE * 2))
            .build()
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return null }
        // Atténue la voix de JARVIS et le son du jeu captés par le micro.
        if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.enabled = true }
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) { record.release(); return null }
        return record
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        var record: AudioRecord? = null
        var failures = 0
        var reads = 0
        val shorts = ShortArray(WAKE_CHUNK)
        try {
            while (true) {
                val capturing: Channel<FloatArray>?
                val listen: Boolean
                synchronized(lock) {
                    if (!spotting && sink == null) { finish(record); return }
                    capturing = sink
                    listen = spotting && sink == null
                }
                val mic = record ?: runCatching { open() }.getOrNull()
                if (mic == null) {
                    if (++failures > 5) {
                        synchronized(lock) { closeAll(); finish(null) }
                        onError(if (hasPermission()) "Le micro est inaccessible pour le moment." else "L'autorisation du micro n'est pas accordée.")
                        return
                    }
                    Thread.sleep(400)
                    continue
                }
                record = mic
                val size = if (capturing != null) CAPTURE_CHUNK else WAKE_CHUNK
                val n = mic.read(shorts, 0, size)
                if (n <= 0) {
                    mic.release(); record = null
                    if (++failures > 5) { synchronized(lock) { closeAll(); finish(null) }; onError("Le micro s'est arrêté."); return }
                    Thread.sleep(200)
                    continue
                }
                failures = 0
                if (++reads % 10 == 0) _silenced.value = mic.activeRecordingConfiguration?.isClientSilenced == true

                var energy = 0.0
                val chunk = FloatArray(n) { i -> (shorts[i] / 32768f).also { energy += it * it } }
                val rms = sqrt(energy / n).toFloat()
                _level.value = (rms * 9f).coerceIn(0f, 1f)
                synchronized(lock) {
                    history.addLast(chunk); historySize += n
                    while (historySize - history.first().size >= SAMPLE_RATE) historySize -= history.removeFirst().size
                    sink?.trySend(chunk)
                }
                if (listen && spotter().accept(chunk, rms)) {
                    spotter?.reset()
                    onWake()
                }
            }
        } catch (e: Throwable) {
            Log.e("Jarvis", "Fil du micro interrompu : ${e.javaClass.simpleName}")
            synchronized(lock) { closeAll(); finish(record) }
            onError("L'écoute s'est arrêtée à cause d'une erreur interne.")
        }
    }

    private fun spotter(): WakeSpotter {
        val current = spotter
        val rebuild = synchronized(lock) { (spotterStale || current == null).also { spotterStale = false } }
        if (!rebuild) return current!!
        current?.release()
        return WakeSpotter(context, phrase, sensitivity).also { spotter = it }
    }

    /** À appeler avec [lock] tenu. */
    private fun finish(record: AudioRecord?) {
        runCatching { record?.stop() }
        record?.release()
        spotter?.release(); spotter = null; spotterStale = true
        history.clear(); historySize = 0
        _level.value = 0f
        _silenced.value = false
        thread = null
    }

    private companion object {
        const val WAKE_CHUNK = 2560      // 160 ms : moins de réveils du processeur
        const val CAPTURE_CHUNK = 800    // 50 ms : animation et transcription fluides
    }
}
