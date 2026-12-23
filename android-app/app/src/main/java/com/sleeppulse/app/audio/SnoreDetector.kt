package com.sleeppulse.app.audio

import com.sleeppulse.app.domain.model.SnoreSensitivity
import com.sleeppulse.app.domain.model.SoundType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

data class FrameAnalysis(
    val rmsDb: Float,
    val noiseFloorDb: Float,
    val zeroCrossingRate: Float,
    val lowFreqRatio: Float,
    val snoreBandRatio: Float = 0f,
    val spectralFlatness: Float = 1f,
    val periodicityScore: Float = 0f,
    val isAcousticEvent: Boolean,
    val triggerFired: Boolean,
    val apneaPauseSecDetected: Int? = null
)

/**
 * SOTA Pure-Kotlin Real-Time Acoustic DSP Engine for Snoring & Sleep Apnea (V2.0).
 *
 * Replaces V1's naive 1-pole low-pass || ZCR gate with:
 * 1. DC-blocking 40 Hz high-pass filter.
 * 2. Zero-allocation 512-point Radix-2 FFT with Hann window -> sub-band energy ratios
 *    (50-150 Hz fundamental, 150-500 Hz core snore formants, 500-1500 Hz mid, 1500-4000 Hz gasp/hiss).
 * 3. Spectral Flatness Measure (SFM = geometric/arithmetic mean of power spectrum) -> cleanly rejects
 *    broadband AC hum, fan hiss, and blanket rustling (high SFM) while keeping harmonic/tonal snores (low SFM).
 * 4. Normalized autocorrelation periodicity in 40-300 Hz palatal vibration range.
 * 5. Respiratory Rhythm & Apnea Silence-to-Gasp State Machine: detects snore cluster -> abrupt >=10s
 *    near-silence pause -> high-flux recovery gasp, triggering a wide 15s pre-roll capture.
 * 6. Compact 13-band log-Mel MFCC vector extraction for local SELF vs PARTNER speaker matching.
 */
class SnoreDetector(
    private val sampleRateHz: Int = 16_000,
    initialSensitivity: SnoreSensitivity = SnoreSensitivity.MEDIUM,
    private val requiredConsecutiveTriggerFrames: Int = 3
) {
    var sensitivity: SnoreSensitivity = initialSensitivity

    var noiseFloorDb: Float = -54.0f
        private set

    private var warmupFrames = 0
    private var consecutiveHitFrames = 0

    // DC blocker state
    private var dcPrevX = 0.0
    private var dcPrevY = 0.0

    // Respiratory cadence & apnea silence-to-gasp state machine (150ms frames -> ~6.67 frames/sec)
    private var recentSnoreBursts = 0
    private var inBurst = false
    private var currentBurstFrames = 0
    private var quietFramesSinceLastSnore = 0
    private var framesSinceClusterReset = 0

    // Reusable zero-alloc FFT buffers (512 samples = 32ms @ 16kHz)
    private val fftRe = DoubleArray(FFT_SIZE)
    private val fftIm = DoubleArray(FFT_SIZE)
    private val powerSpec = DoubleArray(FFT_SIZE / 2)

    fun reset() {
        noiseFloorDb = -54.0f
        warmupFrames = 0
        consecutiveHitFrames = 0
        dcPrevX = 0.0
        dcPrevY = 0.0
        recentSnoreBursts = 0
        inBurst = false
        currentBurstFrames = 0
        quietFramesSinceLastSnore = 0
        framesSinceClusterReset = 0
    }

    fun analyzeFrame(samples: ShortArray, count: Int = samples.size): FrameAnalysis {
        val len = count.coerceAtMost(samples.size)
        if (len <= 0) return FrameAnalysis(-90f, noiseFloorDb, 0f, 0f, 0f, 1f, 0f, false, false)

        // 1. DC-blocked RMS & ZCR
        var sumSq = 0.0
        var zeroCrossings = 0
        var prevSign = false
        var xPrev = dcPrevX
        var yPrev = dcPrevY
        val dcAlpha = 0.985 // ~38 Hz high-pass @ 16 kHz

        for (i in 0 until len) {
            val x = samples[i].toDouble() / 32768.0
            val y = x - xPrev + dcAlpha * yPrev
            xPrev = x
            yPrev = y
            sumSq += y * y
            val sign = y >= 0.0
            if (i > 0 && sign != prevSign) zeroCrossings++
            prevSign = sign
        }
        dcPrevX = xPrev
        dcPrevY = yPrev

        val rms = sqrt(sumSq / len)
        val rmsDb = if (rms <= 1e-6) -96.0f else (20.0 * log10(rms)).toFloat().coerceIn(-96f, 0f)
        val zcr = zeroCrossings.toFloat() / len.toFloat()

        // 2. Average power spectrum across up to 4 non-overlapping 512-sample sub-frames
        powerSpec.fill(0.0)
        val subFrames = (len / FFT_SIZE).coerceIn(1, 4)
        for (sf in 0 until subFrames) {
            val offset = sf * FFT_SIZE
            for (k in 0 until FFT_SIZE) {
                val idx = offset + k
                val s = if (idx < len) samples[idx].toDouble() / 32768.0 else 0.0
                fftRe[k] = s * HANN_WINDOW[k]
                fftIm[k] = 0.0
            }
            fftInPlace(fftRe, fftIm)
            for (b in 1 until FFT_SIZE / 2) {
                powerSpec[b] += fftRe[b] * fftRe[b] + fftIm[b] * fftIm[b]
            }
        }

        val binHz = sampleRateHz.toDouble() / FFT_SIZE // 31.25 Hz/bin @ 16 kHz
        var eTotal = 1e-12
        var eSubLow = 0.0    // 50 - 150 Hz
        var eSnoreBand = 0.0 // 150 - 500 Hz
        var eMid = 0.0       // 500 - 1500 Hz
        var eHigh = 0.0      // 1500 - 4000 Hz
        var logSum = 0.0
        var arithSum = 0.0
        var sfmBins = 0

        for (b in 2 until FFT_SIZE / 2) {
            val freq = b * binHz
            val p = powerSpec[b] / subFrames
            eTotal += p
            when {
                freq < 150.0 -> eSubLow += p
                freq < 500.0 -> eSnoreBand += p
                freq < 1500.0 -> eMid += p
                freq < 4000.0 -> eHigh += p
            }
            if (freq in 60.0..4000.0) {
                logSum += ln(p + 1e-12)
                arithSum += p + 1e-12
                sfmBins++
            }
        }

        val lowFreqRatio = ((eSubLow + eSnoreBand) / eTotal).toFloat().coerceIn(0f, 1f)
        val snoreBandRatio = ((eSubLow + eSnoreBand + eMid * 0.4) / eTotal).toFloat().coerceIn(0f, 1f)
        val highRatio = (eHigh / eTotal).toFloat().coerceIn(0f, 1f)
        val spectralFlatness = if (sfmBins > 0 && arithSum > 0.0) {
            (exp(logSum / sfmBins) / (arithSum / sfmBins)).toFloat().coerceIn(0f, 1f)
        } else 1f

        // 3. Normalized autocorrelation periodicity in 50..260 Hz (lags 62..320 @ 16kHz)
        val periodicity = computePalatalPeriodicity(samples, len)

        // 4. Warm up adaptive ambient floor over first 10 frames (~1.5s)
        if (warmupFrames < 10) {
            val clamped = rmsDb.coerceIn(-78f, -35f)
            noiseFloorDb = if (warmupFrames == 0) clamped else noiseFloorDb * 0.75f + clamped * 0.25f
            warmupFrames++
            return FrameAnalysis(rmsDb, noiseFloorDb, zcr, lowFreqRatio, snoreBandRatio, spectralFlatness, periodicity, false, false)
        }

        val thresholdDb = maxOf(noiseFloorDb + sensitivity.dbAboveFloorThreshold, sensitivity.minAbsoluteDb)
        val loudEnough = rmsDb >= thresholdDb

        // 5. Balanced spectral gate (paired with Layer 2 YAMNet for noise rejection):
        //    Accept either:
        //    (a) Harmonic or turbulent palatal snore: low+snore band energy with non-white SFM (fan white noise has SFM > 0.72 & lowFreq < 0.14)
        //    (b) Sudden loud rumble / gasp / cough burst (+5dB over threshold)
        val isTonalSnore = lowFreqRatio >= 0.18f && spectralFlatness <= 0.62f && zcr <= 0.34f &&
            (periodicity >= 0.15f || snoreBandRatio >= 0.35f)
        val isSharpGaspOrCough = rmsDb >= thresholdDb + 5.0f &&
            ((highRatio >= 0.14f && spectralFlatness <= 0.68f) || (snoreBandRatio >= 0.32f && spectralFlatness <= 0.68f))
        val isEvent = loudEnough && (isTonalSnore || isSharpGaspOrCough)

        // 6. Respiratory burst & apnea silence-to-gasp state machine
        var apneaPauseSec: Int? = null
        val frameDurationSec = len.toDouble() / sampleRateHz
        if (isEvent) {
            if (!inBurst) {
                // Transition from silence -> new sound event: check if preceded by >=10s apnea silence after snoring!
                val silenceSec = (quietFramesSinceLastSnore * frameDurationSec).toInt()
                if (recentSnoreBursts >= 2 && silenceSec in 10..45 && (isSharpGaspOrCough || rmsDb >= thresholdDb + 3.5f)) {
                    apneaPauseSec = silenceSec
                    recentSnoreBursts = 0
                }
                inBurst = true
                currentBurstFrames = 1
            } else {
                currentBurstFrames++
            }
            quietFramesSinceLastSnore = 0
            framesSinceClusterReset = 0
            consecutiveHitFrames++
        } else {
            if (inBurst) {
                val burstSec = currentBurstFrames * frameDurationSec
                if (burstSec in 0.25..3.5) {
                    recentSnoreBursts = (recentSnoreBursts + 1).coerceAtMost(20)
                }
                inBurst = false
                currentBurstFrames = 0
            }
            quietFramesSinceLastSnore++
            framesSinceClusterReset++
            if (framesSinceClusterReset * frameDurationSec > 65.0) {
                recentSnoreBursts = 0
            }
            // Adapt ambient noise floor slowly ONLY during non-events
            val adaptRate = if (rmsDb < noiseFloorDb) 0.08f else 0.012f
            noiseFloorDb = (noiseFloorDb * (1f - adaptRate) + rmsDb * adaptRate).coerceIn(-78f, -32f)
            consecutiveHitFrames = (consecutiveHitFrames - 1).coerceAtLeast(0)
        }

        val triggerFired = apneaPauseSec != null || consecutiveHitFrames >= requiredConsecutiveTriggerFrames
        return FrameAnalysis(
            rmsDb = rmsDb,
            noiseFloorDb = noiseFloorDb,
            zeroCrossingRate = zcr,
            lowFreqRatio = lowFreqRatio,
            snoreBandRatio = snoreBandRatio,
            spectralFlatness = spectralFlatness,
            periodicityScore = periodicity,
            isAcousticEvent = isEvent,
            triggerFired = triggerFired,
            apneaPauseSecDetected = apneaPauseSec
        )
    }

    private fun computePalatalPeriodicity(samples: ShortArray, len: Int): Float {
        val win = len.coerceAtMost(640)
        if (win < 260) return 0f
        var energy0 = 0.0
        for (i in 0 until win - 200) {
            val v = samples[i].toDouble()
            energy0 += v * v
        }
        if (energy0 < 1e-6) return 0f
        var best = 0.0
        // Search lags corresponding to ~80 Hz..250 Hz (lags 64..200 @ 16kHz), stride 4 for speed
        var lag = 64
        while (lag <= 200) {
            var corr = 0.0
            val n = win - lag
            var i = 0
            while (i < n) {
                corr += samples[i].toDouble() * samples[i + lag].toDouble()
                i += 2
            }
            val norm = (corr * 2.0) / energy0
            if (norm > best) best = norm
            lag += 4
        }
        return best.toFloat().coerceIn(0f, 1f)
    }

    fun normalizeDbForWaveform(db: Float): Float = ((db + 65f) / 55f).coerceIn(0.03f, 1f)

    companion object {
        private const val FFT_SIZE = 512
        private const val MFCC_BANDS = 13

        private val HANN_WINDOW = DoubleArray(FFT_SIZE) { i ->
            0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))
        }

        private val COS_TABLE = DoubleArray(FFT_SIZE / 2) { k -> cos(-2.0 * PI * k / FFT_SIZE) }
        private val SIN_TABLE = DoubleArray(FFT_SIZE / 2) { k -> sin(-2.0 * PI * k / FFT_SIZE) }

        /** Iterative in-place Radix-2 Cooley-Tukey FFT (512 points, zero allocations). */
        internal fun fftInPlace(re: DoubleArray, im: DoubleArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val half = len shr 1
                val step = n / len
                var i = 0
                while (i < n) {
                    var k = 0
                    for (m in 0 until half) {
                        val wr = COS_TABLE[k]
                        val wi = SIN_TABLE[k]
                        val uRe = re[i + m]
                        val uIm = im[i + m]
                        val vRe = re[i + m + half] * wr - im[i + m + half] * wi
                        val vIm = re[i + m + half] * wi + im[i + m + half] * wr
                        re[i + m] = uRe + vRe
                        im[i + m] = uIm + vIm
                        re[i + m + half] = uRe - vRe
                        im[i + m + half] = uIm - vIm
                        k += step
                    }
                    i += len
                }
                len = len shl 1
            }
        }

        /**
         * Extracts a compact 13-dim log-Mel MFCC-like voiceprint vector for a captured PCM clip
         * so local cosine similarity can pre-separate SELF vs PARTNER before calling Gemini.
         */
        fun extractCompactVoiceprint(pcm: ShortArray, sampleRateHz: Int = 16_000): List<Float> {
            if (pcm.size < FFT_SIZE) return emptyList()
            val re = DoubleArray(FFT_SIZE)
            val im = DoubleArray(FFT_SIZE)
            val melEnergies = DoubleArray(MFCC_BANDS)
            val step = (pcm.size / 16).coerceAtLeast(FFT_SIZE)
            var frames = 0
            val melLow = hzToMel(60.0)
            val melHigh = hzToMel((sampleRateHz / 2.0).coerceAtMost(6000.0))
            val melStep = (melHigh - melLow) / (MFCC_BANDS + 1)

            var pos = 0
            while (pos + FFT_SIZE <= pcm.size && frames < 16) {
                for (k in 0 until FFT_SIZE) {
                    re[k] = (pcm[pos + k] / 32768.0) * HANN_WINDOW[k]
                    im[k] = 0.0
                }
                fftInPlace(re, im)
                for (b in 1 until FFT_SIZE / 2) {
                    val freq = b * (sampleRateHz.toDouble() / FFT_SIZE)
                    val m = hzToMel(freq)
                    val band = ((m - melLow) / melStep).toInt()
                    if (band in 0 until MFCC_BANDS) {
                        melEnergies[band] += re[b] * re[b] + im[b] * im[b]
                    }
                }
                frames++
                pos += step
            }
            if (frames == 0) return emptyList()

            val logMel = DoubleArray(MFCC_BANDS) { ln(melEnergies[it] / frames + 1e-9) }
            // DCT-II into 13 cepstral coefficients, L2-normalized
            val mfcc = FloatArray(MFCC_BANDS)
            var normSq = 0.0
            for (c in 0 until MFCC_BANDS) {
                var sum = 0.0
                for (m in 0 until MFCC_BANDS) {
                    sum += logMel[m] * cos(PI * c * (m + 0.5) / MFCC_BANDS)
                }
                mfcc[c] = sum.toFloat()
                normSq += sum * sum
            }
            val norm = sqrt(normSq).coerceAtLeast(1e-6).toFloat()
            return mfcc.map { ((it / norm) * 1000f).roundToInt() / 1000f }
        }

        fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
            if (a.size != b.size || a.isEmpty()) return 0f
            var dot = 0f; var na = 0f; var nb = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]
            }
            val denom = sqrt(na * nb)
            return if (denom > 1e-6f) (dot / denom).coerceIn(-1f, 1f) else 0f
        }

        fun classifyDspFallback(peakDb: Float, apneaPauseSec: Int?): Pair<SoundType, Float> = when {
            apneaPauseSec != null && apneaPauseSec >= 10 -> SoundType.APNEA_PAUSE_GASP to 0.72f
            peakDb >= -21f -> SoundType.HEAVY_IRREGULAR_SNORE to 0.65f
            else -> SoundType.LIGHT_SNORE to 0.58f
        }

        private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
        private fun Float.roundToInt(): Int = kotlin.math.round(this).toInt()
    }
}
