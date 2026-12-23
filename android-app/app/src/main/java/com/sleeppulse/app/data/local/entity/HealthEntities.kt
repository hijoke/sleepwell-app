package com.sleeppulse.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sleeppulse.app.domain.model.ActivityIntensity
import com.sleeppulse.app.domain.model.ActivityRecord
import com.sleeppulse.app.domain.model.DailyHealthRecord
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val roomJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Entity(
    tableName = "daily_health_records",
    indices = [
        Index(value = ["sourceId"], name = "idx_daily_health_source"),
        Index(value = ["syncedAtEpochMs"], name = "idx_daily_health_synced_at")
    ]
)
data class DailyHealthEntity(
    @PrimaryKey val wakeDate: String,
    val sourceId: String,
    val sourceLabel: String,
    val sleepStartEpochMs: Long?,
    val sleepEndEpochMs: Long?,
    val sleepDurationMin: Int?,
    val deepSleepMin: Int?,
    val lightSleepMin: Int?,
    val remSleepMin: Int?,
    val awakeSleepMin: Int?,
    val sleepLatencyMin: Int?,
    val sleepScore: Int?,
    val awakeCount: Int? = null,
    val restlessMomentsCount: Int? = null,
    val napDurationMin: Int? = null,
    val sleepStagesJson: String,
    val hrvOvernightAvgMs: Double?,
    val hrvLastNightHighMs: Double?,
    val hrvWeeklyAvgMs: Double?,
    val hrvSamplesJson: String,
    val restingHeartRateBpm: Int?,
    val overnightMinHrBpm: Int?,
    val overnightAvgHrBpm: Int?,
    val daytimeMaxHrBpm: Int? = null,
    val heartRateSamplesJson: String,
    val overnightAvgStress: Double?,
    val first3hAvgStress: Double?,
    val dailyAvgStress: Double?,
    val avgSkinTempDeviationC: Double? = null,
    val stressSamplesJson: String,
    val bbSleepStart: Int?,
    val bbAfter3h: Int?,
    val bbWakeEnd: Int?,
    val bbCharged: Int?,
    val bbDrained: Int?,
    val bodyBatterySamplesJson: String,
    val spo2AvgPercent: Double?,
    val spo2MinPercent: Double?,
    val spo2SamplesJson: String,
    val respirationAvgBrpm: Double?,
    val respirationMinBrpm: Double?,
    val respirationMaxBrpm: Double?,
    val respirationSamplesJson: String = "[]",
    val steps: Int?,
    val floorsAscended: Int? = null,
    val activeCalories: Int?,
    val intensityMinutes: Int?,
    val syncedAtEpochMs: Long,
    val updatedAtEpochMs: Long
) {
    fun toDomain(): DailyHealthRecord = DailyHealthRecord(
        wakeDate = wakeDate, sourceId = sourceId, sourceLabel = sourceLabel,
        sleepStartEpochMs = sleepStartEpochMs, sleepEndEpochMs = sleepEndEpochMs,
        sleepDurationMin = sleepDurationMin, deepSleepMin = deepSleepMin,
        lightSleepMin = lightSleepMin, remSleepMin = remSleepMin,
        awakeSleepMin = awakeSleepMin, sleepLatencyMin = sleepLatencyMin,
        sleepScore = sleepScore, awakeCount = awakeCount,
        restlessMomentsCount = restlessMomentsCount, napDurationMin = napDurationMin,
        sleepStages = decodeOrDefault(sleepStagesJson, emptyList()),
        hrvOvernightAvgMs = hrvOvernightAvgMs, hrvLastNightHighMs = hrvLastNightHighMs,
        hrvWeeklyAvgMs = hrvWeeklyAvgMs, hrvSamples = decodeOrDefault(hrvSamplesJson, emptyList()),
        restingHeartRateBpm = restingHeartRateBpm, overnightMinHrBpm = overnightMinHrBpm,
        overnightAvgHrBpm = overnightAvgHrBpm, daytimeMaxHrBpm = daytimeMaxHrBpm,
        heartRateSamples = decodeOrDefault(heartRateSamplesJson, emptyList()),
        overnightAvgStress = overnightAvgStress, first3hAvgStress = first3hAvgStress,
        dailyAvgStress = dailyAvgStress, avgSkinTempDeviationC = avgSkinTempDeviationC,
        stressSamples = decodeOrDefault(stressSamplesJson, emptyList()),
        bbSleepStart = bbSleepStart, bbAfter3h = bbAfter3h, bbWakeEnd = bbWakeEnd,
        bbCharged = bbCharged, bbDrained = bbDrained,
        bodyBatterySamples = decodeOrDefault(bodyBatterySamplesJson, emptyList()),
        spo2AvgPercent = spo2AvgPercent, spo2MinPercent = spo2MinPercent,
        spo2Samples = decodeOrDefault(spo2SamplesJson, emptyList()),
        respirationAvgBrpm = respirationAvgBrpm, respirationMinBrpm = respirationMinBrpm,
        respirationMaxBrpm = respirationMaxBrpm,
        respirationSamples = decodeOrDefault(respirationSamplesJson, emptyList()),
        steps = steps, floorsAscended = floorsAscended,
        activeCalories = activeCalories, intensityMinutes = intensityMinutes,
        syncedAtEpochMs = syncedAtEpochMs, updatedAtEpochMs = updatedAtEpochMs
    )

    companion object {
        fun fromDomain(r: DailyHealthRecord): DailyHealthEntity = DailyHealthEntity(
            wakeDate = r.wakeDate, sourceId = r.sourceId, sourceLabel = r.sourceLabel,
            sleepStartEpochMs = r.sleepStartEpochMs, sleepEndEpochMs = r.sleepEndEpochMs,
            sleepDurationMin = r.sleepDurationMin, deepSleepMin = r.deepSleepMin,
            lightSleepMin = r.lightSleepMin, remSleepMin = r.remSleepMin,
            awakeSleepMin = r.awakeSleepMin, sleepLatencyMin = r.sleepLatencyMin,
            sleepScore = r.sleepScore, awakeCount = r.awakeCount,
            restlessMomentsCount = r.restlessMomentsCount, napDurationMin = r.napDurationMin,
            sleepStagesJson = roomJson.encodeToString(r.sleepStages),
            hrvOvernightAvgMs = r.hrvOvernightAvgMs, hrvLastNightHighMs = r.hrvLastNightHighMs,
            hrvWeeklyAvgMs = r.hrvWeeklyAvgMs, hrvSamplesJson = roomJson.encodeToString(r.hrvSamples),
            restingHeartRateBpm = r.restingHeartRateBpm, overnightMinHrBpm = r.overnightMinHrBpm,
            overnightAvgHrBpm = r.overnightAvgHrBpm, daytimeMaxHrBpm = r.daytimeMaxHrBpm,
            heartRateSamplesJson = roomJson.encodeToString(r.heartRateSamples),
            overnightAvgStress = r.overnightAvgStress, first3hAvgStress = r.first3hAvgStress,
            dailyAvgStress = r.dailyAvgStress, avgSkinTempDeviationC = r.avgSkinTempDeviationC,
            stressSamplesJson = roomJson.encodeToString(r.stressSamples),
            bbSleepStart = r.bbSleepStart, bbAfter3h = r.bbAfter3h, bbWakeEnd = r.bbWakeEnd,
            bbCharged = r.bbCharged, bbDrained = r.bbDrained,
            bodyBatterySamplesJson = roomJson.encodeToString(r.bodyBatterySamples),
            spo2AvgPercent = r.spo2AvgPercent, spo2MinPercent = r.spo2MinPercent,
            spo2SamplesJson = roomJson.encodeToString(r.spo2Samples),
            respirationAvgBrpm = r.respirationAvgBrpm, respirationMinBrpm = r.respirationMinBrpm,
            respirationMaxBrpm = r.respirationMaxBrpm,
            respirationSamplesJson = roomJson.encodeToString(r.respirationSamples),
            steps = r.steps, floorsAscended = r.floorsAscended,
            activeCalories = r.activeCalories, intensityMinutes = r.intensityMinutes,
            syncedAtEpochMs = r.syncedAtEpochMs, updatedAtEpochMs = r.updatedAtEpochMs
        )
    }
}

@Entity(
    tableName = "health_activities",
    indices = [
        Index(value = ["activityDate"], name = "idx_activities_date"),
        Index(value = ["endEpochMs"], name = "idx_activities_end")
    ]
)
data class ActivityEntity(
    @PrimaryKey val activityId: String,
    val activityDate: String,
    val sourceId: String,
    val sportType: String,
    val name: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val durationMin: Int,
    val avgHrBpm: Int?,
    val maxHrBpm: Int?,
    val calories: Int?,
    val trainingLoad: Double?,
    val aerobicEffect: Double?,
    val anaerobicEffect: Double?,
    val intensityLevel: String
) {
    fun toDomain(): ActivityRecord = ActivityRecord(
        activityId, activityDate, sourceId, sportType, name, startEpochMs, endEpochMs, durationMin,
        avgHrBpm, maxHrBpm, calories, trainingLoad, aerobicEffect, anaerobicEffect,
        runCatching { ActivityIntensity.valueOf(intensityLevel) }.getOrDefault(ActivityIntensity.MODERATE)
    )

    companion object {
        fun fromDomain(r: ActivityRecord): ActivityEntity = ActivityEntity(
            r.activityId, r.activityDate, r.sourceId, r.sportType, r.name, r.startEpochMs, r.endEpochMs,
            r.durationMin, r.avgHrBpm, r.maxHrBpm, r.calories, r.trainingLoad, r.aerobicEffect,
            r.anaerobicEffect, r.intensityLevel.name
        )
    }
}

internal inline fun <reified T> decodeOrDefault(raw: String?, fallback: T): T {
    if (raw.isNullOrBlank()) return fallback
    return runCatching { roomJson.decodeFromString<T>(raw) }.getOrDefault(fallback)
}
