package com.sleeppulse.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sleeppulse.app.data.local.entity.ActivityEntity
import com.sleeppulse.app.data.local.entity.DailyHealthEntity
import com.sleeppulse.app.domain.model.DailyHealthSummary
import kotlinx.coroutines.flow.Flow

@Dao
interface HealthDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyRecords(records: List<DailyHealthEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDailyRecord(record: DailyHealthEntity)

    @Query("SELECT * FROM daily_health_records WHERE wakeDate = :wakeDate LIMIT 1")
    suspend fun getDailyRecord(wakeDate: String): DailyHealthEntity?

    @Query("SELECT * FROM daily_health_records WHERE wakeDate = :wakeDate LIMIT 1")
    fun observeDailyRecord(wakeDate: String): Flow<DailyHealthEntity?>

    /**
     * Ultra-fast lightweight projection skipping all 7 large JSON time-series columns.
     * Powers 21-day trend charts & tag correlations at 5-10x speed with zero JSON parsing.
     */
    @Query(
        """
        SELECT wakeDate, sleepStartEpochMs, sleepEndEpochMs, sleepDurationMin, deepSleepMin,
               lightSleepMin, remSleepMin, awakeSleepMin, sleepScore, awakeCount, restlessMomentsCount,
               hrvOvernightAvgMs, restingHeartRateBpm, overnightAvgStress, dailyAvgStress,
               avgSkinTempDeviationC, bbSleepStart, bbAfter3h, bbWakeEnd, bbDrained,
               spo2AvgPercent, spo2MinPercent, respirationAvgBrpm, steps, floorsAscended
        FROM daily_health_records
        ORDER BY wakeDate DESC
        LIMIT :limit
        """
    )
    fun observeRecentSummaries(limit: Int = 30): Flow<List<DailyHealthSummary>>

    @Query(
        """
        SELECT wakeDate, sleepStartEpochMs, sleepEndEpochMs, sleepDurationMin, deepSleepMin,
               lightSleepMin, remSleepMin, awakeSleepMin, sleepScore, awakeCount, restlessMomentsCount,
               hrvOvernightAvgMs, restingHeartRateBpm, overnightAvgStress, dailyAvgStress,
               avgSkinTempDeviationC, bbSleepStart, bbAfter3h, bbWakeEnd, bbDrained,
               spo2AvgPercent, spo2MinPercent, respirationAvgBrpm, steps, floorsAscended
        FROM daily_health_records
        ORDER BY wakeDate DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentSummaries(limit: Int = 30): List<DailyHealthSummary>

    @Query("SELECT * FROM daily_health_records ORDER BY wakeDate DESC LIMIT :limit")
    suspend fun getRecentDailyRecords(limit: Int): List<DailyHealthEntity>

    @Query("SELECT * FROM daily_health_records WHERE wakeDate BETWEEN :fromDate AND :toDate ORDER BY wakeDate ASC")
    suspend fun getDailyRecordsInRange(fromDate: String, toDate: String): List<DailyHealthEntity>

    /** Returns dates that already have high-res detail curves cached so incremental sync skips them. */
    @Query(
        """
        SELECT wakeDate FROM daily_health_records
        WHERE wakeDate BETWEEN :fromDate AND :toDate
          AND sleepDurationMin IS NOT NULL
          AND length(heartRateSamplesJson) > 10
          AND length(sleepStagesJson) > 10
        """
    )
    suspend fun getDatesWithDetailedCurves(fromDate: String, toDate: String): List<String>

    @Query("SELECT * FROM daily_health_records ORDER BY wakeDate ASC")
    suspend fun getAllDailyRecords(): List<DailyHealthEntity>

    @Query("SELECT wakeDate FROM daily_health_records ORDER BY wakeDate DESC LIMIT 1")
    suspend fun getLatestWakeDate(): String?

    @Query("SELECT wakeDate FROM daily_health_records ORDER BY wakeDate DESC LIMIT 60")
    fun observeAvailableWakeDates(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertActivities(activities: List<ActivityEntity>)

    @Query("SELECT * FROM health_activities WHERE activityDate BETWEEN :fromDate AND :toDate ORDER BY startEpochMs DESC")
    suspend fun getActivitiesInRange(fromDate: String, toDate: String): List<ActivityEntity>

    @Query("SELECT * FROM health_activities ORDER BY startEpochMs DESC")
    suspend fun getAllActivities(): List<ActivityEntity>

    @Query("DELETE FROM daily_health_records WHERE sourceId LIKE '%demo%'")
    suspend fun deleteDemoRecords()

    @Query("DELETE FROM health_activities WHERE sourceId LIKE '%demo%' OR activityId LIKE 'demo_%'")
    suspend fun deleteDemoActivities()

    @Query("DELETE FROM daily_health_records")
    suspend fun clearAllDailyRecords()

    @Query("DELETE FROM health_activities")
    suspend fun clearAllActivities()
}
