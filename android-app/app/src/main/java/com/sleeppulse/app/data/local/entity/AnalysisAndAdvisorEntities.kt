package com.sleeppulse.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sleeppulse.app.domain.model.ActionPrescription
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.AudioWatchCouplingStats
import com.sleeppulse.app.domain.model.ConfirmationQuestion
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DaytimeLoadStats
import com.sleeppulse.app.domain.model.DeviationLevel
import com.sleeppulse.app.domain.model.MetricBaseline
import com.sleeppulse.app.domain.model.RawApiDebugSnapshot
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.V2HealthMetrics
import com.sleeppulse.app.domain.model.WeeklyHealthReport
import kotlinx.serialization.encodeToString

@Entity(
    tableName = "daily_analysis_results",
    indices = [Index(value = ["recoveryStatus"], name = "idx_analysis_recovery_status")]
)
data class DailyAnalysisEntity(
    @PrimaryKey val wakeDate: String,
    val baselineWindowDays: Int,
    val hrvBaselineJson: String,
    val hrvDeviation: String,
    val rhrBaselineJson: String,
    val rhrDeviation: String,
    val stressBaselineJson: String,
    val stressDeviation: String,
    val respirationBaselineJson: String,
    val respirationDeviation: String,
    val first3hBbSlopePerHour: Double?,
    val falseHighScore: Boolean,
    val falseHighScoreReason: String?,
    val subjectiveObjectiveDivergence: Boolean,
    val sleepEfficiencyPercent: Int? = null,
    val deepSleepPercent: Int? = null,
    val remSleepPercent: Int? = null,
    val architectureNoteZh: String? = null,
    val daytimeLoadJson: String? = null,
    val personalSleepNeedMin: Int,
    val sleepDebt7dMin: Int,
    val socialJetlagMin: Int?,
    val socialJetlagWarning: Boolean,
    val multiSignalWarning: Boolean,
    val degradedSignalCount: Int,
    val degradedSignalsJson: String,
    val audioCouplingJson: String,
    val recoveryStatus: String,
    val recoverySummary: String,
    val recommendedCaffeineCutoff: String,
    val recommendedBedtimeWindow: String,
    val v2MetricsJson: String? = null,
    val computedAtEpochMs: Long
) {
    fun toDomain(): DailyAnalysisResult = DailyAnalysisResult(
        wakeDate = wakeDate, baselineWindowDays = baselineWindowDays,
        hrvBaseline = decodeOrDefault(hrvBaselineJson, MetricBaseline()),
        hrvDeviation = parseDev(hrvDeviation),
        rhrBaseline = decodeOrDefault(rhrBaselineJson, MetricBaseline()),
        rhrDeviation = parseDev(rhrDeviation),
        stressBaseline = decodeOrDefault(stressBaselineJson, MetricBaseline()),
        stressDeviation = parseDev(stressDeviation),
        respirationBaseline = decodeOrDefault(respirationBaselineJson, MetricBaseline()),
        respirationDeviation = parseDev(respirationDeviation),
        first3hBbSlopePerHour = first3hBbSlopePerHour, falseHighScore = falseHighScore,
        falseHighScoreReason = falseHighScoreReason,
        subjectiveObjectiveDivergence = subjectiveObjectiveDivergence,
        sleepEfficiencyPercent = sleepEfficiencyPercent, deepSleepPercent = deepSleepPercent,
        remSleepPercent = remSleepPercent, architectureNoteZh = architectureNoteZh,
        daytimeLoad = daytimeLoadJson?.let { decodeOrDefault<DaytimeLoadStats?>(it, null) },
        personalSleepNeedMin = personalSleepNeedMin, sleepDebt7dMin = sleepDebt7dMin,
        socialJetlagMin = socialJetlagMin, socialJetlagWarning = socialJetlagWarning,
        multiSignalWarning = multiSignalWarning, degradedSignalCount = degradedSignalCount,
        degradedSignals = decodeOrDefault(degradedSignalsJson, emptyList()),
        audioCoupling = decodeOrDefault(audioCouplingJson, AudioWatchCouplingStats()),
        recoveryStatus = runCatching { RecoveryStatus.valueOf(recoveryStatus) }.getOrDefault(RecoveryStatus.YELLOW_MAINTAIN),
        recoverySummary = recoverySummary,
        recommendedCaffeineCutoff = recommendedCaffeineCutoff,
        recommendedBedtimeWindow = recommendedBedtimeWindow,
        v2 = decodeOrDefault(v2MetricsJson, V2HealthMetrics()),
        computedAtEpochMs = computedAtEpochMs
    )

    companion object {
        private fun parseDev(s: String) =
            runCatching { DeviationLevel.valueOf(s) }.getOrDefault(DeviationLevel.INSUFFICIENT_DATA)

        fun fromDomain(r: DailyAnalysisResult): DailyAnalysisEntity = DailyAnalysisEntity(
            wakeDate = r.wakeDate, baselineWindowDays = r.baselineWindowDays,
            hrvBaselineJson = roomJson.encodeToString(r.hrvBaseline), hrvDeviation = r.hrvDeviation.name,
            rhrBaselineJson = roomJson.encodeToString(r.rhrBaseline), rhrDeviation = r.rhrDeviation.name,
            stressBaselineJson = roomJson.encodeToString(r.stressBaseline), stressDeviation = r.stressDeviation.name,
            respirationBaselineJson = roomJson.encodeToString(r.respirationBaseline), respirationDeviation = r.respirationDeviation.name,
            first3hBbSlopePerHour = r.first3hBbSlopePerHour, falseHighScore = r.falseHighScore,
            falseHighScoreReason = r.falseHighScoreReason,
            subjectiveObjectiveDivergence = r.subjectiveObjectiveDivergence,
            sleepEfficiencyPercent = r.sleepEfficiencyPercent, deepSleepPercent = r.deepSleepPercent,
            remSleepPercent = r.remSleepPercent, architectureNoteZh = r.architectureNoteZh,
            daytimeLoadJson = r.daytimeLoad?.let { roomJson.encodeToString(it) },
            personalSleepNeedMin = r.personalSleepNeedMin, sleepDebt7dMin = r.sleepDebt7dMin,
            socialJetlagMin = r.socialJetlagMin, socialJetlagWarning = r.socialJetlagWarning,
            multiSignalWarning = r.multiSignalWarning, degradedSignalCount = r.degradedSignalCount,
            degradedSignalsJson = roomJson.encodeToString(r.degradedSignals),
            audioCouplingJson = roomJson.encodeToString(r.audioCoupling),
            recoveryStatus = r.recoveryStatus.name, recoverySummary = r.recoverySummary,
            recommendedCaffeineCutoff = r.recommendedCaffeineCutoff,
            recommendedBedtimeWindow = r.recommendedBedtimeWindow,
            v2MetricsJson = roomJson.encodeToString(r.v2),
            computedAtEpochMs = r.computedAtEpochMs
        )
    }
}

@Entity(tableName = "advisor_reports")
data class AdvisorReportEntity(
    @PrimaryKey val wakeDate: String,
    val headline: String,
    val rootCauseAnalysis: String,
    val prescriptionsJson: String,
    val confirmationQuestionJson: String?,
    val answeredOptionLabel: String?,
    val medicalSafetyNotice: String?,
    val modelUsed: String,
    val evidenceBundleJson: String,
    val createdAtEpochMs: Long
) {
    fun toDomain(): AdvisorDailyReport = AdvisorDailyReport(
        wakeDate, headline, rootCauseAnalysis,
        decodeOrDefault(prescriptionsJson, emptyList<ActionPrescription>()),
        confirmationQuestionJson?.let { decodeOrDefault<ConfirmationQuestion?>(it, null) },
        answeredOptionLabel, medicalSafetyNotice, modelUsed, evidenceBundleJson, createdAtEpochMs
    )

    companion object {
        fun fromDomain(r: AdvisorDailyReport): AdvisorReportEntity = AdvisorReportEntity(
            r.wakeDate, r.headline, r.rootCauseAnalysis,
            roomJson.encodeToString(r.actionPrescriptions),
            r.singleConfirmationQuestion?.let { roomJson.encodeToString(it) },
            r.answeredOptionLabel, r.medicalSafetyNotice, r.modelUsed, r.evidenceBundleJson, r.createdAtEpochMs
        )
    }
}

@Entity(tableName = "weekly_reports")
data class WeeklyReportEntity(
    @PrimaryKey val weekEndDate: String,
    val title: String,
    val summaryMarkdown: String,
    val nextWeekGoal: String,
    val modelUsed: String,
    val createdAtEpochMs: Long
) {
    fun toDomain(): WeeklyHealthReport = WeeklyHealthReport(
        weekEndDate, title, summaryMarkdown, nextWeekGoal, modelUsed, createdAtEpochMs
    )

    companion object {
        fun fromDomain(r: WeeklyHealthReport): WeeklyReportEntity = WeeklyReportEntity(
            r.weekEndDate, r.title, r.summaryMarkdown, r.nextWeekGoal, r.modelUsed, r.createdAtEpochMs
        )
    }
}

@Entity(
    tableName = "advisor_chat_messages",
    indices = [Index(value = ["wakeDate", "createdAtEpochMs"], name = "idx_chat_wake_date_created")]
)
data class AdvisorChatEntity(
    @PrimaryKey val id: String,
    val wakeDate: String,
    val role: String,
    val content: String,
    val createdAtEpochMs: Long
) {
    fun toDomain(): AdvisorChatMessage = AdvisorChatMessage(id, wakeDate, role, content, createdAtEpochMs)
    companion object {
        fun fromDomain(m: AdvisorChatMessage) = AdvisorChatEntity(m.id, m.wakeDate, m.role, m.content, m.createdAtEpochMs)
    }
}

@Entity(
    tableName = "raw_sync_logs",
    indices = [Index(value = ["fetchedAtEpochMs"], name = "idx_raw_logs_fetched_at")]
)
data class RawSyncLogEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val endpoint: String,
    val targetDate: String,
    val httpStatus: Int,
    val payloadJson: String,
    val errorMessage: String?,
    val fetchedAtEpochMs: Long
) {
    fun toDomain(): RawApiDebugSnapshot = RawApiDebugSnapshot(
        id, sourceId, endpoint, targetDate, httpStatus, payloadJson, errorMessage, fetchedAtEpochMs
    )
    companion object {
        fun fromDomain(s: RawApiDebugSnapshot) = RawSyncLogEntity(
            s.id, s.sourceId, s.endpoint, s.targetDate, s.httpStatus, s.payloadJson, s.errorMessage, s.fetchedAtEpochMs
        )
    }
}
