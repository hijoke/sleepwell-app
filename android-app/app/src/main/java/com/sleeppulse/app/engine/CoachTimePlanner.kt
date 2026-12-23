package com.sleeppulse.app.engine

import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class CoachDailySchedule(
    val caffeineCutoffTime: LocalTime,
    val caffeineReminderTime: LocalTime,
    val windDownTime: LocalTime,
    val bedtimeTime: LocalTime,
    val bedtimeWindowLabel: String,
    val caffeineCutoffLabel: String,
    val tonightHowToSleepTip: String
) {
    val caffeineCutoffHm: String get() = caffeineCutoffTime.format(HM_FMT)
    val caffeineReminderHm: String get() = caffeineReminderTime.format(HM_FMT)
    val windDownHm: String get() = windDownTime.format(HM_FMT)
    val bedtimeHm: String get() = bedtimeTime.format(HM_FMT)

    companion object {
        private val HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}

enum class InAppCoachAlertKind {
    BEDTIME_NOW,
    WIND_DOWN_SOON,
    CAFFEINE_CUTOFF_NEAR
}

data class InAppCoachAlert(
    val kind: InAppCoachAlertKind,
    val titleZh: String,
    val messageZh: String
)

/**
 * Pure Kotlin sleep-coach time planner: parses dynamic Garmin-driven caffeine cutoff and
 * bedtime window strings, computes exact notification trigger times (tea/coffee cutoff,
 * wind-down phone-down alert, and "该睡觉了" bedtime alert), and evaluates live in-app banners.
 */
object CoachTimePlanner {

    private val TIME_REGEX = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b")

    fun parseFirstTime(raw: String?, fallback: LocalTime): LocalTime {
        if (raw.isNullOrBlank()) return fallback
        val match = TIME_REGEX.find(raw) ?: return fallback
        val hour = match.groupValues[1].toIntOrNull() ?: return fallback
        val minute = match.groupValues[2].toIntOrNull() ?: return fallback
        return runCatching { LocalTime.of(hour, minute) }.getOrDefault(fallback)
    }

    fun buildSchedule(
        caffeineCutoffRaw: String?,
        bedtimeWindowRaw: String?,
        windDownLeadMinutes: Int = 30,
        tonightHowToSleepTip: String = "睡前 30 分钟放下手机、调暗灯光，安心准备入睡。"
    ): CoachDailySchedule {
        val cutoffTime = parseFirstTime(caffeineCutoffRaw, LocalTime.of(14, 0))
        val caffeineReminder = cutoffTime.minusMinutes(30)

        val bedtimeTime = parseFirstTime(bedtimeWindowRaw, LocalTime.of(22, 45))
        val safeLead = windDownLeadMinutes.coerceIn(10, 60).toLong()
        val windDown = bedtimeTime.minusMinutes(safeLead)

        return CoachDailySchedule(
            caffeineCutoffTime = cutoffTime,
            caffeineReminderTime = caffeineReminder,
            windDownTime = windDown,
            bedtimeTime = bedtimeTime,
            bedtimeWindowLabel = bedtimeWindowRaw?.takeIf { it.isNotBlank() } ?: "22:45 - 23:15",
            caffeineCutoffLabel = caffeineCutoffRaw?.takeIf { it.isNotBlank() } ?: "14:00 前",
            tonightHowToSleepTip = tonightHowToSleepTip.trim()
        )
    }

    /**
     * Returns the next future epoch millisecond at which [targetTime] will occur in [now]'s zone.
     * Adds a 30-second guard so an alarm that just fired always advances cleanly to tomorrow.
     */
    fun nextTriggerEpochMs(targetTime: LocalTime, now: ZonedDateTime): Long {
        val todayCandidate = now.with(targetTime).withSecond(0).withNano(0)
        val next = if (todayCandidate.isAfter(now.plusSeconds(30))) {
            todayCandidate
        } else {
            todayCandidate.plusDays(1)
        }
        return next.toInstant().toEpochMilli()
    }

    /**
     * Evaluates whether the user should see a live in-app reminder banner right now
     * (e.g. "到点了，该睡觉了！", "还有30分钟准备放手机睡觉", or "接近停茶/停咖啡时间").
     */
    fun evaluateInAppAlert(
        nowTime: LocalTime,
        schedule: CoachDailySchedule
    ): InAppCoachAlert? {
        val nowMin = nowTime.hour * 60 + nowTime.minute
        val bedMin = schedule.bedtimeTime.hour * 60 + schedule.bedtimeTime.minute
        val windMin = schedule.windDownTime.hour * 60 + schedule.windDownTime.minute

        // Signed circular minute difference: now - bed in [-720..719]
        val diffFromBed = circularDeltaMinutes(nowMin, bedMin)
        if (diffFromBed in -5..150) {
            return InAppCoachAlert(
                kind = InAppCoachAlertKind.BEDTIME_NOW,
                titleZh = "🛏️ 到点了，该睡觉啦！（建议 ${schedule.bedtimeHm} 入睡）",
                messageZh = "今晚怎么睡：${schedule.tonightHowToSleepTip}"
            )
        }

        val diffFromWind = circularDeltaMinutes(nowMin, windMin)
        if (diffFromWind >= 0 && diffFromBed < -5) {
            val minsLeft = (-diffFromBed).coerceAtLeast(1)
            return InAppCoachAlert(
                kind = InAppCoachAlertKind.WIND_DOWN_SOON,
                titleZh = "🌙 离今晚最佳睡觉点还有 $minsLeft 分钟（${schedule.bedtimeHm}）",
                messageZh = "现在开始放下手机、调暗房间灯光，准备洗漱上床：${schedule.tonightHowToSleepTip}"
            )
        }

        val cutoffMin = schedule.caffeineCutoffTime.hour * 60 + schedule.caffeineCutoffTime.minute
        val diffFromCutoff = circularDeltaMinutes(nowMin, cutoffMin)
        if (diffFromCutoff in -35..60) {
            val heading = if (diffFromCutoff < 0) {
                "☕ 还有 ${-diffFromCutoff} 分钟（${schedule.caffeineCutoffHm}）就要停茶和咖啡了"
            } else {
                "☕ 已过今日停茶 / 停咖啡时间（${schedule.caffeineCutoffHm}）"
            }
            return InAppCoachAlert(
                kind = InAppCoachAlertKind.CAFFEINE_CUTOFF_NEAR,
                titleZh = heading,
                messageZh = "从现在起改喝温水、花草茶或无咖啡因饮品，今晚才不会入睡慢、前半夜浅睡。"
            )
        }

        return null
    }

    private fun circularDeltaMinutes(nowMin: Int, refMin: Int): Int {
        var delta = nowMin - refMin
        while (delta > 720) delta -= 1440
        while (delta < -720) delta += 1440
        return delta
    }
}
