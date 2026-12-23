package com.sleeppulse.app.data.backup

import com.sleeppulse.app.data.prefs.AppUserSettings
import com.sleeppulse.app.domain.model.ActivityRecord
import com.sleeppulse.app.domain.model.AdvisorChatMessage
import com.sleeppulse.app.domain.model.AdvisorDailyReport
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import kotlinx.serialization.Serializable

/**
 * Standard self-contained SleepPulse backup envelope (Schema v1).
 * Compatible with direct `.json` export or `.zip` bundle (data.json + settings.json)
 * and WeChat file transfer migration.
 */
@Serializable
data class SleepPulseBackupBundle(
    val schemaVersion: Int = 1,
    val appName: String = "Sleepwell",
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val settings: AppUserSettings? = null,
    val dailyHealthRecords: List<DailyHealthRecord> = emptyList(),
    val activities: List<ActivityRecord> = emptyList(),
    val audioClips: List<SnoreClip> = emptyList(),
    val microTags: List<MicroTag> = emptyList(),
    val subjectiveCheckIns: List<SubjectiveCheckIn> = emptyList(),
    val dailyAnalyses: List<DailyAnalysisResult> = emptyList(),
    val advisorReports: List<AdvisorDailyReport> = emptyList(),
    val advisorChatMessages: List<AdvisorChatMessage> = emptyList()
)

data class BackupImportSummary(
    val healthRecordsCount: Int,
    val activitiesCount: Int,
    val audioClipsCount: Int,
    val microTagsCount: Int,
    val reportsCount: Int,
    val settingsRestored: Boolean
)
