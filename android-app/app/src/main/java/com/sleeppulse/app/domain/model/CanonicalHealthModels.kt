package com.sleeppulse.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class SleepStageType { DEEP, LIGHT, REM, AWAKE, UNMEASURABLE }

@Serializable
data class SleepStageSegment(
    val stage: SleepStageType,
    val startEpochMs: Long,
    val endEpochMs: Long
) {
    val durationSec: Long get() = ((endEpochMs - startEpochMs).coerceAtLeast(0L)) / 1000L
}

@Serializable
data class TimestampedDouble(val epochMs: Long, val value: Double)

@Serializable
data class TimestampedInt(val epochMs: Long, val value: Int)

@Serializable
enum class ActivityIntensity { LOW, MODERATE, HIGH, VERY_HIGH }

/**
 * Canonical daily health & sleep record keyed by wake-up date (YYYY-MM-DD).
 * V2.0 adds Garmin awakeCount, restlessMomentsCount, avgSkinTempDeviationC, napDurationMin,
 * and minute-level overnight respirationSamples.
 */
@Serializable
data class DailyHealthRecord(
    val wakeDate: String,
    val sourceId: String,
    val sourceLabel: String,
    // Sleep
    val sleepStartEpochMs: Long? = null,
    val sleepEndEpochMs: Long? = null,
    val sleepDurationMin: Int? = null,
    val deepSleepMin: Int? = null,
    val lightSleepMin: Int? = null,
    val remSleepMin: Int? = null,
    val awakeSleepMin: Int? = null,
    val sleepLatencyMin: Int? = null,
    val sleepScore: Int? = null,
    val awakeCount: Int? = null,
    val restlessMomentsCount: Int? = null,
    val napDurationMin: Int? = null,
    val sleepStages: List<SleepStageSegment> = emptyList(),
    // HRV
    val hrvOvernightAvgMs: Double? = null,
    val hrvLastNightHighMs: Double? = null,
    val hrvWeeklyAvgMs: Double? = null,
    val hrvSamples: List<TimestampedDouble> = emptyList(),
    // Heart Rate
    val restingHeartRateBpm: Int? = null,
    val overnightMinHrBpm: Int? = null,
    val overnightAvgHrBpm: Int? = null,
    val daytimeMaxHrBpm: Int? = null,
    val heartRateSamples: List<TimestampedInt> = emptyList(),
    // Stress & Skin Temperature
    val overnightAvgStress: Double? = null,
    val first3hAvgStress: Double? = null,
    val dailyAvgStress: Double? = null,
    val avgSkinTempDeviationC: Double? = null,
    val stressSamples: List<TimestampedInt> = emptyList(),
    // Body Battery
    val bbSleepStart: Int? = null,
    val bbAfter3h: Int? = null,
    val bbWakeEnd: Int? = null,
    val bbCharged: Int? = null,
    val bbDrained: Int? = null,
    val bodyBatterySamples: List<TimestampedInt> = emptyList(),
    // SpO2 (nullable when Pulse Ox disabled)
    val spo2AvgPercent: Double? = null,
    val spo2MinPercent: Double? = null,
    val spo2Samples: List<TimestampedDouble> = emptyList(),
    // Respiration
    val respirationAvgBrpm: Double? = null,
    val respirationMinBrpm: Double? = null,
    val respirationMaxBrpm: Double? = null,
    val respirationSamples: List<TimestampedDouble> = emptyList(),
    // Daily activity overview
    val steps: Int? = null,
    val floorsAscended: Int? = null,
    val activeCalories: Int? = null,
    val intensityMinutes: Int? = null,
    val syncedAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Lightweight Room SQL projection excluding all 7 large time-series JSON blobs.
 * Used by 21-day trend charts & tag correlations for 5-10x faster queries with zero main-thread JSON parsing.
 */
data class DailyHealthSummary(
    val wakeDate: String,
    val sleepStartEpochMs: Long?,
    val sleepEndEpochMs: Long?,
    val sleepDurationMin: Int?,
    val deepSleepMin: Int?,
    val lightSleepMin: Int?,
    val remSleepMin: Int?,
    val awakeSleepMin: Int?,
    val sleepScore: Int?,
    val awakeCount: Int?,
    val restlessMomentsCount: Int?,
    val hrvOvernightAvgMs: Double?,
    val restingHeartRateBpm: Int?,
    val overnightAvgStress: Double?,
    val dailyAvgStress: Double?,
    val avgSkinTempDeviationC: Double?,
    val bbSleepStart: Int?,
    val bbAfter3h: Int?,
    val bbWakeEnd: Int?,
    val bbDrained: Int?,
    val spo2AvgPercent: Double?,
    val spo2MinPercent: Double?,
    val respirationAvgBrpm: Double?,
    val steps: Int?,
    val floorsAscended: Int?
)

@Serializable
data class ActivityRecord(
    val activityId: String,
    val activityDate: String,
    val sourceId: String,
    val sportType: String,
    val name: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val durationMin: Int,
    val avgHrBpm: Int? = null,
    val maxHrBpm: Int? = null,
    val calories: Int? = null,
    val trainingLoad: Double? = null,
    val aerobicEffect: Double? = null,
    val anaerobicEffect: Double? = null,
    val intensityLevel: ActivityIntensity = ActivityIntensity.MODERATE
)

@Serializable
data class RawApiDebugSnapshot(
    val id: String,
    val sourceId: String,
    val endpoint: String,
    val targetDate: String,
    val httpStatus: Int,
    val payloadJson: String,
    val errorMessage: String? = null,
    val fetchedAtEpochMs: Long
)
