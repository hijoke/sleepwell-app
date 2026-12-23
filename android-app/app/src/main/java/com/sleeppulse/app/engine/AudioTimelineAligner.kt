package com.sleeppulse.app.engine

import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.SleepStageType
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.WatchContext

/**
 * Layer 2 of the 3-layer multi-person separation pipeline (V2.0):
 * Cross-references recorded audio clip timestamps against watch sleep stages and awake windows.
 *
 * V2.0 critical fix: preserves clips occurring at SLEEP -> AWAKE micro-arousal transitions
 * (`SLEEP_AROUSAL_TRANSITION`) instead of discarding apnea-triggered choking awakenings as partner noise.
 */
object AudioTimelineAligner {

    private const val SLEEP_MARGIN_MS = 5 * 60 * 1000L
    private const val SUSTAINED_AWAKE_MIN_MS = 2 * 60 * 1000L
    private const val AROUSAL_TRANSITION_PRE_MS = 90_000L
    private const val FIRST_TWO_HOURS_MS = 2 * 3600 * 1000L

    fun alignClips(clips: List<SnoreClip>, healthRecord: DailyHealthRecord?): List<SnoreClip> {
        if (healthRecord == null) return clips
        val sleepStart = healthRecord.sleepStartEpochMs ?: return clips
        val sleepEnd = healthRecord.sleepEndEpochMs ?: return clips
        if (sleepEnd <= sleepStart) return clips
        return clips.map { it.copy(watchContext = determineWatchContext(it, healthRecord, sleepStart, sleepEnd)) }
    }

    fun determineWatchContext(
        clip: SnoreClip,
        healthRecord: DailyHealthRecord,
        sleepStart: Long,
        sleepEnd: Long
    ): WatchContext {
        val clipStart = clip.startEpochMs
        val clipEnd = clip.endEpochMs.coerceAtLeast(clipStart + 1000L)
        val clipDuration = (clipEnd - clipStart).toDouble()
        val clipMid = (clipStart + clipEnd) / 2L

        // 1. Completely outside watch sleep window -> user was awake/active
        if (clipEnd < sleepStart - SLEEP_MARGIN_MS || clipStart > sleepEnd + SLEEP_MARGIN_MS) {
            return WatchContext.AWAKE_LIKELY_OTHER
        }

        // 2. Check AWAKE segments: distinguish sleep->awake micro-arousal from sustained pre-existing wakefulness
        val awakeSegments = healthRecord.sleepStages.filter { it.stage == SleepStageType.AWAKE }
        val overlappingAwake = awakeSegments.filter { overlapMs(clipStart, clipEnd, it.startEpochMs, it.endEpochMs) > 0L }
        if (overlappingAwake.isNotEmpty()) {
            // If an awake segment started RIGHT around or shortly after clipStart, the sound likely woke the user!
            val isSleepToAwakeArousal = overlappingAwake.any { seg ->
                seg.startEpochMs >= sleepStart + 10 * 60_000L &&
                    seg.startEpochMs in (clipStart - AROUSAL_TRANSITION_PRE_MS)..(clipEnd + 60_000L)
            }
            if (isSleepToAwakeArousal) {
                return WatchContext.SLEEP_AROUSAL_TRANSITION
            }
            val sustainedOverlap = overlappingAwake
                .filter { (it.endEpochMs - it.startEpochMs) >= SUSTAINED_AWAKE_MIN_MS }
                .sumOf { overlapMs(clipStart, clipEnd, it.startEpochMs, it.endEpochMs) }
            if (sustainedOverlap / clipDuration >= 0.5) {
                return WatchContext.AWAKE_LIKELY_OTHER
            }
        }

        // 3. Check REM overlap and sleep-half position
        val remOverlap = healthRecord.sleepStages
            .filter { it.stage == SleepStageType.REM }
            .sumOf { overlapMs(clipStart, clipEnd, it.startEpochMs, it.endEpochMs) }

        val first2hCutoff = sleepStart + FIRST_TWO_HOURS_MS
        val sleepMidpoint = sleepStart + (sleepEnd - sleepStart) / 2L

        return when {
            clipMid <= first2hCutoff -> WatchContext.SLEEP_FIRST_2H
            remOverlap / clipDuration >= 0.35 || clipMid >= sleepMidpoint -> WatchContext.SLEEP_LATE_REM
            else -> WatchContext.SLEEP_GENERAL
        }
    }

    private fun overlapMs(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Long =
        (minOf(aEnd, bEnd) - maxOf(aStart, bStart)).coerceAtLeast(0L)
}
