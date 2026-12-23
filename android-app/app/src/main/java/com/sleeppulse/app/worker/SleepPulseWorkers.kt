package com.sleeppulse.app.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sleeppulse.app.SleepPulseApp
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager task syncing recent Garmin data, classifying night audio clips,
 * recomputing V2 health baselines, and pushing a deduplicated Morning Brief ONLY when
 * today's real sleep duration (>= 60 min) has actually synced (fixes V1 empty-brief bug!).
 */
class DailyGarminSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as SleepPulseApp).container
        if (!container.prefs.isAutoSyncEnabled() || container.prefs.getGarminApiKey().isBlank()) {
            return Result.success()
        }

        val outcome = container.repository.syncGarminRange(daysBack = 3)
        if (outcome.isFailure) return Result.retry()

        val info = outcome.getOrNull() ?: return Result.success()
        val latestDate = info.latestWakeDate
        val nowHour = LocalTime.now().hour
        if (container.prefs.isAutoMorningBriefEnabled() &&
            nowHour in 6..21 &&
            latestDate == LocalDate.now().toString() &&
            info.latestHasSleep &&
            container.prefs.getLastNotifiedBriefDate() != latestDate
        ) {
            runCatching {
                val report = container.repository.ensureMorningReportAndNotify(latestDate)
                if (report != null) container.prefs.setLastNotifiedBriefDate(latestDate)
            }
        }
        return Result.success()
    }
}

class AudioRetentionCleanupWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        (applicationContext as SleepPulseApp).container.repository.cleanupExpiredAudioClips()
        return Result.success()
    }
}

object WorkScheduler {
    private const val GARMIN_SYNC_WORK_NAME = "sleeppulse_garmin_periodic_sync"
    private const val AUDIO_CLEANUP_WORK_NAME = "sleeppulse_audio_retention_cleanup"

    fun scheduleAll(context: Context, autoSyncEnabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (autoSyncEnabled) {
            val req = PeriodicWorkRequestBuilder<DailyGarminSyncWorker>(4, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(GARMIN_SYNC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        } else {
            wm.cancelUniqueWork(GARMIN_SYNC_WORK_NAME)
        }
        val cleanup = PeriodicWorkRequestBuilder<AudioRetentionCleanupWorker>(24, TimeUnit.HOURS).build()
        wm.enqueueUniquePeriodicWork(AUDIO_CLEANUP_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, cleanup)
    }
}
