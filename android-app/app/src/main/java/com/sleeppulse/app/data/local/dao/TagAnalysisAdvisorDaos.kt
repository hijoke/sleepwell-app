package com.sleeppulse.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sleeppulse.app.data.local.entity.AdvisorChatEntity
import com.sleeppulse.app.data.local.entity.AdvisorReportEntity
import com.sleeppulse.app.data.local.entity.DailyAnalysisEntity
import com.sleeppulse.app.data.local.entity.MicroTagEntity
import com.sleeppulse.app.data.local.entity.RawSyncLogEntity
import com.sleeppulse.app.data.local.entity.SubjectiveCheckInEntity
import com.sleeppulse.app.data.local.entity.WeeklyReportEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MicroTagDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTag(tag: MicroTagEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTags(tags: List<MicroTagEntity>)

    @Query("SELECT * FROM micro_tags ORDER BY eventEpochMs DESC LIMIT :limit")
    fun observeRecentTags(limit: Int = 100): Flow<List<MicroTagEntity>>

    @Query("SELECT * FROM micro_tags WHERE eventEpochMs >= :sinceEpochMs ORDER BY eventEpochMs DESC")
    suspend fun getTagsSince(sinceEpochMs: Long): List<MicroTagEntity>

    @Query("SELECT * FROM micro_tags WHERE date BETWEEN :fromDate AND :toDate ORDER BY eventEpochMs ASC")
    suspend fun getTagsInDateRange(fromDate: String, toDate: String): List<MicroTagEntity>

    @Query("SELECT * FROM micro_tags ORDER BY eventEpochMs ASC")
    suspend fun getAllTags(): List<MicroTagEntity>

    @Query("DELETE FROM micro_tags WHERE id = :id")
    suspend fun deleteTag(id: String)

    @Query("DELETE FROM micro_tags")
    suspend fun clearAllTags()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCheckIn(checkIn: SubjectiveCheckInEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCheckIns(checkIns: List<SubjectiveCheckInEntity>)

    @Query("SELECT * FROM subjective_checkins WHERE wakeDate = :wakeDate LIMIT 1")
    fun observeCheckIn(wakeDate: String): Flow<SubjectiveCheckInEntity?>

    @Query("SELECT * FROM subjective_checkins WHERE wakeDate = :wakeDate LIMIT 1")
    suspend fun getCheckIn(wakeDate: String): SubjectiveCheckInEntity?

    @Query("SELECT * FROM subjective_checkins WHERE wakeDate BETWEEN :fromDate AND :toDate")
    suspend fun getCheckInsInRange(fromDate: String, toDate: String): List<SubjectiveCheckInEntity>

    @Query("SELECT * FROM subjective_checkins ORDER BY wakeDate ASC")
    suspend fun getAllCheckIns(): List<SubjectiveCheckInEntity>

    @Query("DELETE FROM micro_tags WHERE id LIKE 'demo_%' OR rawText IN ('15:30 冰美式', '21点吃撑', '22:30 换低款乳胶枕')")
    suspend fun deleteDemoTags()

    @Query("DELETE FROM subjective_checkins WHERE note = '醒来有点头沉口干'")
    suspend fun deleteDemoCheckIns()

    @Query("DELETE FROM subjective_checkins")
    suspend fun clearAllCheckIns()
}

@Dao
interface AnalysisAndAdvisorDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAnalysis(entity: DailyAnalysisEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAnalyses(entities: List<DailyAnalysisEntity>)

    @Query("SELECT * FROM daily_analysis_results WHERE wakeDate = :wakeDate LIMIT 1")
    fun observeAnalysis(wakeDate: String): Flow<DailyAnalysisEntity?>

    @Query("SELECT * FROM daily_analysis_results WHERE wakeDate = :wakeDate LIMIT 1")
    suspend fun getAnalysis(wakeDate: String): DailyAnalysisEntity?

    @Query("SELECT * FROM daily_analysis_results ORDER BY wakeDate DESC LIMIT 1")
    suspend fun getLatestAnalysis(): DailyAnalysisEntity?

    @Query("SELECT * FROM daily_analysis_results ORDER BY wakeDate DESC LIMIT :limit")
    fun observeRecentAnalyses(limit: Int = 30): Flow<List<DailyAnalysisEntity>>

    @Query("SELECT * FROM daily_analysis_results ORDER BY wakeDate DESC LIMIT :limit")
    suspend fun getRecentAnalyses(limit: Int = 30): List<DailyAnalysisEntity>

    @Query("SELECT * FROM daily_analysis_results ORDER BY wakeDate ASC")
    suspend fun getAllAnalyses(): List<DailyAnalysisEntity>

    @Query("DELETE FROM daily_analysis_results")
    suspend fun clearAllAnalyses()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReport(report: AdvisorReportEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReports(reports: List<AdvisorReportEntity>)

    @Query("SELECT * FROM advisor_reports WHERE wakeDate = :wakeDate LIMIT 1")
    fun observeReport(wakeDate: String): Flow<AdvisorReportEntity?>

    @Query("SELECT * FROM advisor_reports WHERE wakeDate = :wakeDate LIMIT 1")
    suspend fun getReport(wakeDate: String): AdvisorReportEntity?

    @Query("SELECT * FROM advisor_reports ORDER BY wakeDate DESC LIMIT 1")
    suspend fun getLatestReport(): AdvisorReportEntity?

    @Query("SELECT * FROM advisor_reports ORDER BY wakeDate ASC")
    suspend fun getAllReports(): List<AdvisorReportEntity>

    @Query("UPDATE advisor_reports SET answeredOptionLabel = :optionLabel WHERE wakeDate = :wakeDate")
    suspend fun markConfirmationAnswered(wakeDate: String, optionLabel: String)

    @Query("DELETE FROM advisor_reports")
    suspend fun clearAllReports()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWeeklyReport(report: WeeklyReportEntity)

    @Query("SELECT * FROM weekly_reports ORDER BY weekEndDate DESC LIMIT 1")
    fun observeLatestWeeklyReport(): Flow<WeeklyReportEntity?>

    @Query("DELETE FROM weekly_reports")
    suspend fun clearAllWeeklyReports()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChatMessage(msg: AdvisorChatEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertChatMessages(messages: List<AdvisorChatEntity>)

    @Query("SELECT * FROM advisor_chat_messages WHERE wakeDate = :wakeDate ORDER BY createdAtEpochMs ASC")
    fun observeChatMessages(wakeDate: String): Flow<List<AdvisorChatEntity>>

    @Query("SELECT * FROM advisor_chat_messages WHERE wakeDate = :wakeDate ORDER BY createdAtEpochMs ASC")
    suspend fun getChatMessages(wakeDate: String): List<AdvisorChatEntity>

    @Query("SELECT * FROM advisor_chat_messages ORDER BY createdAtEpochMs ASC")
    suspend fun getAllChatMessages(): List<AdvisorChatEntity>

    @Query("DELETE FROM advisor_chat_messages")
    suspend fun clearAllChatMessages()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRawLogs(logs: List<RawSyncLogEntity>)

    @Query("SELECT * FROM raw_sync_logs ORDER BY fetchedAtEpochMs DESC LIMIT :limit")
    fun observeRecentRawLogs(limit: Int = 40): Flow<List<RawSyncLogEntity>>

    @Query("DELETE FROM raw_sync_logs WHERE id NOT IN (SELECT id FROM raw_sync_logs ORDER BY fetchedAtEpochMs DESC LIMIT :keepCount)")
    suspend fun trimRawLogs(keepCount: Int = 60)

    @Query("DELETE FROM raw_sync_logs")
    suspend fun clearAllRawLogs()
}
