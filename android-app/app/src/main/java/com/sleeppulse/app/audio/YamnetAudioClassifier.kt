package com.sleeppulse.app.audio

import android.content.Context
import com.sleeppulse.app.domain.model.SoundType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

data class YamnetClipVerdict(
    val soundType: SoundType,
    val confidence: Float,
    val shouldDiscardAsNoise: Boolean,
    val snoreScore: Float,
    val gaspScore: Float,
    val coughScore: Float,
    val speechScore: Float,
    val labelSummary: String
)

/**
 * Layer 2 On-Device Neural Audio Classifier powered by Google YAMNet (AudioSet 521 classes)
 * running on Google AI Edge LiteRT (`assets/yamnet.tflite`, zero-copy mmap).
 *
 * Verified exact AudioSet class indices from `yamnet_label_list.txt` inside `yamnet.tflite`:
 * - 0: Speech, 63: Chatter, 65: Hubbub
 * - 23: Sigh, 36: Breathing, 37: Wheeze
 * - 38: Snoring, 39: Gasp, 40: Pant, 41: Snort
 * - 42: Cough, 43: Throat clearing, 494: Silence
 *
 * Input tensor: FLOAT32 [15600] (0.975s mono @ 16kHz in [-1.0, 1.0])
 * Output tensor: FLOAT32 [1, 521]
 */
class YamnetAudioClassifier(context: Context) : AutoCloseable {

    private var interpreter: Interpreter? = null
    private val inputBuf = FloatArray(WINDOW_SAMPLES)
    private val outputBuf = Array(1) { FloatArray(NUM_CLASSES) }

    val isAvailable: Boolean get() = interpreter != null

    init {
        interpreter = runCatching {
            val buffer = loadModelFile(context, MODEL_ASSET_NAME)
            val opts = Interpreter.Options().apply { setNumThreads(2) }
            Interpreter(buffer, opts)
        }.getOrNull()
    }

    private fun loadModelFile(context: Context, assetName: String): MappedByteBuffer {
        val afd = context.assets.openFd(assetName)
        return afd.use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
    }

    /**
     * Evaluates up to 8 representative 0.975s windows across a captured PCM clip.
     * Thread-safe via synchronized inference & synchronized close on the single 2-thread Interpreter.
     */
    @Synchronized
    fun classifyClip(
        pcmSamples: ShortArray,
        peakDb: Float,
        apneaPauseSec: Int?
    ): YamnetClipVerdict? {
        val interp = interpreter ?: return null
        if (pcmSamples.size < WINDOW_SAMPLES) return null

        val input = inputBuf
        val output = outputBuf

        // Select up to 8 highest-energy 0.975s windows (half-overlapping candidates) so short snores/gasps
        // inside a 15–42s pre-roll clip are NEVER missed in the gap between uniform strides!
        val step = WINDOW_SAMPLES / 2
        val candidates = ArrayList<Pair<Int, Double>>()
        var pos = 0
        while (pos + WINDOW_SAMPLES <= pcmSamples.size) {
            var sumSq = 0.0
            var i = pos
            val end = pos + WINDOW_SAMPLES
            while (i < end) {
                val v = pcmSamples[i].toDouble()
                sumSq += v * v
                i += 4
            }
            candidates.add(pos to sumSq)
            pos += step
        }
        if (candidates.isEmpty()) candidates.add(0 to 0.0)
        val selectedOffsets = candidates
            .sortedByDescending { it.second }
            .take(8)
            .map { it.first }
            .sorted()

        var peakSnore = 0f
        var peakGasp = 0f
        var peakCough = 0f
        var peakSpeech = 0f
        var peakBreath = 0f
        var avgSilence = 0f
        var count = 0

        for (offset in selectedOffsets) {
            for (i in 0 until WINDOW_SAMPLES) {
                input[i] = (pcmSamples[offset + i] / 32768.0f).coerceIn(-1f, 1f)
            }
            runCatching { interp.run(input, output) }.onFailure { return null }
            val s = output[0]
            val snore = maxOf(s[IDX_SNORING], s[IDX_SNORT] * 0.85f)
            val gasp = maxOf(s[IDX_GASP], s[IDX_PANT] * 0.75f, s[IDX_WHEEZE] * 0.8f)
            val cough = maxOf(s[IDX_COUGH], s[IDX_THROAT_CLEARING] * 0.8f)
            val speech = maxOf(s[IDX_SPEECH], s[IDX_CHATTER], s[IDX_HUBBUB])
            val breath = maxOf(s[IDX_BREATHING], s[IDX_SIGH])

            if (snore > peakSnore) peakSnore = snore
            if (gasp > peakGasp) peakGasp = gasp
            if (cough > peakCough) peakCough = cough
            if (speech > peakSpeech) peakSpeech = speech
            if (breath > peakBreath) peakBreath = breath
            avgSilence += s[IDX_SILENCE]
            count++
        }
        if (count == 0) return null
        avgSilence /= count

        // Fuse YAMNet neural probabilities with DSP apnea silence-to-gasp state machine
        val isApnea = (apneaPauseSec != null && apneaPauseSec >= 10 && (peakGasp >= 0.10f || peakSnore >= 0.14f || peakBreath >= 0.20f)) ||
            (peakGasp >= 0.35f && avgSilence >= 0.25f)
        val isSnore = peakSnore >= 0.12f || (peakSnore >= 0.08f && peakBreath >= 0.20f)
        val isCough = peakCough >= 0.24f && peakCough > peakSnore
        val isSpeech = peakSpeech >= 0.42f && peakSnore < 0.12f && peakGasp < 0.14f

        val (soundType, conf, discard) = when {
            isApnea -> Triple(SoundType.APNEA_PAUSE_GASP, maxOf(peakGasp, peakSnore, 0.70f).coerceIn(0f, 0.98f), false)
            isSnore -> {
                val type = if (peakDb >= -21f || peakSnore >= 0.42f) SoundType.HEAVY_IRREGULAR_SNORE else SoundType.LIGHT_SNORE
                Triple(type, peakSnore.coerceIn(0.25f, 0.99f), false)
            }
            isCough -> Triple(SoundType.COUGH, peakCough.coerceIn(0.3f, 0.99f), false)
            isSpeech -> Triple(SoundType.TALKING, peakSpeech.coerceIn(0.45f, 0.99f), false)
            else -> {
                // Only discard quiet broadband room/fan noise; keep loud bedside respiratory events for user review
                val pureNoise = apneaPauseSec == null && peakDb < -26f &&
                    peakSnore < 0.05f && peakGasp < 0.05f && peakCough < 0.08f && peakBreath < 0.12f && peakSpeech < 0.15f
                val fallbackType = if (!pureNoise && peakDb >= -26f && peakSnore >= 0.04f) SoundType.LIGHT_SNORE else SoundType.NOISE
                Triple(fallbackType, (1f - maxOf(peakSnore, peakGasp, peakCough)).coerceIn(0.4f, 0.95f), pureNoise)
            }
        }

        val summary = "YAMNet ${soundType.displayZh} (${(conf * 100).toInt()}%)"
        return YamnetClipVerdict(soundType, conf, discard, peakSnore, peakGasp, peakCough, peakSpeech, summary)
    }

    @Synchronized
    override fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
    }

    companion object {
        private const val MODEL_ASSET_NAME = "yamnet.tflite"
        private const val WINDOW_SAMPLES = 15_600 // 0.975s @ 16 kHz
        private const val NUM_CLASSES = 521

        // Verified exact AudioSet indices inside bundled assets/yamnet.tflite
        private const val IDX_SPEECH = 0
        private const val IDX_SIGH = 23
        private const val IDX_BREATHING = 36
        private const val IDX_WHEEZE = 37
        private const val IDX_SNORING = 38
        private const val IDX_GASP = 39
        private const val IDX_PANT = 40
        private const val IDX_SNORT = 41
        private const val IDX_COUGH = 42
        private const val IDX_THROAT_CLEARING = 43
        private const val IDX_CHATTER = 63
        private const val IDX_HUBBUB = 65
        private const val IDX_SILENCE = 494
    }
}
