package com.sleeppulse.app.engine

import com.sleeppulse.app.data.adapter.TimelineMath
import com.sleeppulse.app.domain.model.ActionPrescription
import com.sleeppulse.app.domain.model.ActivityIntensity
import com.sleeppulse.app.domain.model.ActivityRecord
import com.sleeppulse.app.domain.model.AudioWatchCouplingStats
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DailyHealthSummary
import com.sleeppulse.app.domain.model.DaytimeLoadStats
import com.sleeppulse.app.domain.model.DeviationLevel
import com.sleeppulse.app.domain.model.HighRiskResonanceEvent
import com.sleeppulse.app.domain.model.HrCurveShape
import com.sleeppulse.app.domain.model.MetricBaseline
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.OsaRiskLevel
import com.sleeppulse.app.domain.model.PersonalCalibrationProfile
import com.sleeppulse.app.domain.model.PersonalTagImpact
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.SymptomRadarLevel
import com.sleeppulse.app.domain.model.V2HealthMetrics
import com.sleeppulse.app.domain.model.WatchContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure Kotlin V2.0 local sleep science & physiological analysis engine.
 *
 * Key upgrades over V1:
 * - Continuous 0..100 Readiness Score + cold-start physiological guardrails (no false GREEN on 4h sleep!).
 * - AI-to-Local Closed-Loop Personal Calibration ([PersonalCalibrationProfile]): safely incorporates
 *   bounded personal parameters refined by AI analysis over 7-30 days of subjective + biometric history.
 * - ln(RMSSD) 7-day vs 30-day SWC trend + intranight first-half vs second-half HRV curve.
 * - 3-point smoothed Nocturnal HR Curve Shape (Hammock / Downward Slope / Late Nadir / Flat Elevated) & HR Dip %.
 * - Early illness / overreaching Symptom Radar (skin temp + RHR + respiration + HRV).
 * - Exponentially decaying Sleep Debt with recovery-night repayment + nap credit.
 * - Sleep Regularity Index (SRI 0..100), midnight-safe Chronotype, Melatonin Window & Bedtime-linked Caffeine Cutoff.
 * - Headroom-aware False High Score detection (no false alarm when bedtime Body Battery >= 78).
 * - Whole-night SpO2 ODI3/T90 + Snore Score (0..100) + Snore Index + multimodal OSA risk screening.
 * - ACWR-aware previous-day strain + prescriptive daily strain target.
 */
class DeterministicAnalysisEngine(
    private val zoneId: ZoneId = ZoneId.systemDefault()
) {

    fun analyze(
        targetRecord: DailyHealthRecord,
        historyRecords: List<DailyHealthRecord>,
        alignedClipsTonight: List<SnoreClip>,
        subjectiveCheckIn: SubjectiveCheckIn? = null,
        previousDayActivities: List<ActivityRecord> = emptyList(),
        caffeineSensitivePersonal: Boolean = false,
        calibration: PersonalCalibrationProfile = PersonalCalibrationProfile(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): DailyAnalysisResult {
        val cal = calibration.sanitized()
        val targetDate = LocalDate.parse(targetRecord.wakeDate)
        val parsedHistory = historyRecords.map { it to LocalDate.parse(it.wakeDate) }

        val baselineStart = targetDate.minusDays(30)
        val baselineRecords = parsedHistory
            .filter { (_, d) -> !d.isBefore(baselineStart) && d.isBefore(targetDate) }
            .sortedBy { it.second }
            .map { it.first }

        val prevDayDate = targetDate.minusDays(1)
        val prevDayRecord = parsedHistory.lastOrNull { (_, d) -> d == prevDayDate }?.first

        // 1. 21-30 day Median & IQR baselines + ln(RMSSD) 7d/30d trend
        val hrvBaseline = computeBaseline(baselineRecords.mapNotNull { it.hrvOvernightAvgMs })
        val rhrBaseline = computeBaseline(baselineRecords.mapNotNull { it.restingHeartRateBpm?.toDouble() })
        val stressBaseline = computeBaseline(baselineRecords.mapNotNull { it.overnightAvgStress ?: it.dailyAvgStress })
        val respBaseline = computeBaseline(baselineRecords.mapNotNull { it.respirationAvgBrpm })

        val targetStress = targetRecord.overnightAvgStress ?: targetRecord.dailyAvgStress
        val hrvDev = evaluateDeviation(targetRecord.hrvOvernightAvgMs, hrvBaseline, true, 4.0)
        val rhrDev = evaluateDeviation(targetRecord.restingHeartRateBpm?.toDouble(), rhrBaseline, false, 2.0)
        val stressDev = evaluateDeviation(targetStress, stressBaseline, false, 3.5)
        val respDev = evaluateDeviation(targetRecord.respirationAvgBrpm, respBaseline, false, 0.8)

        val allUpToTarget = (baselineRecords + targetRecord).distinctBy { it.wakeDate }.sortedBy { it.wakeDate }
        val (hrv7dLn, hrv30dLn, hrvTrendZh) = computeLnHrvTrend(allUpToTarget)

        // 2. AI-calibrated personal sleep need, exponential sleep debt, SRI, chronotype & social jetlag
        val baseSleepNeedMin = computePersonalSleepNeed(baselineRecords, hrvBaseline)
        val personalSleepNeedMin = (baseSleepNeedMin + cal.sleepNeedAdjustMin).coerceIn(390, 560)
        val sleepDebt7dMin = computeExponentialSleepDebt(targetDate, allUpToTarget, personalSleepNeedMin)
        val socialJetlagMin = computeSocialJetlagMinutes(allUpToTarget)
        val socialJetlagWarning = (socialJetlagMin ?: 0) > SOCIAL_JETLAG_WARN_MIN
        val sri = computeSleepRegularityIndex(allUpToTarget.takeLast(14))
        val (chronotypeZh, melatoninWindow, afternoonDip) = computeCircadianProfile(allUpToTarget.takeLast(14))

        // 3. Sleep architecture + 3-pt smoothed nocturnal HR curve + intranight HRV halves + SpO2 ODI3/T90
        val (sleepEffPct, deepPct, remPct, archNote) = computeSleepArchitecture(targetRecord)
        val (hrShape, hrNadirOffsetMin, hrDipPct) = analyzeNocturnalHrCurve(targetRecord)
        val (hrvFirstHalf, hrvSecondHalf) = analyzeIntranightHrv(targetRecord)
        val (odi3, spo2Below90Min) = analyzeSpo2Desaturations(targetRecord)

        // 4. Previous-day ACWR-aware Daytime Load (with AI-calibrated late workout window)
        val daytimeLoad = computeDaytimeLoad(
            prevDate = prevDayDate.toString(),
            prevRecord = prevDayRecord,
            baselineRecords = baselineRecords,
            targetSleepStartMs = targetRecord.sleepStartEpochMs,
            activities = previousDayActivities.filter { it.activityDate == prevDayDate.toString() },
            lateWorkoutCutoffHours = cal.lateWorkoutCutoffHours
        )

        // 5. Headroom-aware False High Score & first-3h Body Battery recovery slope (AI-calibrated threshold)
        val first3hSlope = computeFirst3hBbSlopePerHour(targetRecord, prevDayRecord)
        val (falseHighScore, falseHighReason) = detectFalseHighScore(
            targetRecord, first3hSlope, personalSleepNeedMin, daytimeLoad, hrShape, cal.bbSlopeFalseHighThreshold
        )
        val subjectiveDivergence = subjectiveCheckIn != null &&
            subjectiveCheckIn.score <= 2 &&
            ((targetRecord.sleepScore ?: 0) >= 80 || (targetRecord.sleepDurationMin ?: 0) >= (personalSleepNeedMin * 0.92).roundToInt())

        // 6. Multi-signal resonance & Early Illness Symptom Radar
        val degradedSignals = buildList {
            if (hrvDev.isDegraded()) add("HRV偏低")
            if (rhrDev.isDegraded()) add("静息心率偏高")
            if (stressDev.isDegraded()) add("夜间压力偏高")
            if (respDev.isDegraded()) add("呼吸频率偏高")
        }
        val prevNightDegraded = prevDayRecord?.let {
            countDegradedSignalsForRecord(it, hrvBaseline, rhrBaseline, stressBaseline, respBaseline)
        } ?: 0
        val multiSignalWarning = degradedSignals.size >= 3 && prevNightDegraded >= 3
        val (radarLevel, radarReasons) = evaluateSymptomRadar(targetRecord, hrvDev, rhrDev, respDev, hrDipPct)

        // 7. Audio x Watch coupling + Snore Score (0-100) + Multimodal OSA Risk
        val audioCoupling = computeAudioWatchCoupling(targetRecord, alignedClipsTonight)
        val sleepHours = ((targetRecord.sleepDurationMin ?: 420) / 60.0).coerceAtLeast(1.0)
        val snoreScore = computeSnoreScore(audioCoupling, sleepHours)
        val snoreIndex = (audioCoupling.totalHeavyOrApneaCount + (audioCoupling.totalSelfSnoreSec / 25.0)) / sleepHours
        val (osaRisk, osaSummary) = evaluateOsaRisk(targetRecord, audioCoupling, odi3, spo2Below90Min)

        // 8. Continuous Readiness Score (0..100) + 4-tier Recovery Command Light (AI-weighted & cold-start safe!)
        val readinessScore = computeReadinessScore(
            record = targetRecord, personalNeed = personalSleepNeedMin, sleepEffPct = sleepEffPct,
            hrvDev = hrvDev, rhrDev = rhrDev, stressDev = stressDev, respDev = respDev,
            first3hSlope = first3hSlope, hrShape = hrShape, radarLevel = radarLevel,
            osaRisk = osaRisk, sleepDebtMin = sleepDebt7dMin, subjectiveScore = subjectiveCheckIn?.score,
            daytimeLoad = daytimeLoad, calibration = cal
        )

        val (recoveryStatus, summary) = determineRecoveryStatus(
            readinessScore = readinessScore, hrvDev = hrvDev, rhrDev = rhrDev, stressDev = stressDev,
            respDev = respDev, falseHighScore = falseHighScore, subjectiveDivergence = subjectiveDivergence,
            subjectiveScore = subjectiveCheckIn?.score, sleepDebt7dMin = sleepDebt7dMin,
            multiSignalWarning = multiSignalWarning, radarLevel = radarLevel, audioCoupling = audioCoupling,
            osaRisk = osaRisk, daytimeLoad = daytimeLoad, sleepDurationMin = targetRecord.sleepDurationMin,
            sleepEffPct = sleepEffPct, personalSleepNeedMin = personalSleepNeedMin
        )

        // 9. Circadian-aligned Bedtime Window & Dynamic AI-Calibrated Caffeine Cutoff
        val (bedtimeWindow, bedtimeStartMin) = suggestBedtimeWindow(
            targetDate = targetDate,
            allRecords = allUpToTarget,
            personalSleepNeedMin = personalSleepNeedMin,
            sleepDebt7dMin = sleepDebt7dMin,
            recoveryStatus = recoveryStatus,
            daytimeLoad = daytimeLoad
        )
        val caffeineCutoff = suggestCaffeineCutoff(
            bedtimeStartMin = bedtimeStartMin,
            status = recoveryStatus,
            falseHighScore = falseHighScore,
            sleepDebt7dMin = sleepDebt7dMin,
            sleepLatencyMin = targetRecord.sleepLatencyMin,
            caffeineSensitivePersonal = caffeineSensitivePersonal,
            baseCaffeineLeadHours = cal.caffeineLeadHours
        )
        val strainTarget = buildPrescriptiveStrainTarget(recoveryStatus, readinessScore, daytimeLoad)
        val fragmentation = (targetRecord.awakeCount ?: 0) + (targetRecord.restlessMomentsCount ?: 0)

        val v2 = V2HealthMetrics(
            readinessScore = readinessScore,
            hrv7dLnAvg = hrv7dLn,
            hrv30dLnMean = hrv30dLn,
            hrvTrendZh = hrvTrendZh,
            hrCurveShape = hrShape,
            hrNadirOffsetMin = hrNadirOffsetMin,
            hrDipPercent = hrDipPct,
            hrvFirstHalfMs = hrvFirstHalf,
            hrvSecondHalfMs = hrvSecondHalf,
            odi3PerHour = odi3,
            spo2Below90Min = spo2Below90Min,
            sleepRegularityIndex = sri,
            chronotypeZh = chronotypeZh,
            melatoninWindowLabel = melatoninWindow,
            afternoonDipLabel = afternoonDip,
            symptomRadarLevel = radarLevel,
            symptomRadarReasons = radarReasons,
            snoreScore = snoreScore,
            snoreIndexPerHour = (snoreIndex * 10.0).roundToInt() / 10.0,
            osaRiskLevel = osaRisk,
            osaRiskSummaryZh = osaSummary,
            prescriptiveStrainTargetZh = strainTarget,
            sleepFragmentationCount = if (targetRecord.awakeCount != null || targetRecord.restlessMomentsCount != null) fragmentation else null
        )

        return DailyAnalysisResult(
            wakeDate = targetRecord.wakeDate, baselineWindowDays = baselineRecords.size,
            hrvBaseline = hrvBaseline, hrvDeviation = hrvDev,
            rhrBaseline = rhrBaseline, rhrDeviation = rhrDev,
            stressBaseline = stressBaseline, stressDeviation = stressDev,
            respirationBaseline = respBaseline, respirationDeviation = respDev,
            first3hBbSlopePerHour = first3hSlope, falseHighScore = falseHighScore,
            falseHighScoreReason = falseHighReason, subjectiveObjectiveDivergence = subjectiveDivergence,
            sleepEfficiencyPercent = sleepEffPct, deepSleepPercent = deepPct,
            remSleepPercent = remPct, architectureNoteZh = archNote,
            daytimeLoad = daytimeLoad, personalSleepNeedMin = personalSleepNeedMin,
            sleepDebt7dMin = sleepDebt7dMin, socialJetlagMin = socialJetlagMin,
            socialJetlagWarning = socialJetlagWarning, multiSignalWarning = multiSignalWarning,
            degradedSignalCount = degradedSignals.size, degradedSignals = degradedSignals,
            audioCoupling = audioCoupling, recoveryStatus = recoveryStatus,
            recoverySummary = summary, recommendedCaffeineCutoff = caffeineCutoff,
            recommendedBedtimeWindow = bedtimeWindow, v2 = v2, computedAtEpochMs = nowEpochMs
        )
    }

    // ==================== V2 Scientific Modules ====================

    private fun computeLnHrvTrend(records: List<DailyHealthRecord>): Triple<Double?, Double?, String?> {
        val ln30 = records.takeLast(30).mapNotNull { it.hrvOvernightAvgMs?.takeIf { v -> v > 1.0 }?.let(::ln) }
        val ln7 = records.takeLast(7).mapNotNull { it.hrvOvernightAvgMs?.takeIf { v -> v > 1.0 }?.let(::ln) }
        if (ln30.size < 7 || ln7.size < 3) return Triple(null, null, null)
        val mean30 = ln30.average()
        val sd30 = sqrt(ln30.map { (it - mean30) * (it - mean30) }.average()).coerceAtLeast(0.05)
        val mean7 = ln7.average()
        val swc = 0.5 * sd30 // Plews et al. Smallest Worthwhile Change
        val trendZh = when {
            mean7 >= mean30 + swc -> "7日自主神经趋势上升（超量恢复良好）"
            mean7 <= mean30 - swc -> "7日 HRV 持续低于 30 天基线（提示累积疲劳）"
            else -> "7日自主神经恢复平稳"
        }
        return Triple(mean7, mean30, trendZh)
    }

    private fun analyzeNocturnalHrCurve(record: DailyHealthRecord): Triple<HrCurveShape, Int?, Double?> {
        val start = record.sleepStartEpochMs ?: return Triple(HrCurveShape.UNKNOWN, null, null)
        val end = record.sleepEndEpochMs ?: return Triple(HrCurveShape.UNKNOWN, null, null)
        if (end <= start + 2 * 3600_000L) return Triple(HrCurveShape.UNKNOWN, null, null)
        val night = record.heartRateSamples.filter { it.epochMs in start..end }.sortedBy { it.epochMs }
        if (night.size < 5) return Triple(HrCurveShape.UNKNOWN, null, null)

        // True 3-point moving-average smoothing prevents single-epoch optical HR glitches from distorting nadir!
        var minSmoothed = Double.MAX_VALUE
        var minEpochMs = night.first().epochMs
        for (i in night.indices) {
            val lo = (i - 1).coerceAtLeast(0)
            val hi = (i + 1).coerceAtMost(night.lastIndex)
            var sum = 0.0
            for (j in lo..hi) sum += night[j].value
            val avg = sum / (hi - lo + 1)
            if (avg < minSmoothed) {
                minSmoothed = avg
                minEpochMs = night[i].epochMs
            }
        }
        val nadirOffsetMin = ((minEpochMs - start) / 60_000L).toInt().coerceAtLeast(0)
        val totalMin = ((end - start) / 60_000L).toDouble().coerceAtLeast(120.0)
        val nadirPct = nadirOffsetMin / totalMin

        val firstThird = night.filter { it.epochMs <= start + (end - start) / 3L }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
            ?: return Triple(HrCurveShape.UNKNOWN, null, null)
        val lastThird = night.filter { it.epochMs >= start + 2 * (end - start) / 3L }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
            ?: return Triple(HrCurveShape.UNKNOWN, null, null)
        val refHigh = maxOf(firstThird, record.daytimeMaxHrBpm?.let { it * 0.55 } ?: firstThird)
        val dipPct = if (refHigh > 30.0) ((refHigh - minSmoothed) / refHigh * 100.0).coerceIn(0.0, 50.0) else null

        val shape = when {
            dipPct != null && dipPct < 7.0 && (record.overnightAvgStress ?: 0.0) >= 22.0 -> HrCurveShape.FLAT_ELEVATED
            nadirPct in 0.25..0.68 && firstThird >= minSmoothed + 3.0 -> HrCurveShape.HAMMOCK
            firstThird > lastThird + 4.5 && nadirPct > 0.65 -> HrCurveShape.DOWNWARD_SLOPE
            nadirPct > 0.72 -> HrCurveShape.LATE_NADIR
            else -> HrCurveShape.HAMMOCK
        }
        return Triple(shape, nadirOffsetMin, dipPct?.let { (it * 10.0).roundToInt() / 10.0 })
    }

    private fun analyzeIntranightHrv(record: DailyHealthRecord): Pair<Double?, Double?> {
        val start = record.sleepStartEpochMs ?: return null to null
        val end = record.sleepEndEpochMs ?: return null to null
        val mid = start + (end - start) / 2L
        val night = record.hrvSamples.filter { it.epochMs in start..end }
        if (night.size < 4) return null to null
        val h1 = night.filter { it.epochMs < mid }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
        val h2 = night.filter { it.epochMs >= mid }.map { it.value }.takeIf { it.isNotEmpty() }?.average()
        return h1?.let { (it * 10.0).roundToInt() / 10.0 } to h2?.let { (it * 10.0).roundToInt() / 10.0 }
    }

    private fun analyzeSpo2Desaturations(record: DailyHealthRecord): Pair<Double?, Int?> {
        val samples = record.spo2Samples
        if (samples.size < 4) return null to null
        val sleepHours = ((record.sleepDurationMin ?: 420) / 60.0).coerceAtLeast(1.0)
        // Compute ODI3 (drops >= 3% below rolling local baseline) & estimated minutes < 90%
        var drops = 0
        var inDrop = false
        var below90Count = 0
        val ref = record.spo2AvgPercent ?: samples.map { it.value }.average()
        for (i in samples.indices) {
            val v = samples[i].value
            if (v < 90.0) below90Count++
            val localBase = if (i >= 2) maxOf(samples[i - 1].value, samples[i - 2].value, ref) else ref
            if (localBase - v >= 3.0) {
                if (!inDrop) {
                    drops++
                    inDrop = true
                }
            } else {
                inDrop = false
            }
        }
        val avgStepMin = if (samples.size >= 2) {
            ((samples.last().epochMs - samples.first().epochMs) / 60_000.0 / (samples.size - 1)).coerceIn(1.0, 60.0)
        } else 1.0
        val odi3 = ((drops / sleepHours) * 10.0).roundToInt() / 10.0
        val below90Min = (below90Count * avgStepMin).roundToInt()
        return odi3 to below90Min
    }

    private fun evaluateSymptomRadar(
        record: DailyHealthRecord,
        hrvDev: DeviationLevel,
        rhrDev: DeviationLevel,
        respDev: DeviationLevel,
        hrDipPct: Double?
    ): Pair<SymptomRadarLevel, List<String>> {
        val reasons = mutableListOf<String>()
        val temp = record.avgSkinTempDeviationC
        if (temp != null && temp >= 0.4) reasons.add(String.format("皮温偏高 +%.1f°C", temp))
        if (respDev.isDegraded()) reasons.add("夜间呼吸频率升高")
        if (rhrDev.isDegraded()) reasons.add("静息心率上浮")
        if (hrvDev == DeviationLevel.SIGNIFICANTLY_DEGRADED) reasons.add("HRV 显著下探")
        if (hrDipPct != null && hrDipPct < 7.0) reasons.add("夜间心率未充分回落")

        val level = when {
            (temp != null && temp >= 0.7) || (temp != null && temp >= 0.4 && reasons.size >= 2) || reasons.size >= 3 ->
                SymptomRadarLevel.MAJOR
            reasons.size >= 2 || (temp != null && temp >= 0.4) ->
                SymptomRadarLevel.MINOR
            else -> SymptomRadarLevel.NONE
        }
        return level to reasons
    }

    /**
     * Exponentially decaying Sleep Debt with recovery-night repayment + nap credit.
     * Each older day decays by 0.85; surplus sleep repays existing debt at 65% efficiency (capped at 0).
     */
    fun computeExponentialSleepDebt(
        targetDate: LocalDate,
        records: List<DailyHealthRecord>,
        personalSleepNeedMin: Int
    ): Int {
        val windowStart = targetDate.minusDays(9)
        val sorted = records
            .filter {
                val d = LocalDate.parse(it.wakeDate)
                !d.isBefore(windowStart) && !d.isAfter(targetDate)
            }
            .sortedBy { it.wakeDate }
        var debt = 0.0
        for (rec in sorted) {
            val actual = rec.sleepDurationMin ?: continue
            val napCredit = (rec.napDurationMin ?: 0).coerceAtMost(45)
            debt *= 0.85
            val delta = personalSleepNeedMin - (actual + napCredit)
            debt = if (delta >= 0) debt + delta else (debt + delta * 0.65).coerceAtLeast(0.0)
        }
        return debt.roundToInt().coerceIn(0, 600)
    }

    /** Sleep Regularity Index (0..100) based on bedtime & wake-time standard deviation over recent 14 days. */
    fun computeSleepRegularityIndex(records: List<DailyHealthRecord>): Int? {
        val onsets = mutableListOf<Double>()
        val offsets = mutableListOf<Double>()
        for (r in records) {
            val s = r.sleepStartEpochMs ?: continue
            val e = r.sleepEndEpochMs ?: continue
            if (e <= s) continue
            onsets.add(noonCenteredMinutes(s))
            offsets.add(noonCenteredMinutes(e))
        }
        if (onsets.size < 4) return null
        val sdOnset = stdDev(onsets)
        val sdOffset = stdDev(offsets)
        val combinedSd = (sdOnset + sdOffset) / 2.0
        // 0 min SD -> 100 SRI; 90 min SD -> ~55 SRI; 180 min SD -> 10 SRI
        return (100.0 - combinedSd * 0.5).roundToInt().coerceIn(10, 100)
    }

    private fun computeCircadianProfile(records: List<DailyHealthRecord>): Triple<String?, String?, String?> {
        val midpoints = records.mapNotNull { r ->
            val s = r.sleepStartEpochMs ?: return@mapNotNull null
            val e = r.sleepEndEpochMs ?: return@mapNotNull null
            if (e <= s) null else noonCenteredMinutes(s + (e - s) / 2L)
        }.sorted()
        val onsets = records.mapNotNull { r -> r.sleepStartEpochMs?.let(::noonCenteredMinutes) }.sorted()
        if (midpoints.size < 3 || onsets.isEmpty()) return Triple(null, null, null)

        val medMidNoon = percentile(midpoints, 50.0) // 0 = 12:00, 720 = 00:00, 885 = 02:45, 975 = 04:15
        val clockMidMin = ((medMidNoon.roundToInt() + 720) % 1440)
        val chronotype = when {
            medMidNoon < 885.0 -> "早鸟型（晨间高效）"      // midpoint before 02:45 (safe across midnight!)
            medMidNoon > 975.0 -> "晚睡型（午后/晚间高效）" // midpoint after 04:15
            else -> "均衡型（标准节律）"
        }
        val medOnsetClock = ((percentile(onsets, 50.0).roundToInt() + 720) % 1440)
        val melStart = (medOnsetClock - 25 + 1440) % 1440
        val melEnd = (medOnsetClock + 25) % 1440
        // Afternoon circadian dip typically occurs ~12h after sleep midpoint
        val dipStart = (clockMidMin + 11 * 60) % 1440
        val dipEnd = (dipStart + 90) % 1440
        return Triple(
            chronotype,
            "${formatMinutes(melStart)} - ${formatMinutes(melEnd)}",
            "${formatMinutes(dipStart)} - ${formatMinutes(dipEnd)}"
        )
    }

    private fun computeSnoreScore(coupling: AudioWatchCouplingStats, sleepHours: Double): Int {
        val snorePct = (coupling.totalSelfSnoreSec / (sleepHours * 3600.0)) * 100.0
        val base = snorePct * 3.5 +
            coupling.first2hHeavyCount * 6.0 +
            coupling.lateRemHeavyCount * 8.0 +
            coupling.apneaEventCount * 16.0 +
            coupling.snoreArousalCount * 7.0
        return base.roundToInt().coerceIn(0, 100)
    }

    private fun evaluateOsaRisk(
        record: DailyHealthRecord,
        coupling: AudioWatchCouplingStats,
        odi3: Double?,
        spo2Below90Min: Int?
    ): Pair<OsaRiskLevel, String?> {
        var score = 0
        val hints = mutableListOf<String>()
        if (coupling.apneaEventCount >= 2) { score += 3; hints.add("疑似呼吸停顿/喘息 ${coupling.apneaEventCount} 次") }
        else if (coupling.apneaEventCount == 1) { score += 1; hints.add("检测到 1 次疑似呼吸停顿") }
        if (coupling.highRiskResonanceEvents.size >= 2) { score += 3; hints.add("重鼾叠加心率/血氧共振 ${coupling.highRiskResonanceEvents.size} 次") }
        else if (coupling.highRiskResonanceEvents.size == 1) { score += 2; hints.add("出现重鼾伴心率/血氧波动") }
        if ((odi3 ?: 0.0) >= 5.0) { score += 3; hints.add("血氧下降指数 ODI3 达 ${odi3}/h") }
        if ((record.spo2MinPercent ?: 96.0) < 88.0 || (spo2Below90Min ?: 0) >= 5) {
            score += 2; hints.add("最低血氧低至 ${record.spo2MinPercent?.roundToInt() ?: "--"}%")
        }
        if (coupling.snoreArousalCount >= 2) { score += 1; hints.add("疑似因鼾惊醒 ${coupling.snoreArousalCount} 次") }

        val level = when {
            score >= 4 -> OsaRiskLevel.HIGH
            score >= 2 -> OsaRiskLevel.MODERATE
            else -> OsaRiskLevel.LOW
        }
        val summary = if (hints.isEmpty()) null else hints.joinToString("，")
        return level to summary
    }

    private fun computeReadinessScore(
        record: DailyHealthRecord,
        personalNeed: Int,
        sleepEffPct: Int?,
        hrvDev: DeviationLevel,
        rhrDev: DeviationLevel,
        stressDev: DeviationLevel,
        respDev: DeviationLevel,
        first3hSlope: Double?,
        hrShape: HrCurveShape,
        radarLevel: SymptomRadarLevel,
        osaRisk: OsaRiskLevel,
        sleepDebtMin: Int,
        subjectiveScore: Int?,
        daytimeLoad: DaytimeLoadStats?,
        calibration: PersonalCalibrationProfile = PersonalCalibrationProfile()
    ): Int {
        var score = 82.0

        // 1. Physiological deviations vs personal baseline (with AI-calibrated personal HRV weight)
        fun devPenalty(dev: DeviationLevel, weight: Double) = when (dev) {
            DeviationLevel.ABOVE_NORMAL -> weight * 0.45
            DeviationLevel.NORMAL, DeviationLevel.INSUFFICIENT_DATA -> 0.0
            DeviationLevel.MILDLY_DEGRADED -> -weight
            DeviationLevel.SIGNIFICANTLY_DEGRADED -> -weight * 2.0
        }
        score += devPenalty(hrvDev, 9.0 * calibration.hrvWeightMultiplier)
        score += devPenalty(rhrDev, 7.0)
        score += devPenalty(stressDev, 6.0)
        score += devPenalty(respDev, 5.0)

        // 2. Sleep duration & architecture (cold-start safe + AI-calibrated personal sleep duration sensitivity!)
        record.sleepDurationMin?.let { dur ->
            val ratio = dur.toDouble() / personalNeed.coerceAtLeast(360)
            val durMult = calibration.sleepDurationWeightMultiplier
            score += when {
                ratio >= 0.96 -> 5.0 * durMult
                ratio >= 0.85 -> 0.0
                ratio >= 0.72 -> -10.0 * durMult
                else -> -22.0 * durMult
            }
        }
        sleepEffPct?.let { eff ->
            if (eff < 78) score -= 12.0 else if (eff < 85) score -= 5.0 else if (eff >= 92) score += 3.0
        }

        // 3. First-3h BB recovery & HR curve shape
        val slopeFloor = calibration.bbSlopeFalseHighThreshold
        if (first3hSlope != null && (record.bbSleepStart ?: 50) < 78) {
            if (first3hSlope < slopeFloor - 1.0) score -= 10.0
            else if (first3hSlope < slopeFloor) score -= 5.0
            else if (first3hSlope >= slopeFloor + 2.0) score += 3.0
        }
        when (hrShape) {
            HrCurveShape.HAMMOCK -> score += 3.0
            HrCurveShape.DOWNWARD_SLOPE, HrCurveShape.LATE_NADIR -> score -= 4.0
            HrCurveShape.FLAT_ELEVATED -> score -= 9.0
            HrCurveShape.UNKNOWN -> Unit
        }

        // 4. Sleep debt, Symptom Radar, OSA risk, Yesterday strain & Subjective check-in
        if (sleepDebtMin >= 180) score -= 9.0 else if (sleepDebtMin >= 90) score -= 4.0
        if (radarLevel == SymptomRadarLevel.MAJOR) score -= 18.0 else if (radarLevel == SymptomRadarLevel.MINOR) score -= 7.0
        if (osaRisk == OsaRiskLevel.HIGH) score -= 14.0 else if (osaRisk == OsaRiskLevel.MODERATE) score -= 5.0
        if ((daytimeLoad?.daytimeStrainScore ?: 0) >= 75) score -= 5.0
        subjectiveScore?.let { s ->
            when (s) {
                1 -> score -= 16.0
                2 -> score -= 8.0
                4 -> score += 3.0
                5 -> score += 5.0
            }
        }
        return score.roundToInt().coerceIn(15, 100)
    }

    // ==================== Core Physiological & Coupling Methods ====================

    fun computeDaytimeLoad(
        prevDate: String,
        prevRecord: DailyHealthRecord?,
        baselineRecords: List<DailyHealthRecord> = emptyList(),
        targetSleepStartMs: Long?,
        activities: List<ActivityRecord>,
        lateWorkoutCutoffHours: Double = 3.0
    ): DaytimeLoadStats? {
        if (prevRecord == null && activities.isEmpty()) return null
        val steps = prevRecord?.steps
        val floors = prevRecord?.floorsAscended
        val activeCal = prevRecord?.activeCalories
        val intensityMin = prevRecord?.intensityMinutes
        val bbDrained = prevRecord?.bbDrained
        val dailyStress = prevRecord?.dailyAvgStress
        val hrFluct = if (prevRecord?.daytimeMaxHrBpm != null && prevRecord.restingHeartRateBpm != null) {
            (prevRecord.daytimeMaxHrBpm - prevRecord.restingHeartRateBpm).coerceAtLeast(0)
        } else null

        val workoutDuration = activities.sumOf { it.durationMin }
        val totalLoad = activities.sumOf { it.trainingLoad ?: (it.durationMin * 1.1) }
        val lateWindowMs = (lateWorkoutCutoffHours.coerceIn(2.0, 4.5) * 3600_000.0).toLong()
        val hasLateHighWorkout = targetSleepStartMs != null && activities.any { act ->
            val endsWithinWindow = (targetSleepStartMs - act.endEpochMs) in 0L..lateWindowMs
            val high = act.intensityLevel == ActivityIntensity.HIGH ||
                act.intensityLevel == ActivityIntensity.VERY_HIGH ||
                (act.intensityLevel == ActivityIntensity.MODERATE && act.durationMin >= 45)
            endsWithinWindow && high
        }

        // Deduplicate running steps vs formal workouts & compare to personal 28-day chronic baseline (ACWR)
        val chronicSteps = baselineRecords.mapNotNull { it.steps?.toDouble() }.takeIf { it.size >= 5 }?.average()?.coerceAtLeast(4500.0) ?: 9000.0
        val chronicDrain = baselineRecords.mapNotNull { it.bbDrained?.toDouble() }.takeIf { it.size >= 5 }?.average()?.coerceAtLeast(35.0) ?: 55.0
        val nonWorkoutSteps = ((steps ?: 0) - workoutDuration * 110).coerceAtLeast(0)

        val stepsPart = (nonWorkoutSteps / (chronicSteps * 1.45) * 20.0).coerceIn(0.0, 20.0)
        val floorsPart = ((floors ?: 0) / 15.0 * 7.0).coerceIn(0.0, 7.0)
        val drainPart = ((bbDrained ?: 0) / (chronicDrain * 1.35) * 30.0).coerceIn(0.0, 30.0)
        val stressPart = (((dailyStress ?: 20.0) - 15.0).coerceAtLeast(0.0) / 45.0 * 18.0).coerceIn(0.0, 18.0)
        val workoutPart = ((totalLoad / 120.0 * 20.0) + (intensityMin ?: 0) / 75.0 * 5.0).coerceIn(0.0, 25.0)
        val strainScore = (stepsPart + floorsPart + drainPart + stressPart + workoutPart).roundToInt().coerceIn(0, 100)

        val acwr = if (bbDrained != null && baselineRecords.size >= 7) {
            ((bbDrained / chronicDrain) * 100.0).roundToInt() / 100.0
        } else null

        val strainLevel = when {
            strainScore >= 72 -> "高耗透支"
            strainScore >= 48 -> "中高负荷"
            strainScore >= 25 -> "常规消耗"
            else -> "轻松低耗"
        }
        val parts = buildList {
            steps?.let { if (it > 0) add("走 ${it} 步") }
            floors?.let { if (it > 0) add("爬楼 ${it} 层") }
            if (activities.isNotEmpty()) add("运动 ${activities.size} 次(${workoutDuration}分)")
            bbDrained?.let { if (it > 0) add("白天掉电 ${it} 点") }
            dailyStress?.let { if (it >= 35) add("白天压力偏高(${it.roundToInt()})") }
            if (hasLateHighWorkout) add("睡前3h内有高强度运动")
        }
        val summary = if (parts.isEmpty()) "昨天整体消耗平稳（$strainLevel）"
        else "昨天${parts.joinToString("、")}，综合日间消耗 $strainScore/100（$strainLevel）"

        return DaytimeLoadStats(
            prevDate, steps, floors, activeCal, intensityMin, bbDrained, dailyStress, hrFluct,
            activities.size, workoutDuration, totalLoad, hasLateHighWorkout, strainScore, acwr, strainLevel, summary
        )
    }

    private fun computeSleepArchitecture(record: DailyHealthRecord): ArchitectureQuad {
        val asleep = record.sleepDurationMin ?: return ArchitectureQuad(null, null, null, null)
        if (asleep <= 0) return ArchitectureQuad(null, null, null, null)
        val timeInBed = (asleep + (record.awakeSleepMin ?: 0).coerceAtLeast(0) + (record.sleepLatencyMin ?: 0).coerceAtLeast(0)).coerceAtLeast(asleep)
        val efficiency = ((asleep.toDouble() / timeInBed) * 100.0).roundToInt().coerceIn(0, 100)
        val deepPct = record.deepSleepMin?.let { ((it.toDouble() / asleep) * 100.0).roundToInt().coerceIn(0, 100) }
        val remPct = record.remSleepMin?.let { ((it.toDouble() / asleep) * 100.0).roundToInt().coerceIn(0, 100) }
        val note = when {
            efficiency < 82 -> "睡眠效率偏低(${efficiency}%)，夜间醒来偏多，建议排查打鼾、憋尿或卧室闷热。"
            deepPct != null && deepPct < 13 -> "深睡比例偏少(${deepPct}%)，身体和肌肉的深度修复打了折扣。"
            remPct != null && remPct < 16 -> "做梦修复期(REM)偏少(${remPct}%)，白天容易注意力发散或情绪紧绷。"
            else -> "睡眠效率 ${efficiency}%${deepPct?.let { " · 深睡 ${it}%" }.orEmpty()}${remPct?.let { " · 梦境 ${it}%" }.orEmpty()}，结构较均衡。"
        }
        return ArchitectureQuad(efficiency, deepPct, remPct, note)
    }

    private data class ArchitectureQuad(val efficiency: Int?, val deepPct: Int?, val remPct: Int?, val noteZh: String?)

    /**
     * Computes local 30-day tag sensitivity correlations using lightweight [DailyHealthSummary] rows.
     * Evaluates impact on HRV, Sleep Score, and Deep Sleep % with sample-size confidence labels.
     */
    fun computePersonalTagImpacts(
        summaries: List<DailyHealthSummary>,
        tags: List<MicroTag>
    ): List<PersonalTagImpact> {
        if (summaries.size < 5 || tags.isEmpty()) return emptyList()
        val byDate = summaries.associateBy { it.wakeDate }
        val impacts = mutableListOf<PersonalTagImpact>()

        for ((tagType, tagList) in tags.groupBy { it.tagType }) {
            val affectedDates = tagList.mapNotNull { t ->
                val d = runCatching { LocalDate.parse(t.date) }.getOrNull() ?: return@mapNotNull null
                val hour = t.eventTime?.substringBefore(":")?.toIntOrNull()
                if (hour != null && hour < 6) d.toString() else d.plusDays(1).toString()
            }.toSet()

            val tagged = affectedDates.mapNotNull { byDate[it] }
            val baseline = summaries.filter { it.wakeDate !in affectedDates }
            if (tagged.size < 2 || baseline.size < 3) continue

            val hrvDelta = diffAvg(tagged.mapNotNull { it.hrvOvernightAvgMs }, baseline.mapNotNull { it.hrvOvernightAvgMs })
            val scoreDelta = diffAvg(tagged.mapNotNull { it.sleepScore?.toDouble() }, baseline.mapNotNull { it.sleepScore?.toDouble() })
            val deepDelta = diffAvg(
                tagged.mapNotNull { r -> if (r.deepSleepMin != null && (r.sleepDurationMin ?: 0) > 60) r.deepSleepMin * 100.0 / r.sleepDurationMin!! else null },
                baseline.mapNotNull { r -> if (r.deepSleepMin != null && (r.sleepDurationMin ?: 0) > 60) r.deepSleepMin * 100.0 / r.sleepDurationMin!! else null }
            )
            if (hrvDelta == null && scoreDelta == null && deepDelta == null) continue

            val confidence = when {
                tagged.size >= 8 -> "高置信"
                tagged.size >= 4 -> "中等置信"
                else -> "初步观察"
            }
            val parts = buildList {
                hrvDelta?.let {
                    if (it <= -1.5) add(String.format("次日 HRV 低 %.1f ms", abs(it)))
                    else if (it >= 1.5) add(String.format("次日 HRV 升 %.1f ms", it))
                }
                scoreDelta?.let {
                    if (it <= -2.0) add(String.format("睡眠分低 %.0f 分", abs(it)))
                    else if (it >= 2.0) add(String.format("睡眠分高 %.0f 分", it))
                }
                deepDelta?.let {
                    if (it <= -2.5) add(String.format("深睡少 %.0f%%", abs(it)))
                    else if (it >= 2.5) add(String.format("深睡多 %.0f%%", it))
                }
            }.ifEmpty { listOf("核心指标基本持平") }

            impacts.add(
                PersonalTagImpact(
                    tagType = tagType, sampleCount = tagged.size, hrvDeltaMs = hrvDelta,
                    sleepScoreDelta = scoreDelta, deepSleepDeltaPct = deepDelta, confidenceZh = confidence,
                    summaryZh = "「${tagType.defaultLabelZh}」(${tagged.size}晚 · $confidence)：${parts.joinToString("，")}"
                )
            )
        }
        return impacts.sortedBy { it.hrvDeltaMs ?: 0.0 }
    }

    private fun diffAvg(a: List<Double>, b: List<Double>): Double? =
        if (a.size >= 2 && b.size >= 3) a.average() - b.average() else null

    fun computeBaseline(values: List<Double>): MetricBaseline {
        if (values.isEmpty()) return MetricBaseline()
        val sorted = values.sorted()
        val q1 = percentile(sorted, 25.0)
        val q3 = percentile(sorted, 75.0)
        return MetricBaseline(percentile(sorted, 50.0), (q3 - q1).coerceAtLeast(0.0), q1, q3, sorted.size)
    }

    internal fun percentile(sorted: List<Double>, p: Double): Double {
        require(sorted.isNotEmpty())
        if (sorted.size == 1) return sorted.first()
        val rank = (p / 100.0) * (sorted.size - 1)
        val lo = rank.toInt()
        val hi = (lo + 1).coerceAtMost(sorted.lastIndex)
        return sorted[lo] + (rank - lo) * (sorted[hi] - sorted[lo])
    }

    fun evaluateDeviation(value: Double?, baseline: MetricBaseline, higherIsBetter: Boolean, minMeaningfulDelta: Double): DeviationLevel {
        if (value == null || baseline.median == null || baseline.sampleCount < MIN_BASELINE_SAMPLES) return DeviationLevel.INSUFFICIENT_DATA
        val iqr = baseline.iqr ?: 0.0
        val mild = maxOf(0.75 * iqr, minMeaningfulDelta)
        val severe = maxOf(1.5 * iqr, minMeaningfulDelta * 2.0)
        val fav = if (higherIsBetter) (value - baseline.median) else (baseline.median - value)
        return when {
            fav >= mild -> DeviationLevel.ABOVE_NORMAL
            fav <= -severe -> DeviationLevel.SIGNIFICANTLY_DEGRADED
            fav <= -mild -> DeviationLevel.MILDLY_DEGRADED
            else -> DeviationLevel.NORMAL
        }
    }

    private fun countDegradedSignalsForRecord(r: DailyHealthRecord, hrv: MetricBaseline, rhr: MetricBaseline, stress: MetricBaseline, resp: MetricBaseline): Int {
        var c = 0
        if (evaluateDeviation(r.hrvOvernightAvgMs, hrv, true, 4.0).isDegraded()) c++
        if (evaluateDeviation(r.restingHeartRateBpm?.toDouble(), rhr, false, 2.0).isDegraded()) c++
        if (evaluateDeviation(r.overnightAvgStress ?: r.dailyAvgStress, stress, false, 3.5).isDegraded()) c++
        if (evaluateDeviation(r.respirationAvgBrpm, resp, false, 0.8).isDegraded()) c++
        return c
    }

    fun computeFirst3hBbSlopePerHour(record: DailyHealthRecord, prevDayRecord: DailyHealthRecord? = null): Double? {
        if (record.bbSleepStart != null && record.bbAfter3h != null) return (record.bbAfter3h - record.bbSleepStart) / 3.0
        val start = record.sleepStartEpochMs ?: return null
        val combined = buildList {
            if (prevDayRecord != null) addAll(prevDayRecord.bodyBatterySamples)
            addAll(record.bodyBatterySamples)
        }.distinctBy { it.epochMs }.sortedBy { it.epochMs }
        if (combined.size < 2) return null
        val vStart = TimelineMath.interpolateDouble(combined, start) ?: return null
        val v3h = TimelineMath.interpolateDouble(combined, start + 3 * 3600_000L) ?: return null
        return (v3h - vStart) / 3.0
    }

    private fun detectFalseHighScore(
        record: DailyHealthRecord,
        first3hSlope: Double?,
        personalSleepNeedMin: Int,
        daytimeLoad: DaytimeLoadStats?,
        hrShape: HrCurveShape,
        slopeThreshold: Double = FALSE_HIGH_SLOPE_THRESHOLD
    ): Pair<Boolean, String?> {
        val duration = record.sleepDurationMin ?: return false to null
        val durationLooksGood = duration >= (personalSleepNeedMin * 0.90).roundToInt() || duration >= 420
        val scoreLooksGood = (record.sleepScore ?: 0) >= 78
        if (!durationLooksGood && !scoreLooksGood) return false to null

        // Headroom guard: if bedtime Body Battery is already >= 78, hitting ceiling 100 is NOT sluggish charging!
        val hasChargeHeadroom = (record.bbSleepStart ?: 50) < 78
        val sluggishSlope = hasChargeHeadroom && first3hSlope != null && first3hSlope < slopeThreshold
        val highEarlyStress = (record.first3hAvgStress ?: 0.0) >= FALSE_HIGH_FIRST3H_STRESS_THRESHOLD
        val highOvernightStress = (record.overnightAvgStress ?: 0.0) >= FALSE_HIGH_OVERNIGHT_STRESS_THRESHOLD

        if (sluggishSlope || highEarlyStress || highOvernightStress) {
            val reasons = buildList {
                if (sluggishSlope) add(String.format("刚睡下前3小时电量充得太慢(%.1f点/h)", first3hSlope))
                if (highEarlyStress) add(String.format("前半夜身体还绷着劲(压力%.0f)", record.first3hAvgStress))
                else if (highOvernightStress) add(String.format("整晚压力偏高(%.0f)", record.overnightAvgStress))
                if (hrShape == HrCurveShape.DOWNWARD_SLOPE) add("夜间心率呈缓降型迟迟没落底")
                if (daytimeLoad?.hasLateHighIntensityWorkout == true) add("且睡前3h内有高强度运动")
            }
            return true to "睡的时间够长，但${reasons.joinToString("，")}，属于「睡够了但没回血」的假高分"
        }
        return false to null
    }

    fun computePersonalSleepNeed(baselineRecords: List<DailyHealthRecord>, hrvBaseline: MetricBaseline): Int {
        if (baselineRecords.size < 14 || hrvBaseline.median == null) return FALLBACK_SLEEP_NEED_MIN
        // Avoid chronic sleep-restriction lock-in: use 60th percentile of good-HRV nights with floor at 410 min
        val goodDurations = baselineRecords
            .filter { r ->
                val hrv = r.hrvOvernightAvgMs
                val dur = r.sleepDurationMin
                hrv != null && dur != null && dur in 330..660 && hrv >= hrvBaseline.median
            }
            .map { it.sleepDurationMin!!.toDouble() }
            .sorted()
        if (goodDurations.size < 5) return FALLBACK_SLEEP_NEED_MIN
        return percentile(goodDurations, 60.0).roundToInt().coerceIn(410, 540)
    }

    fun computeSocialJetlagMinutes(records: List<DailyHealthRecord>): Int? {
        val weekday = mutableListOf<Double>()
        val weekend = mutableListOf<Double>()
        for (r in records) {
            val s = r.sleepStartEpochMs ?: continue
            val e = r.sleepEndEpochMs ?: continue
            if (e <= s) continue
            val mid = noonCenteredMinutes(s + (e - s) / 2L)
            val dow = LocalDate.parse(r.wakeDate).dayOfWeek
            if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) weekend.add(mid) else weekday.add(mid)
        }
        if (weekday.size < 3 || weekend.size < 2) return null
        return abs(percentile(weekend.sorted(), 50.0) - percentile(weekday.sorted(), 50.0)).roundToInt()
    }

    fun computeAudioWatchCoupling(record: DailyHealthRecord, clips: List<SnoreClip>): AudioWatchCouplingStats {
        if (clips.isEmpty()) return AudioWatchCouplingStats()
        var awakeFiltered = 0; var partnerOrNoise = 0
        var first2hSec = 0; var first2hHeavy = 0
        var lateRemSec = 0; var lateRemHeavy = 0
        var generalSec = 0; var apneaCount = 0; var arousalCount = 0
        val resonances = mutableListOf<HighRiskResonanceEvent>()

        for (clip in clips) {
            val spk = clip.effectiveSpeaker
            if (spk == SpeakerLabel.PARTNER || spk == SpeakerLabel.ENVIRONMENT) { partnerOrNoise++; continue }
            if (clip.userSpeakerLabel != SpeakerLabel.SELF && clip.watchContext == WatchContext.AWAKE_LIKELY_OTHER) { awakeFiltered++; continue }
            if (!clip.isLikelySelfSleepEvent) continue

            val sound = clip.effectiveSoundType
            val isApnea = sound == SoundType.APNEA_PAUSE_GASP || (clip.apneaPauseSec ?: 0) >= 10
            val isHeavy = isApnea || sound == SoundType.HEAVY_IRREGULAR_SNORE || (clip.aiSeverity ?: 0) >= 4 || (sound == null && clip.peakDb >= -22f)
            if (isApnea) apneaCount++
            if (clip.watchContext == WatchContext.SLEEP_AROUSAL_TRANSITION) arousalCount++

            when (clip.watchContext) {
                WatchContext.SLEEP_FIRST_2H -> { first2hSec += clip.durationSec; if (isHeavy) first2hHeavy++ }
                WatchContext.SLEEP_LATE_REM, WatchContext.SLEEP_AROUSAL_TRANSITION -> { lateRemSec += clip.durationSec; if (isHeavy) lateRemHeavy++ }
                else -> generalSec += clip.durationSec
            }
            if (isHeavy) detectResonanceWithPhysiology(clip, record)?.let(resonances::add)
        }

        return AudioWatchCouplingStats(
            clips.size, awakeFiltered, partnerOrNoise, first2hSec, first2hHeavy,
            lateRemSec, lateRemHeavy, generalSec, apneaCount, arousalCount, resonances
        )
    }

    /** Asymmetric [-30s .. +120s] physiological window accounting for Garmin 2-min HR & circulation SpO2 lag. */
    private fun detectResonanceWithPhysiology(clip: SnoreClip, record: DailyHealthRecord): HighRiskResonanceEvent? {
        val winStart = clip.startEpochMs - 30_000L
        val winEnd = clip.endEpochMs + 120_000L

        var hrSpike: Int? = null
        if (record.heartRateSamples.isNotEmpty()) {
            val baseSamples = record.heartRateSamples
                .filter { it.epochMs in (clip.startEpochMs - 10 * 60_000L)..(clip.startEpochMs - 60_000L) }
                .map { it.value.toDouble() }.sorted()
            val baseHr = if (baseSamples.isNotEmpty()) percentile(baseSamples, 50.0) else record.overnightAvgHrBpm?.toDouble()
            val maxHr = record.heartRateSamples.filter { it.epochMs in winStart..winEnd }.maxOfOrNull { it.value }
            if (baseHr != null && maxHr != null) {
                val delta = (maxHr - baseHr).roundToInt()
                if (delta >= HR_SPIKE_DELTA_BPM) hrSpike = delta
            }
        }

        var spo2Drop: Double? = null; var spo2Min: Double? = null
        if (record.spo2Samples.isNotEmpty()) {
            val minVal = record.spo2Samples.filter { it.epochMs in winStart..winEnd }.minOfOrNull { it.value }
            val ref = record.spo2AvgPercent ?: 96.0
            if (minVal != null && (minVal < 90.0 || ref - minVal >= 3.0)) {
                spo2Drop = ref - minVal; spo2Min = minVal
            }
        }
        if (hrSpike == null && spo2Drop == null) return null
        val parts = buildList {
            hrSpike?.let { add("心率反跳+${it}bpm") }
            spo2Min?.let { add(String.format("血氧低至%.0f%%", it)) }
        }
        val st = clip.effectiveSoundType ?: SoundType.HEAVY_IRREGULAR_SNORE
        return HighRiskResonanceEvent(clip.id, clip.startEpochMs, st, hrSpike, spo2Drop, spo2Min, "${st.displayZh}叠加${parts.joinToString("、")}")
    }

    private fun determineRecoveryStatus(
        readinessScore: Int,
        hrvDev: DeviationLevel,
        rhrDev: DeviationLevel,
        stressDev: DeviationLevel,
        respDev: DeviationLevel,
        falseHighScore: Boolean,
        subjectiveDivergence: Boolean,
        subjectiveScore: Int?,
        sleepDebt7dMin: Int,
        multiSignalWarning: Boolean,
        radarLevel: SymptomRadarLevel,
        audioCoupling: AudioWatchCouplingStats,
        osaRisk: OsaRiskLevel,
        daytimeLoad: DaytimeLoadStats?,
        sleepDurationMin: Int?,
        sleepEffPct: Int?,
        personalSleepNeedMin: Int
    ): Pair<RecoveryStatus, String> {
        val severeCount = listOf(hrvDev, rhrDev, stressDev, respDev).count { it == DeviationLevel.SIGNIFICANTLY_DEGRADED }
        val mildOrSevereCount = listOf(hrvDev, rhrDev, stressDev, respDev).count { it.isDegraded() }
        val severeShortSleep = sleepDurationMin != null && sleepDurationMin < minOf(personalSleepNeedMin - 120, 330)
        val poorEfficiency = sleepEffPct != null && sleepEffPct < 75
        val heavyDrain = (daytimeLoad?.daytimeStrainScore ?: 0) >= 72

        return when {
            readinessScore < 48 || multiSignalWarning || radarLevel == SymptomRadarLevel.MAJOR ||
                severeCount >= 2 || osaRisk == OsaRiskLevel.HIGH ||
                (severeShortSleep && ((subjectiveScore ?: 3) <= 2 || hrvDev.isDegraded() || (sleepDurationMin ?: 400) < 300)) -> {
                val reason = when {
                    radarLevel == SymptomRadarLevel.MAJOR -> "身体雷达检出多项异常（皮温/呼吸/心率联动预警），需警惕受凉感冒或过度疲劳"
                    multiSignalWarning -> "连续两晚多项核心恢复指标持续走低"
                    osaRisk == OsaRiskLevel.HIGH -> "昨晚监测到明显呼吸停顿或重鼾伴心率/血氧波动"
                    severeCount >= 2 -> "HRV、心率或压力明显弱于你的个人基线"
                    else -> "昨晚严重缺觉，身体明显透支"
                }
                RecoveryStatus.RED to "恢复指数 $readinessScore/100：${reason}，今天取消高强度训练，优先休息回血。"
            }

            readinessScore < 68 || falseHighScore || subjectiveDivergence || severeCount == 1 ||
                radarLevel == SymptomRadarLevel.MINOR || sleepDebt7dMin >= 160 || mildOrSevereCount >= 2 ||
                severeShortSleep || poorEfficiency || (subjectiveScore != null && subjectiveScore <= 2) -> {
                val reason = when {
                    falseHighScore -> "昨晚虽睡够时长，但前半夜回血偏慢（假高分）"
                    subjectiveDivergence -> "手表分高但体感偏累，以身体感受为准"
                    radarLevel == SymptomRadarLevel.MINOR -> "身体有轻度应激/皮温上浮苗头"
                    severeShortSleep -> "昨晚睡眠时长明显不足"
                    sleepDebt7dMin >= 160 -> "近一周累计欠下 ${sleepDebt7dMin / 60}h${sleepDebt7dMin % 60}m 睡眠债"
                    heavyDrain -> "昨天白天消耗偏大（${daytimeLoad?.daytimeStrainScore}分），尚未完全回满血"
                    else -> "部分恢复指标略低于平时状态"
                }
                RecoveryStatus.YELLOW_RECOVER to "恢复指数 $readinessScore/100：${reason}，今天降低运动强度并提前上床补觉。"
            }

            readinessScore < 82 || mildOrSevereCount == 1 || sleepDebt7dMin >= 75 ||
                heavyDrain || audioCoupling.totalHeavyOrApneaCount >= 2 || (subjectiveScore == 3) -> {
                RecoveryStatus.YELLOW_MAINTAIN to "恢复指数 $readinessScore/100：整体平稳，正常上班与中低强度锻炼没问题，按时停茶/咖啡保住今晚深睡。"
            }

            else -> {
                RecoveryStatus.GREEN to "恢复指数 $readinessScore/100：昨晚睡得扎实、各项指标处于个人好状态区间，今天可以放手推进重点任务或训练。"
            }
        }
    }

    /** Dynamic bedtime-linked caffeine cutoff incorporating AI-calibrated personal caffeine clearance lead. */
    private fun suggestCaffeineCutoff(
        bedtimeStartMin: Int,
        status: RecoveryStatus,
        falseHighScore: Boolean,
        sleepDebt7dMin: Int,
        sleepLatencyMin: Int?,
        caffeineSensitivePersonal: Boolean,
        baseCaffeineLeadHours: Double = 9.0
    ): String {
        var hoursBeforeBed = baseCaffeineLeadHours.coerceIn(6.5, 12.0)
        if (status == RecoveryStatus.RED) hoursBeforeBed += 1.5
        else if (status == RecoveryStatus.YELLOW_RECOVER || falseHighScore || sleepDebt7dMin >= 150 || (sleepLatencyMin ?: 0) >= 25) {
            hoursBeforeBed += 1.0
        }
        if (caffeineSensitivePersonal) hoursBeforeBed += 0.5
        hoursBeforeBed = hoursBeforeBed.coerceIn(6.5, 12.5)
        val rawCutoff = ((bedtimeStartMin - (hoursBeforeBed * 60).roundToInt()) + 1440) % 1440
        val rounded = ((rawCutoff + 7) / 15) * 15
        val clamped = rounded.coerceIn(10 * 60, 16 * 60 + 30)
        val suffix = if (status == RecoveryStatus.RED) " 前（建议停咖）" else " 前"
        return "${formatMinutes(clamped)}$suffix"
    }

    /** Circadian-safe bedtime planner: respects tomorrow's weekday/weekend anchor & caps shift <= 25 min. */
    private fun suggestBedtimeWindow(
        targetDate: LocalDate,
        allRecords: List<DailyHealthRecord>,
        personalSleepNeedMin: Int,
        sleepDebt7dMin: Int,
        recoveryStatus: RecoveryStatus,
        daytimeLoad: DaytimeLoadStats?
    ): Pair<String, Int> {
        val tomorrowIsWeekend = targetDate.plusDays(1).dayOfWeek.let { it == DayOfWeek.SATURDAY || it == DayOfWeek.SUNDAY }
        val recent = allRecords.takeLast(14)
        val matchingWakes = recent.filter { r ->
            val dow = LocalDate.parse(r.wakeDate).dayOfWeek
            (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) == tomorrowIsWeekend
        }.ifEmpty { recent }

        val wakeNoonList = matchingWakes.mapNotNull { it.sleepEndEpochMs?.let(::noonCenteredMinutes) }.sorted()
        val typicalWakeClock = if (wakeNoonList.isNotEmpty()) {
            (percentile(wakeNoonList, 50.0).roundToInt() + 720) % 1440
        } else if (tomorrowIsWeekend) 8 * 60 else 7 * 60 + 15

        val extraRecoveryMin = when {
            recoveryStatus == RecoveryStatus.RED -> 25
            recoveryStatus == RecoveryStatus.YELLOW_RECOVER || sleepDebt7dMin >= 120 || (daytimeLoad?.daytimeStrainScore ?: 0) >= 72 -> 20
            else -> 0
        }
        val targetDuration = (personalSleepNeedMin + extraRecoveryMin).coerceAtMost(530)
        var idealBedMin = ((typicalWakeClock - targetDuration - 15) + 1440) % 1440

        // Clamp against habitual bedtime (DLMO) by max 25 min earlier so we don't trigger sleep-onset insomnia
        val habitualOnsets = recent.mapNotNull { it.sleepStartEpochMs?.let(::noonCenteredMinutes) }.sorted()
        if (habitualOnsets.size >= 4) {
            val medOnsetClock = (percentile(habitualOnsets, 50.0).roundToInt() + 720) % 1440
            val diff = circularDeltaMin(idealBedMin, medOnsetClock)
            if (diff < -25) idealBedMin = (medOnsetClock - 25 + 1440) % 1440
        }
        // Round to neat 5-min step
        idealBedMin = (((idealBedMin + 2) / 5) * 5) % 1440
        val endMin = (idealBedMin + 30) % 1440
        return "${formatMinutes(idealBedMin)} - ${formatMinutes(endMin)}" to idealBedMin
    }

    private fun buildPrescriptiveStrainTarget(status: RecoveryStatus, readiness: Int, load: DaytimeLoadStats?): String = when (status) {
        RecoveryStatus.GREEN -> "今日目标负荷 55–80 分（可安排有氧/力量训练 45–60 分钟，睡前 3h 前结束）"
        RecoveryStatus.YELLOW_MAINTAIN -> "今日目标负荷 35–55 分（快走、Zone 2 慢跑或轻松训练 30–45 分钟）"
        RecoveryStatus.YELLOW_RECOVER -> "今日目标负荷 15–35 分（轻松散步 20–30 分钟或拉伸，避免力竭）"
        RecoveryStatus.RED -> "今日目标负荷 <20 分（暂停高强度训练，以散步、补水与早睡修复为主）"
    }

    private fun noonCenteredMinutes(epochMs: Long): Double {
        val lt = Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalTime()
        return (((lt.hour * 60 + lt.minute) - 720 + 1440) % 1440).toDouble()
    }

    private fun stdDev(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        return sqrt(values.map { (it - mean) * (it - mean) }.average())
    }

    private fun circularDeltaMin(a: Int, b: Int): Int {
        var d = a - b
        while (d > 720) d -= 1440
        while (d < -720) d += 1440
        return d
    }

    private fun formatMinutes(totalMin: Int): String {
        val norm = ((totalMin % 1440) + 1440) % 1440
        return String.format("%02d:%02d", norm / 60, norm % 60)
    }

    private fun DeviationLevel.isDegraded(): Boolean =
        this == DeviationLevel.MILDLY_DEGRADED || this == DeviationLevel.SIGNIFICANTLY_DEGRADED

    companion object {
        private const val MIN_BASELINE_SAMPLES = 3
        private const val FALLBACK_SLEEP_NEED_MIN = 450
        private const val SOCIAL_JETLAG_WARN_MIN = 60
        private const val FALSE_HIGH_SLOPE_THRESHOLD = 4.0
        private const val FALSE_HIGH_FIRST3H_STRESS_THRESHOLD = 28.0
        private const val FALSE_HIGH_OVERNIGHT_STRESS_THRESHOLD = 25.0
        private const val HR_SPIKE_DELTA_BPM = 10

        /** Single source of truth for deterministic coach prescriptions (incorporates AI-calibrated personal tips). */
        fun buildCoachPrescriptions(
            analysis: DailyAnalysisResult,
            calibration: PersonalCalibrationProfile = PersonalCalibrationProfile()
        ): List<ActionPrescription> {
            val tonightTip = buildTonightHowToSleepTip(analysis, calibration)
            val workoutAction = analysis.v2.prescriptiveStrainTargetZh.ifBlank {
                when (analysis.recoveryStatus) {
                    RecoveryStatus.GREEN -> "今天精力在线，可正常跑步或力量训练，睡前 ${calibration.lateWorkoutCutoffHours} 小时前结束。"
                    RecoveryStatus.YELLOW_MAINTAIN -> "今天适合快走、慢跑或轻松训练 30–45 分钟，别拼力竭。"
                    RecoveryStatus.YELLOW_RECOVER -> "今天改成轻松散步 20–30 分钟或拉伸，给晚上留足回血余量。"
                    RecoveryStatus.RED -> "今天停掉剧烈运动，只做轻度走路和肩颈拉伸，专心把身体电量充回来。"
                }
            }
            return listOf(
                ActionPrescription(
                    category = "CAFFEINE_CUTOFF",
                    title = "几点别喝茶和咖啡了",
                    action = "今天 ${analysis.recommendedCaffeineCutoff} 喝完最后一口茶、咖啡或奶茶，之后改喝温水。",
                    rationale = if (calibration.isCustomized) "已结合 AI 校准的个人咖啡因代谢窗（约睡前 ${calibration.caffeineLeadHours}h）动态推算。"
                    else "按你今晚建议入睡点动态反推咖啡因清除窗，避免拖慢前半夜深睡。"
                ),
                ActionPrescription(
                    category = "WORKOUT_CAP",
                    title = "今日活动与饮食配合",
                    action = workoutAction,
                    rationale = "恢复指数 ${analysis.v2.readinessScore}/100（${analysis.recoveryStatus.displayZh}），已结合昨日走路/工作/运动消耗。"
                ),
                ActionPrescription(
                    category = "TONIGHT_SLEEP_ACTION",
                    title = "今晚几点睡 & 怎么睡",
                    action = tonightTip,
                    rationale = analysis.v2.melatoninWindowLabel?.let { "你的褪黑素黄金窗约在 $it，顺着生物钟入睡最省力。" }
                        ?: "佳明睡眠教练会在到点前提醒你放手机、准点提醒你该睡觉啦。"
                )
            )
        }

        fun buildTonightHowToSleepTip(
            analysis: DailyAnalysisResult,
            calibration: PersonalCalibrationProfile = PersonalCalibrationProfile()
        ): String {
            val baseTip = when {
                analysis.v2.symptomRadarLevel == SymptomRadarLevel.MAJOR ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。身体雷达有明显预警，今晚早睡、多喝温水保暖，必要时量体温。"
                analysis.daytimeLoad?.hasLateHighIntensityWorkout == true ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。昨晚运动太晚让心率降得慢，今晚把锻炼提前到睡前 ${calibration.lateWorkoutCutoffHours} 小时前，睡前洗温水澡降温。"
                analysis.v2.osaRiskLevel != OsaRiskLevel.LOW || analysis.audioCoupling.lateRemHeavyCount >= 1 ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。后半夜鼾声/呼吸负荷偏重，尽量改侧睡、把枕头调低 1–2 厘米并保持卧室湿润。"
                analysis.falseHighScore || analysis.v2.hrCurveShape == HrCurveShape.DOWNWARD_SLOPE ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。昨晚前半夜没怎么回血，睡前 3 小时别吃撑、少沾酒，让心跳和肠胃早点静下来。"
                analysis.sleepDebt7dMin >= 120 ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。近期欠了约 ${analysis.sleepDebt7dMin / 60}h${analysis.sleepDebt7dMin % 60}m 睡眠债，提前 30 分钟放手机渐进补觉。"
                !calibration.learnedSleepTip.isNullOrBlank() ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。${calibration.learnedSleepTip}"
                else ->
                    "今晚建议 ${analysis.recommendedBedtimeWindow} 睡觉。提前 30 分钟放下手机、调暗灯光，保持卧室微凉安静自然入睡。"
            }
            return baseTip
        }
    }
}
