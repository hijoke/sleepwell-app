package com.sleeppulse.app.engine

import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.SleepStageSegment
import com.sleeppulse.app.domain.model.SleepStageType
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.WatchContext
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioTimelineAlignerTest {

    @Test
    fun `aligns clips into AWAKE_LIKELY_OTHER, SLEEP_AROUSAL_TRANSITION, SLEEP_FIRST_2H, and SLEEP_LATE_REM`() {
        val sleepStart = 1_700_000_000_000L
        val sleepEnd = sleepStart + 8 * 3600_000L
        val awakeStart = sleepStart + 3 * 3600_000L

        val record = DailyHealthRecord(
            wakeDate = "2026-12-22",
            sourceId = "garmin_personal_api",
            sourceLabel = "Garmin",
            sleepStartEpochMs = sleepStart,
            sleepEndEpochMs = sleepEnd,
            sleepStages = listOf(
                SleepStageSegment(SleepStageType.DEEP, sleepStart, awakeStart),
                SleepStageSegment(SleepStageType.AWAKE, awakeStart, awakeStart + 10 * 60_000L),
                SleepStageSegment(SleepStageType.REM, sleepStart + 5 * 3600_000L, sleepStart + 6 * 3600_000L)
            )
        )

        val clipFirst2h = SnoreClip(
            id = "1", wakeDate = "2026-12-22",
            startEpochMs = sleepStart + 30 * 60_000L, endEpochMs = sleepStart + 30 * 60_000L + 20_000L,
            durationSec = 20, peakDb = -20f, avgDb = -28f, filePath = "", fileSizeBytes = 0
        )
        // Right at sleep->awake arousal boundary (+20s into awake): must be preserved as SLEEP_AROUSAL_TRANSITION!
        val clipAtArousal = SnoreClip(
            id = "2a", wakeDate = "2026-12-22",
            startEpochMs = awakeStart + 20_000L, endEpochMs = awakeStart + 40_000L,
            durationSec = 20, peakDb = -16f, avgDb = -24f, filePath = "", fileSizeBytes = 0
        )
        // Deep into prolonged awake (+5 min after awake start): downgraded to AWAKE_LIKELY_OTHER
        val clipDuringLongAwake = SnoreClip(
            id = "2b", wakeDate = "2026-12-22",
            startEpochMs = awakeStart + 5 * 60_000L, endEpochMs = awakeStart + 5 * 60_000L + 20_000L,
            durationSec = 20, peakDb = -20f, avgDb = -28f, filePath = "", fileSizeBytes = 0
        )
        val clipDuringRem = SnoreClip(
            id = "3", wakeDate = "2026-12-22",
            startEpochMs = sleepStart + 5 * 3600_000L + 10 * 60_000L, endEpochMs = sleepStart + 5 * 3600_000L + 10 * 60_000L + 25_000L,
            durationSec = 25, peakDb = -17f, avgDb = -24f, filePath = "", fileSizeBytes = 0
        )
        val clipBeforeBed = SnoreClip(
            id = "4", wakeDate = "2026-12-22",
            startEpochMs = sleepStart - 20 * 60_000L, endEpochMs = sleepStart - 20 * 60_000L + 20_000L,
            durationSec = 20, peakDb = -18f, avgDb = -25f, filePath = "", fileSizeBytes = 0
        )

        val aligned = AudioTimelineAligner.alignClips(
            listOf(clipFirst2h, clipAtArousal, clipDuringLongAwake, clipDuringRem, clipBeforeBed),
            record
        )

        assertEquals(WatchContext.SLEEP_FIRST_2H, aligned[0].watchContext)
        assertEquals(WatchContext.SLEEP_AROUSAL_TRANSITION, aligned[1].watchContext)
        assertEquals(WatchContext.AWAKE_LIKELY_OTHER, aligned[2].watchContext)
        assertEquals(WatchContext.SLEEP_LATE_REM, aligned[3].watchContext)
        assertEquals(WatchContext.AWAKE_LIKELY_OTHER, aligned[4].watchContext)
    }
}
