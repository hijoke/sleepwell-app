package com.sleeppulse.app.data.demo

import com.sleeppulse.app.domain.model.ActivityIntensity
import com.sleeppulse.app.domain.model.ActivityRecord
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.SleepStageSegment
import com.sleeppulse.app.domain.model.SleepStageType
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.TagSource
import com.sleeppulse.app.domain.model.TimestampedDouble
import com.sleeppulse.app.domain.model.TimestampedInt
import com.sleeppulse.app.domain.model.WatchContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.math.sin

data class DemoDataset(
    val dailyRecords: List<DailyHealthRecord>,
    val activities: List<ActivityRecord>,
    val clips: List<SnoreClip>,
    val tags: List<MicroTag>,
    val checkIns: List<SubjectiveCheckIn>
)

/** Compact developer-only 21-day synthetic dataset covering V2 metrics (HR curve, HRV curve, skin temp, snoring). */
object DemoDataGenerator {
    fun generate21DayDataset(today: LocalDate = LocalDate.now(), zoneId: ZoneId = ZoneId.systemDefault()): DemoDataset {
        val records = mutableListOf<DailyHealthRecord>()
        val activities = mutableListOf<ActivityRecord>()
        val clips = mutableListOf<SnoreClip>()
        val tags = mutableListOf<MicroTag>()
        val checkIns = mutableListOf<SubjectiveCheckIn>()

        for (dayOffset in 20 downTo 0) {
            val d = today.minusDays(dayOffset.toLong())
            val isWeekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
            val isToday = dayOffset == 0
            val isYest = dayOffset == 1

            val bedH = if (isWeekend) 0 else 23
            val bedM = if (isWeekend) 20 else 10
            val startMs = (if (bedH < 6) d else d.minusDays(1)).atTime(bedH, bedM).atZone(zoneId).toInstant().toEpochMilli()
            val dur = when {
                isToday -> 445
                isYest -> 385
                isWeekend -> 480
                else -> 435 + (sin(dayOffset.toDouble()) * 20).toInt()
            }
            val endMs = startMs + dur * 60_000L
            val hrv = when { isToday -> 49.0; isYest -> 52.0; else -> 63.0 + sin(dayOffset * 0.9) * 4.5 }
            val rhr = when { isToday -> 58; isYest -> 57; else -> 52 + (if (dayOffset % 4 == 0) 1 else 0) }
            val nightStress = when { isToday -> 29.0; isYest -> 24.0; else -> 15.0 + (dayOffset % 4) * 1.2 }
            val bbStart = 24
            val bb3h = if (isToday) 32 else 49
            val bbWake = if (isToday) 68 else 86

            val hrSamples = (0..14).map { i ->
                val ts = startMs + i * 30 * 60_000L
                val v = if (isToday) {
                    if (i == 11) 76 else (68 - i).coerceAtLeast(56) // Downward slope + REM spike
                } else {
                    val dist = kotlin.math.abs(i - 6)
                    51 + dist // Classic hammock shape
                }
                TimestampedInt(ts, v)
            }.filter { it.epochMs <= endMs }

            val hrvSamples = (0..14).map { i ->
                val ts = startMs + i * 30 * 60_000L
                val v = if (isToday) (44.0 + i * 0.7) else (58.0 + i * 0.8)
                TimestampedDouble(ts, v)
            }.filter { it.epochMs <= endMs }

            val spo2Samples = if (isToday) {
                (0..14).map { i -> TimestampedDouble(startMs + i * 30 * 60_000L, if (i == 11) 89.0 else 96.3) }
            } else emptyList()

            val total = endMs - startMs
            val stages = listOf(
                SleepStageSegment(SleepStageType.DEEP, startMs, startMs + (total * 0.20).toLong()),
                SleepStageSegment(SleepStageType.LIGHT, startMs + (total * 0.20).toLong(), startMs + (total * 0.52).toLong()),
                SleepStageSegment(if (isToday) SleepStageType.AWAKE else SleepStageType.LIGHT, startMs + (total * 0.52).toLong(), startMs + (total * 0.58).toLong()),
                SleepStageSegment(SleepStageType.REM, startMs + (total * 0.58).toLong(), startMs + (total * 0.85).toLong()),
                SleepStageSegment(SleepStageType.LIGHT, startMs + (total * 0.85).toLong(), endMs)
            )

            records.add(
                DailyHealthRecord(
                    wakeDate = d.toString(), sourceId = "developer_demo", sourceLabel = "演示数据 (21天)",
                    sleepStartEpochMs = startMs, sleepEndEpochMs = endMs, sleepDurationMin = dur,
                    deepSleepMin = (dur * if (isToday) 0.14 else 0.21).toInt(),
                    lightSleepMin = (dur * if (isToday) 0.62 else 0.54).toInt(),
                    remSleepMin = (dur * 0.21).toInt(), awakeSleepMin = if (isToday) 26 else 12,
                    sleepLatencyMin = if (isToday) 24 else 11, sleepScore = if (isToday) 82 else 85,
                    awakeCount = if (isToday) 4 else 1, restlessMomentsCount = if (isToday) 19 else 7,
                    sleepStages = stages, hrvOvernightAvgMs = hrv, hrvLastNightHighMs = hrv + 18.0,
                    hrvWeeklyAvgMs = 61.5, hrvSamples = hrvSamples, restingHeartRateBpm = rhr,
                    overnightMinHrBpm = rhr - 2, overnightAvgHrBpm = rhr + 4,
                    daytimeMaxHrBpm = if (isYest) 158 else 112 + (dayOffset % 5) * 6,
                    heartRateSamples = hrSamples, overnightAvgStress = nightStress,
                    first3hAvgStress = if (isToday) 35.0 else nightStress + 2.0,
                    dailyAvgStress = nightStress + 12.0,
                    avgSkinTempDeviationC = if (isToday) 0.35 else 0.05,
                    bbSleepStart = bbStart, bbAfter3h = bb3h, bbWakeEnd = bbWake,
                    bbCharged = bbWake - bbStart, bbDrained = if (isYest) 74 else 52,
                    bodyBatterySamples = listOf(
                        TimestampedInt(startMs, bbStart),
                        TimestampedInt(startMs + 3 * 3600_000L, bb3h),
                        TimestampedInt(endMs, bbWake)
                    ),
                    spo2AvgPercent = if (isToday) 95.6 else 96.4,
                    spo2MinPercent = if (isToday) 89.0 else 93.0, spo2Samples = spo2Samples,
                    respirationAvgBrpm = if (isToday) 15.4 else 14.1 + (dayOffset % 3) * 0.2,
                    steps = if (isYest) 11850 else 8200 + (dayOffset * 130) % 2600,
                    floorsAscended = if (isYest) 14 else 6 + (dayOffset % 6),
                    activeCalories = if (isYest) 680 else 420 + (dayOffset * 35) % 210,
                    intensityMinutes = if (isYest) 55 else if (dayOffset % 2 == 0) 45 else 20
                )
            )

            if (dayOffset % 2 == 1) {
                val actStart = d.atTime(if (isYest) 20 else 18, 30).atZone(zoneId).toInstant().toEpochMilli()
                val durM = if (isYest) 50 else 40
                activities.add(
                    ActivityRecord(
                        "demo_act_$d", d.toString(), "developer_demo",
                        if (isYest) "running" else "strength_training",
                        if (isYest) "晚间节奏跑（演示）" else "力量训练（演示）",
                        actStart, actStart + durM * 60_000L, durM,
                        if (isYest) 156 else 128, if (isYest) 174 else 152,
                        if (isYest) 510 else 320, if (isYest) 96.0 else 58.0,
                        if (isYest) 3.6 else 2.4, if (isYest) 1.4 else 0.8,
                        if (isYest) ActivityIntensity.HIGH else ActivityIntensity.MODERATE
                    )
                )
            }
            if (isYest || dayOffset == 6) {
                tags.add(
                    MicroTag(
                        "demo_tag_caf_$d", d.toString(), "15:30",
                        d.atTime(15, 30).atZone(zoneId).toInstant().toEpochMilli(),
                        StandardTagType.CAFFEINE, "咖啡因 · 冰美式", "15:30 冰美式", TagSource.NATURAL_LANGUAGE
                    )
                )
            }
            if (isYest) {
                tags.add(
                    MicroTag(
                        "demo_tag_meal_$d", d.toString(), "21:00",
                        d.atTime(21, 0).atZone(zoneId).toInstant().toEpochMilli(),
                        StandardTagType.LATE_HEAVY_MEAL, "宵夜/吃撑 · 晚餐吃太晚且偏撑", "21点吃撑", TagSource.NATURAL_LANGUAGE
                    )
                )
            }
            if (isToday) {
                checkIns.add(SubjectiveCheckIn(d.toString(), 2, "醒来有点头沉口干"))
                clips.addAll(
                    listOf(
                        SnoreClip(
                            "demo_clip_1_$d", d.toString(), startMs + 55 * 60_000L, startMs + 55 * 60_000L + 22_000L,
                            22, -18.5f, -26.2f, "", 0L, WatchContext.SLEEP_FIRST_2H, SpeakerLabel.SELF, SpeakerLabel.SELF,
                            SoundType.HEAVY_IRREGULAR_SNORE, 4, 0.89f, "前半夜深睡过渡期低频重鼾",
                            SoundType.HEAVY_IRREGULAR_SNORE, 0.86f, null, emptyList(), isReferenceSample = true
                        ),
                        SnoreClip(
                            "demo_clip_2_$d", d.toString(), startMs + 11 * 30 * 60_000L, startMs + 11 * 30 * 60_000L + 34_000L,
                            34, -15.2f, -24.0f, "", 0L, WatchContext.SLEEP_LATE_REM, null, SpeakerLabel.SELF,
                            SoundType.APNEA_PAUSE_GASP, 5, 0.84f, "后半夜 REM 期静默 13s 后急促吸气",
                            SoundType.APNEA_PAUSE_GASP, 0.81f, 13
                        ),
                        SnoreClip(
                            "demo_clip_3_$d", d.toString(), startMs - 15 * 60_000L, startMs - 15 * 60_000L + 18_000L,
                            18, -24.0f, -31.5f, "", 0L, WatchContext.AWAKE_LIKELY_OTHER, SpeakerLabel.PARTNER,
                            SpeakerLabel.PARTNER, SoundType.LIGHT_SNORE, 2, 0.81f, "入睡前手表显示清醒，判定为伴侣声源"
                        )
                    )
                )
            }
        }
        return DemoDataset(records, activities, clips, tags, checkIns)
    }
}
