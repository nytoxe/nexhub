package app.jarvis.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * Détection du mot d'activation, entièrement sur le téléphone.
 *
 * Pour ménager la batterie, le petit réseau de neurones (5 Mo) ne tourne que
 * lorsqu'il y a du son : dans le silence, seul un calcul de volume est effectué.
 */
class WakeSpotter(context: Context, phrase: String, sensitivity: Float) {
    private val spotter: KeywordSpotter
    private var stream: OnlineStream? = null
    private val gate = 1.9f - 0.6f * sensitivity
    private var floor = 0.002f
    private var quietSamples = 0
    private val lead = ArrayDeque<FloatArray>()

    init {
        val dir = File(context.filesDir, "kws").apply { mkdirs() }
        for (name in listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")) {
            val target = File(dir, name)
            if (target.length() == 0L) {
                val tmp = File(dir, "$name.tmp")
                context.assets.open("kws/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.renameTo(target)
            }
        }
        val keywords = File(dir, "keywords.txt").apply { writeText(WakePhrase.keywords(phrase)) }
        spotter = KeywordSpotter(
            config = KeywordSpotterConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig("$dir/encoder.onnx", "$dir/decoder.onnx", "$dir/joiner.onnx"),
                    tokens = "$dir/tokens.txt",
                    numThreads = 1,
                    modelType = "zipformer2",
                ),
                keywordsFile = keywords.path,
                keywordsScore = 1.0f + 2.0f * sensitivity,
                keywordsThreshold = 0.45f - 0.35f * sensitivity,
                numTrailingBlanks = 1,
            ),
        )
    }

    /** Renvoie true quand le mot vient d'être prononcé. */
    fun accept(chunk: FloatArray, rms: Float): Boolean {
        floor = if (rms < floor) floor * 0.7f + rms * 0.3f else (floor * 1.01f).coerceAtMost(MAX_FLOOR)
        val loud = rms > maxOf(floor * gate, MIN_LEVEL)
        val current = stream
        if (current == null) {
            if (!loud) {
                lead.addLast(chunk)
                while (lead.size > LEAD_CHUNKS) lead.removeFirst()
                return false
            }
            val opened = spotter.createStream()
            stream = opened
            lead.forEach { opened.acceptWaveform(it, SAMPLE_RATE) }
            lead.clear()
            quietSamples = 0
            return decode(opened, chunk)
        }
        quietSamples = if (loud) 0 else quietSamples + chunk.size
        val found = decode(current, chunk)
        if (found || quietSamples > SAMPLE_RATE * 3 / 2) reset()
        return found
    }

    private fun decode(s: OnlineStream, chunk: FloatArray): Boolean {
        s.acceptWaveform(chunk, SAMPLE_RATE)
        var found = false
        while (spotter.isReady(s)) {
            spotter.decode(s)
            if (spotter.getResult(s).keyword.isNotBlank()) {
                found = true
                spotter.reset(s)
            }
        }
        return found
    }

    fun reset() {
        stream?.release()
        stream = null
        lead.clear()
    }

    fun release() {
        reset()
        spotter.release()
    }

    private companion object {
        const val LEAD_CHUNKS = 4
        const val MIN_LEVEL = 0.0025f
        // Au-delà, l'environnement est bruyant (un jeu, par exemple) : on analyse en continu.
        const val MAX_FLOOR = 0.006f
    }
}
