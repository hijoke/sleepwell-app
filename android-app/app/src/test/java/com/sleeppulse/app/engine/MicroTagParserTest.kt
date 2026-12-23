package com.sleeppulse.app.engine

import com.sleeppulse.app.domain.model.StandardTagType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MicroTagParserTest {

    private val date = LocalDate.of(2026, 12, 22)
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `parses mixed single-line Chinese memo into structured tags and timestamps`() {
        val tags = MicroTagParser.parseLine("15:30 冰美式 21点吃撑 换低枕", date, zone)

        assertEquals(3, tags.size)

        assertEquals("15:30", tags[0].eventTime)
        assertEquals(StandardTagType.CAFFEINE, tags[0].tagType)

        assertEquals("21:00", tags[1].eventTime)
        assertEquals(StandardTagType.LATE_HEAVY_MEAL, tags[1].tagType)

        assertNull(tags[2].eventTime)
        assertEquals(StandardTagType.PILLOW_CHANGE, tags[2].tagType)
    }

    @Test
    fun `handles afternoon and evening Chinese clock prefixes and punctuation`() {
        val tags = MicroTagParser.parseLine("下午3点半拿铁，晚上9点喝红酒；鼻塞空调干燥", date, zone)

        assertEquals(3, tags.size)
        assertEquals("15:30", tags[0].eventTime)
        assertEquals(StandardTagType.CAFFEINE, tags[0].tagType)

        assertEquals("21:00", tags[1].eventTime)
        assertEquals(StandardTagType.ALCOHOL, tags[1].tagType)

        assertNull(tags[2].eventTime)
        assertEquals(StandardTagType.NASAL_CONGESTION_DRY, tags[2].tagType)
    }
}
