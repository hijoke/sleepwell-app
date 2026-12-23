package com.sleeppulse.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.sleeppulse.app.data.local.dao.AnalysisAndAdvisorDao
import com.sleeppulse.app.data.local.dao.AudioClipDao
import com.sleeppulse.app.data.local.dao.HealthDao
import com.sleeppulse.app.data.local.dao.MicroTagDao
import com.sleeppulse.app.data.local.entity.ActivityEntity
import com.sleeppulse.app.data.local.entity.AdvisorChatEntity
import com.sleeppulse.app.data.local.entity.AdvisorReportEntity
import com.sleeppulse.app.data.local.entity.AudioClipEntity
import com.sleeppulse.app.data.local.entity.DailyAnalysisEntity
import com.sleeppulse.app.data.local.entity.DailyHealthEntity
import com.sleeppulse.app.data.local.entity.MicroTagEntity
import com.sleeppulse.app.data.local.entity.RawSyncLogEntity
import com.sleeppulse.app.data.local.entity.SubjectiveCheckInEntity
import com.sleeppulse.app.data.local.entity.WeeklyReportEntity

@Database(
    entities = [
        DailyHealthEntity::class,
        ActivityEntity::class,
        AudioClipEntity::class,
        MicroTagEntity::class,
        SubjectiveCheckInEntity::class,
        DailyAnalysisEntity::class,
        AdvisorReportEntity::class,
        WeeklyReportEntity::class,
        AdvisorChatEntity::class,
        RawSyncLogEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class SleepPulseDatabase : RoomDatabase() {
    abstract fun healthDao(): HealthDao
    abstract fun audioClipDao(): AudioClipDao
    abstract fun microTagDao(): MicroTagDao
    abstract fun analysisAndAdvisorDao(): AnalysisAndAdvisorDao

    companion object {
        const val DB_NAME = "sleeppulse_local.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN daytimeMaxHrBpm INTEGER")
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN floorsAscended INTEGER")
                db.execSQL("ALTER TABLE daily_analysis_results ADD COLUMN sleepEfficiencyPercent INTEGER")
                db.execSQL("ALTER TABLE daily_analysis_results ADD COLUMN deepSleepPercent INTEGER")
                db.execSQL("ALTER TABLE daily_analysis_results ADD COLUMN remSleepPercent INTEGER")
                db.execSQL("ALTER TABLE daily_analysis_results ADD COLUMN architectureNoteZh TEXT")
                db.execSQL("ALTER TABLE daily_analysis_results ADD COLUMN daytimeLoadJson TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN awakeCount INTEGER")
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN restlessMomentsCount INTEGER")
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN napDurationMin INTEGER")
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN avgSkinTempDeviationC REAL")
                db.execSQL("ALTER TABLE daily_health_records ADD COLUMN respirationSamplesJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE audio_clips ADD COLUMN localSoundType TEXT")
                db.execSQL("ALTER TABLE audio_clips ADD COLUMN localConfidence REAL")
                db.execSQL("ALTER TABLE audio_clips ADD COLUMN apneaPauseSec INTEGER")
                db.execSQL("ALTER TABLE audio_clips ADD COLUMN mfccSummaryJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE daily_analysis_results ADD COLUMN v2MetricsJson TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS weekly_reports (
                        weekEndDate TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        summaryMarkdown TEXT NOT NULL,
                        nextWeekGoal TEXT NOT NULL,
                        modelUsed TEXT NOT NULL,
                        createdAtEpochMs INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun create(context: Context): SleepPulseDatabase =
            Room.databaseBuilder(context.applicationContext, SleepPulseDatabase::class.java, DB_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .fallbackToDestructiveMigrationOnDowngrade()
                .build()
    }
}
