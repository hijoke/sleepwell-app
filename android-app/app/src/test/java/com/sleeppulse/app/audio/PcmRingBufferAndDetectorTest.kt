package com.sleeppulse.app.audio

import com.sleeppulse.app.domain.model.SnoreSensitivity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class PcmRingBufferAndDetectorTest {

    @Test
    fun `PcmRingBuffer preserves exact chronological order across wrap-around`() {
        val ring = PcmRingBuffer(capacitySamples = 5)
        ring.write(shortArrayOf(1, 2, 3))
        assertArrayEquals(shortArrayOf(1, 2, 3), ring.snapshotChronological())

        ring.write(shortArrayOf(4, 5, 6, 7))
        assertArrayEquals(shortArrayOf(3, 4, 5, 6, 7), ring.snapshotChronological())

        val tail3 = ShortArray(3)
        val copied = ring.copyTailInto(tail3, 3)
        assertEquals(3, copied)
        assertArrayEquals(shortArrayOf(5, 6, 7), tail3)
    }

    @Test
    fun `SnoreDetector stays quiet on background noise, rejects white-noise fan, and triggers on tonal low-freq snore`() {
        val detector = SnoreDetector(
            sampleRateHz = 16_000,
            initialSensitivity = SnoreSensitivity.MEDIUM,
            requiredConsecutiveTriggerFrames = 3
        )

        val quietFrame = ShortArray(2400) { i -> ((i % 5) - 2).toShort() }
        repeat(15) {
            assertFalse("Quiet room should never fire trigger", detector.analyzeFrame(quietFrame).triggerFired)
        }

        // High-SFM broadband white noise (simulates fan / AC) must be rejected by SFM & low-band ratio
        val rng = Random(42)
        val fanFrame = ShortArray(2400) { rng.nextInt(-3000, 3000).toShort() }
        var fanFired = false
        repeat(5) {
            if (detector.analyzeFrame(fanFrame).triggerFired) fanFired = true
        }
        assertFalse("Broadband fan white noise should not trigger snore clip", fanFired)

        // Reset & adapt quiet floor, then synthesize palatal 180Hz + 360Hz harmonic snore (~-12 dBFS)
        detector.reset()
        repeat(15) { detector.analyzeFrame(quietFrame) }
        val snoreFrame = ShortArray(2400) { i ->
            val t = 2.0 * PI * i / 16_000.0
            ((sin(180.0 * t) * 7000.0) + (sin(360.0 * t) * 3500.0)).toInt().toShort()
        }
        var fired = false
        repeat(5) {
            if (detector.analyzeFrame(snoreFrame).triggerFired) fired = true
        }
        assertTrue("Sustained tonal low-frequency snore should trigger clip recording", fired)
    }

    @Test
    fun `SnoreDetector apnea silence-to-gasp state machine detects 11s silence followed by gasp burst`() {
        val detector = SnoreDetector(
            sampleRateHz = 16_000,
            initialSensitivity = SnoreSensitivity.MEDIUM,
            requiredConsecutiveTriggerFrames = 3
        )
        val quietFrame = ShortArray(2400) { i -> ((i % 5) - 2).toShort() }
        val snoreFrame = ShortArray(2400) { i ->
            val t = 2.0 * PI * i / 16_000.0
            ((sin(160.0 * t) * 7000.0) + (sin(320.0 * t) * 3200.0)).toInt().toShort()
        }
        val gaspFrame = ShortArray(2400) { i ->
            val t = 2.0 * PI * i / 16_000.0
            ((sin(260.0 * t) * 12000.0) + (sin(520.0 * t) * 6500.0)).toInt().toShort()
        }

        // Warmup -> 2 distinct snore bursts (separated by normal exhale) -> 11.4s apnea silence -> loud recovery gasp
        repeat(12) { detector.analyzeFrame(quietFrame) }
        repeat(4) { detector.analyzeFrame(snoreFrame) } // burst 1 (0.6s)
        repeat(8) { detector.analyzeFrame(quietFrame) } // normal exhale (1.2s)
        repeat(4) { detector.analyzeFrame(snoreFrame) } // burst 2 (0.6s)
        repeat(76) { detector.analyzeFrame(quietFrame) } // 11.4s apnea silence!

        val gaspRes = detector.analyzeFrame(gaspFrame)
        assertNotNull("11s post-snore silence followed by gasp must fire apnea trigger", gaspRes.apneaPauseSecDetected)
        assertTrue("Pause duration should be >= 10s", gaspRes.apneaPauseSecDetected!! >= 10)
        assertTrue("Apnea trigger should immediately fire recording", gaspRes.triggerFired)
    }

    @Test
    fun `13-band MFCC voiceprint yields high cosine similarity for identical speaker and lower for distinct spectrum`() {
        val lowVoice = ShortArray(4096) { i -> (sin(2.0 * PI * 150.0 * i / 16_000.0) * 8000.0).toInt().toShort() }
        val highVoice = ShortArray(4096) { i -> (sin(2.0 * PI * 1400.0 * i / 16_000.0) * 8000.0).toInt().toShort() }

        val mfccLowA = SnoreDetector.extractCompactVoiceprint(lowVoice)
        val mfccLowB = SnoreDetector.extractCompactVoiceprint(lowVoice)
        val mfccHigh = SnoreDetector.extractCompactVoiceprint(highVoice)

        assertEquals(13, mfccLowA.size)
        assertEquals(1.0f, SnoreDetector.cosineSimilarity(mfccLowA, mfccLowB), 0.001f)
        assertTrue(
            "Distinct voice frequencies should have noticeably lower similarity",
            SnoreDetector.cosineSimilarity(mfccLowA, mfccHigh) < 0.9f
        )
    }
}
