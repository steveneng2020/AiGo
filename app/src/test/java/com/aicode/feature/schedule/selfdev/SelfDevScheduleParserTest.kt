package com.aicode.feature.schedule.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SelfDevScheduleParserTest {

    private val zone = ZoneId.systemDefault()

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `relative delay computes next run`() {
        val now = millis(2026, 12, 15, 10, 0)
        assertEquals(now + 30 * 60_000L, SelfDevScheduleParser.nextRunAt("in 30m", now))
        assertEquals(now + 2 * 3_600_000L, SelfDevScheduleParser.nextRunAt("in 2h", now))
        assertEquals(now + 86_400_000L, SelfDevScheduleParser.nextRunAt("in 1d", now))
        assertNull(SelfDevScheduleParser.nextRunAt("in 0m", now))
    }

    @Test
    fun `absolute and day relative schedules`() {
        val now = millis(2026, 12, 15, 10, 0)
        val at = SelfDevScheduleParser.nextRunAt("at 2026-12-16 08:30", now)
        assertEquals(millis(2026, 12, 16, 8, 30), at)
        assertNull(SelfDevScheduleParser.nextRunAt("at 2026-12-15 09:00", now))
        val tomorrow = SelfDevScheduleParser.nextRunAt("tomorrow 08:00", now)
        assertEquals(millis(2026, 12, 16, 8, 0), tomorrow)
    }

    @Test
    fun `cron schedules next future minute and weekday`() {
        val now = millis(2026, 12, 15, 9, 0) // Tuesday
        val daily = SelfDevScheduleParser.nextRunAt("0 8 * * *", now)
        assertEquals(millis(2026, 12, 16, 8, 0), daily)

        val step = SelfDevScheduleParser.nextRunAt("*/15 * * * *", millis(2026, 12, 15, 10, 7))
        assertEquals(millis(2026, 12, 15, 10, 15), step)

        val weekdays = SelfDevScheduleParser.nextRunAt("0 9 * * 1-5", millis(2026, 12, 19, 10, 0)) // Saturday
        assertEquals(millis(2026, 12, 21, 9, 0), weekdays)
    }

    @Test
    fun `invalid cron is rejected`() {
        assertNotNull(SelfDevScheduleParser.validate("", 0L))
        assertNotNull(SelfDevScheduleParser.validate("61 * * * *", 0L))
        assertNotNull(SelfDevScheduleParser.validate("0 8 * *", 0L))
        assertNull(SelfDevScheduleParser.validate("0 8 * * *", millis(2026, 12, 15, 9, 0)))
        assertEquals(5, "0 8 * * *".split(" ").size)
    }

    @Test
    fun `cron prefix is accepted`() {
        val now = millis(2026, 12, 15, 9, 0)
        assertEquals("0 8 * * *", SelfDevScheduleParser.normalize("cron 0 8 * * *"))
        assertEquals(millis(2026, 12, 16, 8, 0), SelfDevScheduleParser.nextRunAt("cron 0 8 * * *", now))
        assertNull(SelfDevScheduleParser.validate("cron 0 8 * * *", now))
    }

    @Test
    fun `one shot classification`() {
        assertEquals(true, SelfDevScheduleParser.isOneShot("in 10m"))
        assertEquals(true, SelfDevScheduleParser.isOneShot("at 2026-12-16 08:00"))
        assertEquals(true, SelfDevScheduleParser.isOneShot("tomorrow 08:00"))
        assertEquals(false, SelfDevScheduleParser.isOneShot("0 8 * * *"))
    }

    @Test
    fun `chinese natural language schedules normalize`() {
        val now = millis(2026, 12, 15, 9, 0) // Tuesday
        assertEquals(millis(2026, 12, 16, 8, 0), SelfDevScheduleParser.nextRunAt("每天 08:00", now))
        assertEquals(millis(2026, 12, 21, 9, 30), SelfDevScheduleParser.nextRunAt("每周一 09:30", now))
        assertEquals(millis(2026, 12, 16, 9, 0), SelfDevScheduleParser.nextRunAt("工作日 09:00", now))
        assertEquals(millis(2026, 12, 15, 9, 30), SelfDevScheduleParser.nextRunAt("30 分钟后", now))
        assertEquals(millis(2026, 12, 15, 9, 15), SelfDevScheduleParser.nextRunAt("每 15 分钟", now))
        assertEquals(millis(2026, 12, 16, 8, 0), SelfDevScheduleParser.nextRunAt("明天 08:00", now))
        assertEquals(millis(2027, 1, 1, 8, 0), SelfDevScheduleParser.nextRunAt("每月 1 号 08:00", now))
        assertEquals(true, SelfDevScheduleParser.isOneShot("30 分钟后"))
        assertEquals(false, SelfDevScheduleParser.isOneShot("每天 08:00"))
    }
}
