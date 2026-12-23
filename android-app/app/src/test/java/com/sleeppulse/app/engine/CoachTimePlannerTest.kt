package com.sleeppulse.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class CoachTimePlannerTest {

    @Test
    fun parseFirstTimeHandlesChineseAndFallbackStrings() {
        val fallback = LocalTime.of(14, 0)
        assertEquals(LocalTime.of(13, 0), CoachTimePlanner.parseFirstTime("13:00 前", fallback))
        assertEquals(LocalTime.of(13, 30), CoachTimePlanner.parseFirstTime("13:30前", fallback))
        assertEquals(LocalTime.of(22, 45), CoachTimePlanner.parseFirstTime("22:45 - 23:15", fallback))
        assertEquals(LocalTime.of(22, 30), CoachTimePlanner.parseFirstTime("建议22:30入睡", fallback))
        assertEquals(LocalTime.of(0, 15), CoachTimePlanner.parseFirstTime("00:15 - 00:45", fallback))
        assertEquals(fallback, CoachTimePlanner.parseFirstTime("", fallback))
        assertEquals(fallback, CoachTimePlanner.parseFirstTime("今天全天少喝", fallback))
    }

    @Test
    fun buildScheduleComputesTeaCoffeeAndCrossMidnightWindDown() {
        val normal = CoachTimePlanner.buildSchedule(
            caffeineCutoffRaw = "13:30 前",
            bedtimeWindowRaw = "22:45 - 23:15",
            windDownLeadMinutes = 30
        )
        assertEquals("13:30", normal.caffeineCutoffHm)
        assertEquals("13:00", normal.caffeineReminderHm)
        assertEquals("22:15", normal.windDownHm)
        assertEquals("22:45", normal.bedtimeHm)

        val crossMidnight = CoachTimePlanner.buildSchedule(
            caffeineCutoffRaw = "15:00 前",
            bedtimeWindowRaw = "00:15 - 00:45",
            windDownLeadMinutes = 30
        )
        assertEquals("23:45", crossMidnight.windDownHm)
        assertEquals("00:15", crossMidnight.bedtimeHm)
    }

    @Test
    fun nextTriggerEpochMsAdvancesToTomorrowWhenPassed() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 23, 22, 30, 0, 0, zone)

        val futureSameDay = CoachTimePlanner.nextTriggerEpochMs(LocalTime.of(22, 45), now)
        assertEquals(
            ZonedDateTime.of(2026, 12, 23, 22, 45, 0, 0, zone).toInstant().toEpochMilli(),
            futureSameDay
        )

        val alreadyPassed = CoachTimePlanner.nextTriggerEpochMs(LocalTime.of(13, 30), now)
        assertEquals(
            ZonedDateTime.of(2026, 12, 24, 13, 30, 0, 0, zone).toInstant().toEpochMilli(),
            alreadyPassed
        )

        // Exact same minute must roll over to tomorrow because of the 30-second guard
        val firingNow = CoachTimePlanner.nextTriggerEpochMs(LocalTime.of(22, 30), now)
        assertEquals(
            ZonedDateTime.of(2026, 12, 24, 22, 30, 0, 0, zone).toInstant().toEpochMilli(),
            firingNow
        )
    }

    @Test
    fun evaluateInAppAlertCoversCaffeineWindDownBedtimeAndCrossMidnight() {
        val schedule = CoachTimePlanner.buildSchedule(
            caffeineCutoffRaw = "14:00 前",
            bedtimeWindowRaw = "22:45 - 23:15",
            windDownLeadMinutes = 30,
            tonightHowToSleepTip = "调暗灯光并调低枕头 1cm。"
        )

        // Mid-morning: quiet, no alert
        assertNull(CoachTimePlanner.evaluateInAppAlert(LocalTime.of(10, 0), schedule))

        // 20 mins before caffeine cutoff
        val preCaffeine = CoachTimePlanner.evaluateInAppAlert(LocalTime.of(13, 40), schedule)
        assertNotNull(preCaffeine)
        assertEquals(InAppCoachAlertKind.CAFFEINE_CUTOFF_NEAR, preCaffeine!!.kind)
        assertTrue(preCaffeine.titleZh.contains("停茶和咖啡"))

        // 20 mins after caffeine cutoff
        val postCaffeine = CoachTimePlanner.evaluateInAppAlert(LocalTime.of(14, 20), schedule)
        assertNotNull(postCaffeine)
        assertEquals(InAppCoachAlertKind.CAFFEINE_CUTOFF_NEAR, postCaffeine!!.kind)
        assertTrue(postCaffeine.titleZh.contains("已过今日停茶"))

        // Early evening: quiet
        assertNull(CoachTimePlanner.evaluateInAppAlert(LocalTime.of(19, 0), schedule))

        // Wind-down window (22:25 -> 20 mins left)
        val windDown = CoachTimePlanner.evaluateInAppAlert(LocalTime.of(22, 25), schedule)
        assertNotNull(windDown)
        assertEquals(InAppCoachAlertKind.WIND_DOWN_SOON, windDown!!.kind)
        assertTrue(windDown.titleZh.contains("20 分钟"))

        // Exact bedtime (22:45) and past midnight (00:30) -> BEDTIME_NOW
        val atBedtime = CoachTimePlanner.evaluateInAppAlert(LocalTime.of(22, 45), schedule)
        assertNotNull(atBedtime)
        assertEquals(InAppCoachAlertKind.BEDTIME_NOW, atBedtime!!.kind)
        assertTrue(atBedtime.titleZh.contains("该睡觉啦"))

        val pastMidnight = CoachTimePlanner.evaluateInAppAlert(LocalTime.of(0, 30), schedule)
        assertNotNull(pastMidnight)
        assertEquals(InAppCoachAlertKind.BEDTIME_NOW, pastMidnight!!.kind)

        // Very late night (03:00): no longer nagging
        assertNull(CoachTimePlanner.evaluateInAppAlert(LocalTime.of(3, 0), schedule))
    }
}
