package com.sleeppulse.app.engine

import com.sleeppulse.app.domain.model.ActivityIntensity
import com.sleeppulse.app.domain.model.ActivityRecord
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DeviationLevel
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.TagSource
import com.sleeppulse.app.domain.model.TimestampedDouble
import com.sleeppulse.app.domain.model.TimestampedInt
import com.sleeppulse.app.domain.model.WatchContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

class DeterministicAnalysisEngineTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val engine = DeterministicAnalysisEngine(zone)

    private fun buildHistory(
        endDateExclusive: LocalDate,
        days: Int,
        hrv: Double = 65.0,
        rhr: Int = 52,
        stress: Double = 15.0,
        resp: Double = 14.0,
        durationMin: Int = 460,
        weekdayBedHour: Int = 23,
        weekendBedHour: Int = 23
    ): List<DailyHealthRecord> {
        return (days downTo 1).map { offset ->
            val date = endDateExclusive.minusDays(offset.toLong())
            val isWeekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
            val bedHour = if (isWeekend) weekendBedHour else weekdayBedHour
            val bedDate = if (bedHour < 6) date else date.minusDays(1)
            val startMs = bedDate.atTime(bedHour, 0).atZone(zone).toInstant().toEpochMilli()
            val endMs = startMs + durationMin * 60_000L

            DailyHealthRecord(
                wakeDate = date.toString(),
                sourceId = "test",
                sourceLabel = "test",
                sleepStartEpochMs = startMs,
                sleepEndEpochMs = endMs,
                sleepDurationMin = durationMin,
                sleepScore = 85,
                hrvOvernightAvgMs = hrv + (offset % 3) - 1.0,
                restingHeartRateBpm = rhr + (offset % 2),
                overnightAvgStress = stress + (offset % 3),
                respirationAvgBrpm = resp + (offset % 2) * 0.2,
                bbSleepStart = 25,
                bbAfter3h = 52,
                bbWakeEnd = 88
            )
        }
    }

    @Test
    fun `rolling Median and IQR resists single-night extreme outlier`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 21, hrv = 64.0).toMutableList()
        // Inject one wild outlier night (HRV = 18 ms) that would distort a mean, but not Median/IQR
        history[5] = history[5].copy(hrvOvernightAvgMs = 18.0)

        val healthyToday = DailyHealthRecord(
            wakeDate = today.toString(),
            sourceId = "test",
            sourceLabel = "test",
            sleepDurationMin = 465,
            sleepScore = 88,
            hrvOvernightAvgMs = 66.0,
            restingHeartRateBpm = 52,
            overnightAvgStress = 15.0,
            respirationAvgBrpm = 14.0,
            bbSleepStart = 28,
            bbAfter3h = 54,
            bbWakeEnd = 90
        )

        val result = engine.analyze(healthyToday, history, emptyList())
        assertEquals(21, result.baselineWindowDays)
        assertNotNull(result.hrvBaseline.median)
        assertEquals(64.0, result.hrvBaseline.median!!, 1.5)
        assertEquals(DeviationLevel.NORMAL, result.hrvDeviation)
        assertEquals(RecoveryStatus.GREEN, result.recoveryStatus)
        assertFalse(result.falseHighScore)
    }

    @Test
    fun `detects False High Score when sleep duration is adequate but first-3h BB slope is flat`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 21)

        val falseHighToday = DailyHealthRecord(
            wakeDate = today.toString(),
            sourceId = "test",
            sourceLabel = "test",
            sleepDurationMin = 455, // >= personal need
            sleepScore = 84,        // Watch shows high score
            hrvOvernightAvgMs = 61.0,
            restingHeartRateBpm = 54,
            overnightAvgStress = 26.0,
            first3hAvgStress = 34.0,
            respirationAvgBrpm = 14.2,
            bbSleepStart = 25,
            bbAfter3h = 31,         // Only +6 points over 3h => 2.0 pts/hr (< 4.0 threshold!)
            bbWakeEnd = 70
        )

        val checkIn = SubjectiveCheckIn(wakeDate = today.toString(), score = 2)
        val result = engine.analyze(falseHighToday, history, emptyList(), checkIn)

        assertTrue(result.falseHighScore)
        assertNotNull(result.first3hBbSlopePerHour)
        assertEquals(2.0, result.first3hBbSlopePerHour!!, 0.01)
        assertTrue(result.subjectiveObjectiveDivergence)
        assertEquals(RecoveryStatus.YELLOW_RECOVER, result.recoveryStatus)
    }

    @Test
    fun `triggers Multi-Signal Resonance Warning and RED status after 2 consecutive degraded nights`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 22, hrv = 66.0, rhr = 52, stress = 14.0, resp = 14.0)
            .toMutableList()

        // Make yesterday (last element in history) degrade on 3+ signals
        val lastIdx = history.lastIndex
        history[lastIdx] = history[lastIdx].copy(
            hrvOvernightAvgMs = 48.0,
            restingHeartRateBpm = 59,
            overnightAvgStress = 27.0,
            respirationAvgBrpm = 15.8
        )

        // Today also degrades on 3+ signals
        val degradedToday = DailyHealthRecord(
            wakeDate = today.toString(),
            sourceId = "test",
            sourceLabel = "test",
            sleepDurationMin = 420,
            sleepScore = 72,
            hrvOvernightAvgMs = 45.0,
            restingHeartRateBpm = 60,
            overnightAvgStress = 29.0,
            respirationAvgBrpm = 16.0,
            bbSleepStart = 20,
            bbAfter3h = 26,
            bbWakeEnd = 58
        )

        val result = engine.analyze(degradedToday, history, emptyList())

        assertTrue("Should trigger 2-night multi-signal warning", result.multiSignalWarning)
        assertTrue(result.degradedSignalCount >= 3)
        assertEquals(RecoveryStatus.RED, result.recoveryStatus)
    }

    @Test
    fun `computes 7-day sleep debt with 7_5h fallback under 14 days and detects social jetlag over 60 min`() {
        val today = LocalDate.of(2026, 12, 22)
        // Weekday sleep at 23:00, weekend sleep at 01:00 -> +120 min midpoint shift (> 60 min warning!)
        val history = buildHistory(
            endDateExclusive = today,
            days = 10, // < 14 days -> should fall back to 450 min (7.5h)
            durationMin = 400, // 50 min debt per night
            weekdayBedHour = 23,
            weekendBedHour = 1
        )

        val target = history.last().copy(
            wakeDate = today.toString(),
            sleepDurationMin = 390 // 60 min debt tonight
        )

        val result = engine.analyze(target, history, emptyList())

        assertEquals(450, result.personalSleepNeedMin)
        // V2 exponential sleep debt (10-day window, decay=0.85/night): 60 + 50 * sum(0.85^1..9) = 278 min
        assertEquals(278, result.sleepDebt7dMin)
        assertNotNull(result.socialJetlagMin)
        assertTrue("Expected jetlag > 60 min, got ${result.socialJetlagMin}", result.socialJetlagMin!! > 60)
        assertTrue(result.socialJetlagWarning)
    }

    @Test
    fun `audio x watch coupling splits first-2h vs late-REM, excludes partner and awake, and detects HR+SpO2 resonance`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 16)
        val sleepStart = today.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val sleepEnd = today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()

        val first2hClipStart = sleepStart + 45 * 60_000L
        val lateRemClipStart = sleepStart + 5 * 3600_000L

        val todayRecord = DailyHealthRecord(
            wakeDate = today.toString(),
            sourceId = "test",
            sourceLabel = "test",
            sleepStartEpochMs = sleepStart,
            sleepEndEpochMs = sleepEnd,
            sleepDurationMin = 480,
            sleepScore = 82,
            hrvOvernightAvgMs = 64.0,
            restingHeartRateBpm = 53,
            overnightAvgHrBpm = 56,
            overnightAvgStress = 16.0,
            respirationAvgBrpm = 14.2,
            bbSleepStart = 25,
            bbAfter3h = 48,
            bbWakeEnd = 84,
            heartRateSamples = listOf(
                TimestampedInt(lateRemClipStart - 5 * 60_000L, 55),
                TimestampedInt(lateRemClipStart - 3 * 60_000L, 56),
                TimestampedInt(lateRemClipStart + 10_000L, 72) // +16 bpm spike!
            ),
            spo2AvgPercent = 96.0,
            spo2Samples = listOf(
                TimestampedDouble(lateRemClipStart - 3 * 60_000L, 96.0),
                TimestampedDouble(lateRemClipStart + 15_000L, 88.5) // < 90% and -7.5% drop!
            )
        )

        val clips = listOf(
            SnoreClip(
                id = "c1",
                wakeDate = today.toString(),
                startEpochMs = first2hClipStart,
                endEpochMs = first2hClipStart + 20_000L,
                durationSec = 20,
                peakDb = -20f,
                avgDb = -28f,
                filePath = "",
                fileSizeBytes = 0,
                watchContext = WatchContext.SLEEP_FIRST_2H,
                aiSpeakerLabel = SpeakerLabel.SELF,
                aiSoundType = SoundType.LIGHT_SNORE,
                aiSeverity = 2
            ),
            SnoreClip(
                id = "c2",
                wakeDate = today.toString(),
                startEpochMs = lateRemClipStart,
                endEpochMs = lateRemClipStart + 25_000L,
                durationSec = 25,
                peakDb = -15f,
                avgDb = -23f,
                filePath = "",
                fileSizeBytes = 0,
                watchContext = WatchContext.SLEEP_LATE_REM,
                aiSpeakerLabel = SpeakerLabel.SELF,
                aiSoundType = SoundType.APNEA_PAUSE_GASP,
                aiSeverity = 5
            ),
            SnoreClip(
                id = "c3_partner",
                wakeDate = today.toString(),
                startEpochMs = lateRemClipStart + 120_000L,
                endEpochMs = lateRemClipStart + 140_000L,
                durationSec = 20,
                peakDb = -19f,
                avgDb = -25f,
                filePath = "",
                fileSizeBytes = 0,
                watchContext = WatchContext.SLEEP_LATE_REM,
                userSpeakerLabel = SpeakerLabel.PARTNER,
                aiSoundType = SoundType.HEAVY_IRREGULAR_SNORE,
                aiSeverity = 4
            ),
            SnoreClip(
                id = "c4_awake",
                wakeDate = today.toString(),
                startEpochMs = sleepStart - 15 * 60_000L,
                endEpochMs = sleepStart - 15 * 60_000L + 18_000L,
                durationSec = 18,
                peakDb = -22f,
                avgDb = -30f,
                filePath = "",
                fileSizeBytes = 0,
                watchContext = WatchContext.AWAKE_LIKELY_OTHER
            )
        )

        val result = engine.analyze(todayRecord, history, clips)
        val coupling = result.audioCoupling

        assertEquals(4, coupling.totalClipsTonight)
        assertEquals(1, coupling.partnerOrNoiseClips)
        assertEquals(1, coupling.awakeFilteredClips)
        assertEquals(20, coupling.first2hSelfSnoreSec)
        assertEquals(25, coupling.lateRemSelfSnoreSec)
        assertEquals(1, coupling.lateRemHeavyCount)
        assertEquals(1, coupling.apneaEventCount)
        assertEquals(1, coupling.highRiskResonanceEvents.size)
        assertEquals(17, coupling.highRiskResonanceEvents.first().hrSpikeBpm)
        assertEquals(88.5, coupling.highRiskResonanceEvents.first().spo2MinPercent!!, 0.01)
    }

    @Test
    fun `couples previous-day steps, stairs, work drain, HR fluctuation, and late workout into daytime strain`() {
        val today = LocalDate.of(2026, 12, 22)
        val yesterday = today.minusDays(1)
        val history = buildHistory(today, days = 16).toMutableList()
        val sleepStartMs = yesterday.atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val sleepEndMs = today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()

        // Heavy daytime walking + stairs + high work stress + Body Battery drain on yesterday
        history[history.lastIndex] = history.last().copy(
            steps = 13500,
            floorsAscended = 16,
            activeCalories = 720,
            intensityMinutes = 55,
            bbDrained = 78,
            dailyAvgStress = 44.0,
            restingHeartRateBpm = 54,
            daytimeMaxHrBpm = 164
        )

        val lateRunStart = yesterday.atTime(20, 30).atZone(zone).toInstant().toEpochMilli()
        val lateRunEnd = yesterday.atTime(21, 20).atZone(zone).toInstant().toEpochMilli() // 1h40m before bed (< 3h!)
        val activities = listOf(
            ActivityRecord(
                activityId = "run1",
                activityDate = yesterday.toString(),
                sourceId = "test",
                sportType = "running",
                name = "夜跑",
                startEpochMs = lateRunStart,
                endEpochMs = lateRunEnd,
                durationMin = 50,
                avgHrBpm = 158,
                maxHrBpm = 175,
                calories = 520,
                trainingLoad = 105.0,
                intensityLevel = ActivityIntensity.HIGH
            )
        )

        val todayRec = DailyHealthRecord(
            wakeDate = today.toString(),
            sourceId = "test",
            sourceLabel = "test",
            sleepStartEpochMs = sleepStartMs,
            sleepEndEpochMs = sleepEndMs,
            sleepDurationMin = 450,
            deepSleepMin = 95,
            lightSleepMin = 250,
            remSleepMin = 105,
            awakeSleepMin = 20,
            sleepLatencyMin = 10,
            sleepScore = 84,
            hrvOvernightAvgMs = 64.0,
            restingHeartRateBpm = 53,
            overnightAvgStress = 16.0,
            respirationAvgBrpm = 14.0,
            bbSleepStart = 20,
            bbAfter3h = 46,
            bbWakeEnd = 84
        )

        val result = engine.analyze(
            targetRecord = todayRec,
            historyRecords = history,
            alignedClipsTonight = emptyList(),
            previousDayActivities = activities
        )

        val load = result.daytimeLoad
        assertNotNull(load)
        assertEquals(13500, load!!.steps)
        assertEquals(16, load.floorsAscended)
        assertEquals(78, load.bodyBatteryDrained)
        assertEquals(110, load.daytimeHrFluctuationBpm) // 164 - 54
        assertTrue(load.hasLateHighIntensityWorkout)
        assertTrue("Expected high strain >= 72, got ${load.daytimeStrainScore}", load.daytimeStrainScore >= 72)
        assertEquals("高耗透支", load.strainLevelZh)
        // Sleep architecture checks: 450 / (450 + 20 + 10) = 93.75% -> 94%
        assertEquals(94, result.sleepEfficiencyPercent)
        assertEquals(21, result.deepSleepPercent)
        assertEquals(23, result.remSleepPercent)
        // Heavy yesterday drain downgrades GREEN -> YELLOW_MAINTAIN
        assertEquals(RecoveryStatus.YELLOW_MAINTAIN, result.recoveryStatus)
    }

    @Test
    fun `linearly interpolates cross-midnight Body Battery samples to compute accurate first-3h slope`() {
        val today = LocalDate.of(2026, 12, 22)
        val yesterday = today.minusDays(1)
        val history = buildHistory(today, days = 10).toMutableList()
        val sleepStartMs = yesterday.atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val sleepEndMs = today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()

        // Sparse samples spanning yesterday (22:00) and today (01:00, 03:00, 07:00)
        // Linear interpolation at 23:00 between (22:00, 26) and (01:00, 38) => 30.0
        // Linear interpolation at 02:00 between (01:00, 38) and (03:00, 44) => 41.0
        // Slope = (41.0 - 30.0) / 3.0 = 3.67 pts/hr (< 4.0 -> triggers False High Score!)
        history[history.lastIndex] = history.last().copy(
            bodyBatterySamples = listOf(
                TimestampedInt(yesterday.atTime(22, 0).atZone(zone).toInstant().toEpochMilli(), 26)
            )
        )
        val target = DailyHealthRecord(
            wakeDate = today.toString(),
            sourceId = "test",
            sourceLabel = "test",
            sleepStartEpochMs = sleepStartMs,
            sleepEndEpochMs = sleepEndMs,
            sleepDurationMin = 470,
            sleepScore = 85,
            hrvOvernightAvgMs = 64.0,
            restingHeartRateBpm = 53,
            overnightAvgStress = 22.0,
            respirationAvgBrpm = 14.0,
            bbSleepStart = null, // Force interpolation from samples!
            bbAfter3h = null,
            bodyBatterySamples = listOf(
                TimestampedInt(today.atTime(1, 0).atZone(zone).toInstant().toEpochMilli(), 38),
                TimestampedInt(today.atTime(3, 0).atZone(zone).toInstant().toEpochMilli(), 44),
                TimestampedInt(today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli(), 76)
            )
        )

        val result = engine.analyze(target, history, emptyList())
        assertNotNull(result.first3hBbSlopePerHour)
        assertEquals(3.67, result.first3hBbSlopePerHour!!, 0.05)
        assertTrue(result.falseHighScore)
    }

    @Test
    fun `computes local 30-day personal tag sensitivity impacts when at least 2 tagged nights exist`() {
        val today = LocalDate.of(2026, 12, 22)
        val records = buildHistory(today.plusDays(1), days = 12, hrv = 66.0).toMutableList()
        // Lower HRV by ~14ms on nights following 3 alcohol tags
        val alcoholWakeIdx = listOf(2, 5, 8)
        val tags = alcoholWakeIdx.map { idx ->
            records[idx] = records[idx].copy(hrvOvernightAvgMs = 50.0, sleepScore = 71)
            val tagDate = LocalDate.parse(records[idx].wakeDate).minusDays(1).toString()
            MicroTag(
                id = "tag_$idx",
                date = tagDate,
                eventTime = "20:30",
                eventEpochMs = 1000L * idx,
                tagType = StandardTagType.ALCOHOL,
                displayLabel = "饮酒",
                rawText = "喝了两杯啤酒",
                source = TagSource.QUICK_PILL
            )
        }

        val summaries = records.map { r ->
            com.sleeppulse.app.domain.model.DailyHealthSummary(
                wakeDate = r.wakeDate, sleepStartEpochMs = r.sleepStartEpochMs, sleepEndEpochMs = r.sleepEndEpochMs,
                sleepDurationMin = r.sleepDurationMin, deepSleepMin = r.deepSleepMin, lightSleepMin = r.lightSleepMin,
                remSleepMin = r.remSleepMin, awakeSleepMin = r.awakeSleepMin, sleepScore = r.sleepScore,
                awakeCount = r.awakeCount, restlessMomentsCount = r.restlessMomentsCount,
                hrvOvernightAvgMs = r.hrvOvernightAvgMs, restingHeartRateBpm = r.restingHeartRateBpm,
                overnightAvgStress = r.overnightAvgStress, dailyAvgStress = r.dailyAvgStress,
                avgSkinTempDeviationC = r.avgSkinTempDeviationC, bbSleepStart = r.bbSleepStart,
                bbAfter3h = r.bbAfter3h, bbWakeEnd = r.bbWakeEnd, bbDrained = r.bbDrained,
                spo2AvgPercent = r.spo2AvgPercent, spo2MinPercent = r.spo2MinPercent,
                respirationAvgBrpm = r.respirationAvgBrpm, steps = r.steps, floorsAscended = r.floorsAscended
            )
        }
        val impacts = engine.computePersonalTagImpacts(summaries, tags)
        assertEquals(1, impacts.size)
        val alcoholImpact = impacts.first()
        assertEquals(StandardTagType.ALCOHOL, alcoholImpact.tagType)
        assertEquals(3, alcoholImpact.sampleCount)
        assertNotNull(alcoholImpact.hrvDeltaMs)
        assertTrue("Expected negative HRV delta, got ${alcoholImpact.hrvDeltaMs}", alcoholImpact.hrvDeltaMs!! < -10.0)
        assertTrue(alcoholImpact.summaryZh.contains("饮酒"))
    }

    @Test
    fun `V2 cold-start guard never assigns GREEN on 4h acute sleep deprivation and respects BB headroom`() {
        val today = LocalDate.of(2026, 12, 22)
        // Brand-new user with zero history who only slept 4 hours
        val acuteShortNight = DailyHealthRecord(
            wakeDate = today.toString(), sourceId = "test", sourceLabel = "test",
            sleepDurationMin = 240, sleepScore = 48, hrvOvernightAvgMs = 60.0,
            restingHeartRateBpm = 56, overnightAvgStress = 24.0
        )
        val resShort = engine.analyze(acuteShortNight, emptyList(), emptyList())
        assertTrue("4h sleep must never yield GREEN", resShort.recoveryStatus != RecoveryStatus.GREEN)
        assertTrue("Readiness score must be penalized below 65", resShort.v2.readinessScore < 65)

        // Headroom guard: going to bed at BB=85 and reaching BB=95 (+3.3/hr) must NOT flag False High Score!
        val highStartBb = DailyHealthRecord(
            wakeDate = today.toString(), sourceId = "test", sourceLabel = "test",
            sleepDurationMin = 460, sleepScore = 88, hrvOvernightAvgMs = 65.0,
            restingHeartRateBpm = 52, overnightAvgStress = 14.0,
            bbSleepStart = 85, bbAfter3h = 95, bbWakeEnd = 100
        )
        val resHeadroom = engine.analyze(highStartBb, buildHistory(today, 21), emptyList())
        assertFalse("High starting Body Battery headroom cap must NOT trigger False High Score", resHeadroom.falseHighScore)
    }

    @Test
    fun `V2 classifies HR Curve Shape, Symptom Radar, SRI, and Readiness 0-100`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 21, hrv = 66.0, rhr = 52, stress = 14.0, resp = 14.0)
        val startMs = today.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val endMs = today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()

        // Downward slope HR (nadir at end of sleep) + elevated skin temp (+0.6C) + elevated RHR/resp -> Symptom Radar!
        val hrSlope = (0..15).map { i -> TimestampedInt(startMs + i * 30 * 60_000L, 74 - i) }
        val illNight = DailyHealthRecord(
            wakeDate = today.toString(), sourceId = "test", sourceLabel = "test",
            sleepStartEpochMs = startMs, sleepEndEpochMs = endMs,
            sleepDurationMin = 450, sleepScore = 76,
            hrvOvernightAvgMs = 46.0, restingHeartRateBpm = 59,
            overnightAvgStress = 28.0, respirationAvgBrpm = 16.0,
            avgSkinTempDeviationC = 0.65,
            heartRateSamples = hrSlope
        )

        val res = engine.analyze(illNight, history, emptyList())
        assertEquals(com.sleeppulse.app.domain.model.HrCurveShape.DOWNWARD_SLOPE, res.v2.hrCurveShape)
        assertTrue(
            "Feverish skin temp + RHR + HRV + resp shift must trigger Symptom Radar",
            res.v2.symptomRadarLevel != com.sleeppulse.app.domain.model.SymptomRadarLevel.NONE
        )
        assertNotNull(res.v2.sleepRegularityIndex)
        assertTrue("Consistent 23:00-07:00 history should yield high SRI >= 80", res.v2.sleepRegularityIndex!! >= 80)
    }

    @Test
    fun `AI-to-local PersonalCalibrationProfile clamps unsafe extremes and visibly refines offline calculations`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 16, durationMin = 450)
        val rec = DailyHealthRecord(
            wakeDate = today.toString(), sourceId = "test", sourceLabel = "test",
            sleepDurationMin = 450, sleepScore = 84, hrvOvernightAvgMs = 64.0,
            restingHeartRateBpm = 52, overnightAvgStress = 16.0,
            bbSleepStart = 25, bbAfter3h = 38, bbWakeEnd = 82 // slope = 4.33 pts/hr
        )

        val defaultRes = engine.analyze(rec, history, emptyList())
        assertFalse("Default slope threshold 4.0 should NOT flag 4.33 pts/hr", defaultRes.falseHighScore)

        // Simulate hallucinated extreme values -> sanitized() must strictly clamp them to safe physiological limits
        val wildAiProfile = com.sleeppulse.app.domain.model.PersonalCalibrationProfile(
            sleepNeedAdjustMin = 999,       // clamped to +45
            caffeineLeadHours = 99.0,       // clamped to 12.0
            bbSlopeFalseHighThreshold = 9.0,// clamped to 5.5 -> 4.33 < 5.5 now flags False High Score!
            lateWorkoutCutoffHours = 0.5,   // clamped to 2.0
            learnedSleepTip = "睡前远离手机并调低空调到 21 度",
            calibratedAtDate = today.toString()
        )
        val clamped = wildAiProfile.sanitized()
        assertEquals(45, clamped.sleepNeedAdjustMin)
        assertEquals(12.0, clamped.caffeineLeadHours, 0.01)
        assertEquals(5.5, clamped.bbSlopeFalseHighThreshold, 0.01)
        assertEquals(2.0, clamped.lateWorkoutCutoffHours, 0.01)

        val calibratedRes = engine.analyze(rec, history, emptyList(), calibration = wildAiProfile)
        assertEquals(defaultRes.personalSleepNeedMin + 45, calibratedRes.personalSleepNeedMin)
        assertTrue("Calibrated threshold 5.5 should catch 4.33 pts/hr as False High Score", calibratedRes.falseHighScore)
        assertTrue(
            "Calibrated caffeine cutoff should be earlier than default",
            calibratedRes.recommendedCaffeineCutoff < defaultRes.recommendedCaffeineCutoff
        )
    }

    @Test
    fun `3-point HR curve smoothing resists single-epoch optical sensor drop at wake time`() {
        val today = LocalDate.of(2026, 12, 22)
        val history = buildHistory(today, days = 16)
        val startMs = today.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val endMs = today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()

        // Classic hammock curve (true nadir around midpoint ~50 bpm), PLUS one single-epoch 42 bpm sensor glitch at the end!
        val hrWithGlitch = (0..15).map { i ->
            val bpm = if (i == 15) 42 else 50 + kotlin.math.abs(i - 6) * 2
            TimestampedInt(startMs + i * 30 * 60_000L, bpm)
        }
        val rec = DailyHealthRecord(
            wakeDate = today.toString(), sourceId = "test", sourceLabel = "test",
            sleepStartEpochMs = startMs, sleepEndEpochMs = endMs,
            sleepDurationMin = 480, sleepScore = 88, hrvOvernightAvgMs = 66.0,
            restingHeartRateBpm = 51, overnightAvgStress = 14.0,
            heartRateSamples = hrWithGlitch
        )
        val res = engine.analyze(rec, history, emptyList())
        assertEquals(com.sleeppulse.app.domain.model.HrCurveShape.HAMMOCK, res.v2.hrCurveShape)
    }
}
