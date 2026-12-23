package com.sleeppulse.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class DeviationLevel(val displayZh: String) {
    ABOVE_NORMAL("优于基线"),
    NORMAL("正常区间"),
    MILDLY_DEGRADED("轻度偏离"),
    SIGNIFICANTLY_DEGRADED("显著劣化"),
    INSUFFICIENT_DATA("数据不足")
}

@Serializable
enum class RecoveryStatus(
    val displayZh: String,
    val actionTagZh: String,
    val shortGuideZh: String
) {
    GREEN("推进", "状态良好 · 可推进", "恢复充分，可按计划推进高价值脑力或中高强度训练"),
    YELLOW_MAINTAIN("维持", "温和维持 · 控节律", "存在轻度消耗或偏离，保持常规节奏并注意停茶/咖啡点"),
    YELLOW_RECOVER("回收", "主动回收 · 降负荷", "修复质量不足或出现主客观背离，今日降强度并早睡补觉"),
    RED("止损", "低耗止损 · 优先修复", "多信号共振劣化或重度呼吸负荷，今日避免高强度训练并尽快排查诱因")
}

/** Oura-inspired nocturnal heart rate trajectory shape. */
@Serializable
enum class HrCurveShape(val displayZh: String, val tipZh: String) {
    HAMMOCK("吊床型（理想）", "前半夜心率平稳落到谷底，后半夜缓升迎晨起，恢复最扎实。"),
    DOWNWARD_SLOPE("缓降型（晚消化）", "入睡后心率迟迟降不下来，常见于晚餐过晚/吃撑、饮酒或晚间运动。"),
    LATE_NADIR("谷底偏晚", "后半夜临近起床才降到最低心率，前半夜自主神经仍在加班。"),
    FLAT_ELEVATED("高位拉平", "整晚心率下降幅度偏小，身体可能处于持续应激、缺觉或轻度感染前兆。"),
    UNKNOWN("样本不足", "需同步夜间逐段心率曲线后生成。")
}

/** Early illness / systemic strain radar inspired by Oura Symptom Radar. */
@Serializable
enum class SymptomRadarLevel(val displayZh: String) {
    NONE("平稳"),
    MINOR("轻度异动"),
    MAJOR("明显预警")
}

/** Multimodal acoustic + SpO2 + HR + arousal OSA attention tier (non-diagnostic screening). */
@Serializable
enum class OsaRiskLevel(val displayZh: String) {
    LOW("低风险"),
    MODERATE("中度关注"),
    HIGH("高度关注")
}

@Serializable
data class MetricBaseline(
    val median: Double? = null,
    val iqr: Double? = null,
    val q1: Double? = null,
    val q3: Double? = null,
    val sampleCount: Int = 0
)

@Serializable
data class HighRiskResonanceEvent(
    val clipId: String,
    val eventEpochMs: Long,
    val soundType: SoundType,
    val hrSpikeBpm: Int? = null,
    val spo2DropPercent: Double? = null,
    val spo2MinPercent: Double? = null,
    val summaryZh: String
)

@Serializable
data class AudioWatchCouplingStats(
    val totalClipsTonight: Int = 0,
    val awakeFilteredClips: Int = 0,
    val partnerOrNoiseClips: Int = 0,
    val first2hSelfSnoreSec: Int = 0,
    val first2hHeavyCount: Int = 0,
    val lateRemSelfSnoreSec: Int = 0,
    val lateRemHeavyCount: Int = 0,
    val generalSleepSelfSnoreSec: Int = 0,
    val apneaEventCount: Int = 0,
    val snoreArousalCount: Int = 0,
    val highRiskResonanceEvents: List<HighRiskResonanceEvent> = emptyList()
) {
    val totalSelfSnoreSec: Int get() = first2hSelfSnoreSec + lateRemSelfSnoreSec + generalSleepSelfSnoreSec
    val totalHeavyOrApneaCount: Int get() = first2hHeavyCount + lateRemHeavyCount + apneaEventCount
}

@Serializable
data class DaytimeLoadStats(
    val sourceDate: String,
    val steps: Int? = null,
    val floorsAscended: Int? = null,
    val activeCalories: Int? = null,
    val intensityMinutes: Int? = null,
    val bodyBatteryDrained: Int? = null,
    val dailyAvgStress: Double? = null,
    val daytimeHrFluctuationBpm: Int? = null,
    val workoutCount: Int = 0,
    val workoutDurationMin: Int = 0,
    val totalTrainingLoad: Double = 0.0,
    val hasLateHighIntensityWorkout: Boolean = false,
    val daytimeStrainScore: Int = 0,
    val acwrRatio: Double? = null,
    val strainLevelZh: String = "常规消耗",
    val summaryZh: String = ""
)

@Serializable
data class PersonalTagImpact(
    val tagType: StandardTagType,
    val sampleCount: Int,
    val hrvDeltaMs: Double? = null,
    val sleepScoreDelta: Double? = null,
    val deepSleepDeltaPct: Double? = null,
    val confidenceZh: String = "初步观察",
    val summaryZh: String
)

/**
 * Extended V2.0 health science metrics stored as a single compact JSON column (`v2MetricsJson`)
 * inside `daily_analysis_results` for clean schema evolution.
 */
@Serializable
data class V2HealthMetrics(
    val readinessScore: Int = 72,
    val hrv7dLnAvg: Double? = null,
    val hrv30dLnMean: Double? = null,
    val hrvTrendZh: String? = null,
    val hrCurveShape: HrCurveShape = HrCurveShape.UNKNOWN,
    val hrNadirOffsetMin: Int? = null,
    val hrDipPercent: Double? = null,
    val hrvFirstHalfMs: Double? = null,
    val hrvSecondHalfMs: Double? = null,
    val odi3PerHour: Double? = null,
    val spo2Below90Min: Int? = null,
    val sleepRegularityIndex: Int? = null,
    val chronotypeZh: String? = null,
    val melatoninWindowLabel: String? = null,
    val afternoonDipLabel: String? = null,
    val symptomRadarLevel: SymptomRadarLevel = SymptomRadarLevel.NONE,
    val symptomRadarReasons: List<String> = emptyList(),
    val snoreScore: Int = 0,
    val snoreIndexPerHour: Double = 0.0,
    val osaRiskLevel: OsaRiskLevel = OsaRiskLevel.LOW,
    val osaRiskSummaryZh: String? = null,
    val prescriptiveStrainTargetZh: String = "",
    val sleepFragmentationCount: Int? = null
)

@Serializable
data class DailyAnalysisResult(
    val wakeDate: String,
    val baselineWindowDays: Int,
    val hrvBaseline: MetricBaseline,
    val hrvDeviation: DeviationLevel,
    val rhrBaseline: MetricBaseline,
    val rhrDeviation: DeviationLevel,
    val stressBaseline: MetricBaseline,
    val stressDeviation: DeviationLevel,
    val respirationBaseline: MetricBaseline,
    val respirationDeviation: DeviationLevel,
    val first3hBbSlopePerHour: Double? = null,
    val falseHighScore: Boolean = false,
    val falseHighScoreReason: String? = null,
    val subjectiveObjectiveDivergence: Boolean = false,
    val sleepEfficiencyPercent: Int? = null,
    val deepSleepPercent: Int? = null,
    val remSleepPercent: Int? = null,
    val architectureNoteZh: String? = null,
    val daytimeLoad: DaytimeLoadStats? = null,
    val personalSleepNeedMin: Int = 450,
    val sleepDebt7dMin: Int = 0,
    val socialJetlagMin: Int? = null,
    val socialJetlagWarning: Boolean = false,
    val multiSignalWarning: Boolean = false,
    val degradedSignalCount: Int = 0,
    val degradedSignals: List<String> = emptyList(),
    val audioCoupling: AudioWatchCouplingStats = AudioWatchCouplingStats(),
    val recoveryStatus: RecoveryStatus = RecoveryStatus.YELLOW_MAINTAIN,
    val recoverySummary: String = "",
    val recommendedCaffeineCutoff: String = "14:00 前",
    val recommendedBedtimeWindow: String = "22:45 - 23:15",
    val v2: V2HealthMetrics = V2HealthMetrics(),
    val computedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * AI-to-Local Closed-Loop Personal Calibration Profile.
 * Allows any configured AI backend (Gemini/DeepSeek/Qwen/MiniMax/OpenAI) to audit 7-30 days of
 * watch biometrics + user subjective check-ins + lifestyle tags and feed back SAFE, BOUNDED
 * parameter adjustments into the offline DeterministicAnalysisEngine.
 */
@Serializable
data class PersonalCalibrationProfile(
    val sleepNeedAdjustMin: Int = 0,
    val caffeineLeadHours: Double = 9.0,
    val bbSlopeFalseHighThreshold: Double = 4.0,
    val lateWorkoutCutoffHours: Double = 3.0,
    val hrvWeightMultiplier: Double = 1.0,
    val sleepDurationWeightMultiplier: Double = 1.0,
    val personalSensitivities: List<String> = emptyList(),
    val learnedSleepTip: String? = null,
    val rationaleZh: String = "",
    val calibratedAtDate: String? = null,
    val calibratedByModel: String? = null,
    val sampleDaysUsed: Int = 0
) {
    val isCustomized: Boolean
        get() = calibratedAtDate != null && (
            sleepNeedAdjustMin != 0 ||
                kotlin.math.abs(caffeineLeadHours - 9.0) >= 0.25 ||
                kotlin.math.abs(bbSlopeFalseHighThreshold - 4.0) >= 0.15 ||
                kotlin.math.abs(lateWorkoutCutoffHours - 3.0) >= 0.25 ||
                kotlin.math.abs(hrvWeightMultiplier - 1.0) >= 0.05 ||
                kotlin.math.abs(sleepDurationWeightMultiplier - 1.0) >= 0.05 ||
                personalSensitivities.isNotEmpty() ||
                !learnedSleepTip.isNullOrBlank()
            )

    /** Hard physiological guardrails so an LLM hallucination can NEVER break local math. */
    fun sanitized(): PersonalCalibrationProfile = copy(
        sleepNeedAdjustMin = sleepNeedAdjustMin.coerceIn(-45, 45),
        caffeineLeadHours = ((caffeineLeadHours.coerceIn(6.5, 12.0) * 2.0).toInt() / 2.0),
        bbSlopeFalseHighThreshold = ((bbSlopeFalseHighThreshold.coerceIn(2.8, 5.5) * 10.0).toInt() / 10.0),
        lateWorkoutCutoffHours = ((lateWorkoutCutoffHours.coerceIn(2.0, 4.5) * 2.0).toInt() / 2.0),
        hrvWeightMultiplier = ((hrvWeightMultiplier.coerceIn(0.7, 1.4) * 100.0).toInt() / 100.0),
        sleepDurationWeightMultiplier = ((sleepDurationWeightMultiplier.coerceIn(0.7, 1.4) * 100.0).toInt() / 100.0),
        personalSensitivities = personalSensitivities.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(4),
        learnedSleepTip = learnedSleepTip?.trim()?.take(90)?.takeIf { it.isNotBlank() },
        rationaleZh = rationaleZh.trim().take(260)
    )
}

