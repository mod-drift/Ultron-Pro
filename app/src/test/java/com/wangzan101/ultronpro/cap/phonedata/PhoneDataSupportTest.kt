package com.wangzan101.ultronpro.cap.phonedata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class PhoneDataSupportTest {
    /** parseTime takes the system time zone and temporarily changes it to a fixed time zone during testing. */
    private fun inZone(zone: String, block: (ZoneId) -> Unit) {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            block(ZoneId.of(zone))
        } finally {
            TimeZone.setDefault(original)
        }
    }

    private fun ms(local: String, zone: ZoneId) = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

    /** from and to give dates on the same day: the range is this whole day, and noon is inside. */
    @Test fun dateOnlyRangeOnOneDayCoversThatDay() = inZone("Asia/Shanghai") { zone ->
        val from = parseTime("2026-11-28")!!
        val to = parseTimeEnd("2026-11-28")!!
        assertEquals(ms("2026-11-28T00:00:00", zone), from)
        assertTrue("noon of 2026-11-28 is inside from..to", ms("2026-11-28T12:00:00", zone) in from..to)
        assertEquals("date-only end is the last millisecond of that day", ms("2026-11-29T00:00:00", zone) - 1, to)
        // Media library by seconds: the day in seconds is the day of 23:59:59
        assertEquals(ms("2026-11-28T23:59:59", zone) / 1000, to / 1000)
    }

    /** Spanning multiple days: 11-01 to 11-30 including all days 11-30. */
    @Test fun dateOnlyEndKeepsTheLastDayOfAMonthRange() = inZone("Asia/Shanghai") { zone ->
        val from = parseTime("2026-11-01")!!
        val to = parseTimeEnd(" 2026-11-30 ")!!
        assertTrue("2026-11-30 21:15 is inside from..to", ms("2026-11-30T21:15:00", zone) in from..to)
        assertTrue("2026-12-01 00:00 is outside from..to", ms("2026-12-01T00:00:00", zone) !in from..to)
    }

    /** The end point and timestamp with time are left as they are; if they are not recognized, they are still null. */
    @Test fun endWithATimeIsUnchanged() = inZone("Asia/Shanghai") { zone ->
        assertEquals(ms("2026-11-28T08:00:00", zone), parseTimeEnd("2026-11-28T08:00"))
        assertEquals(ms("2026-11-28T08:00:30", zone), parseTimeEnd("2026-11-28 08:00:30"))
        assertEquals(ms("2026-11-28T00:00:00", zone), parseTimeEnd("2026-11-28T00:00"))
        assertEquals(ms("2026-11-28T09:00:00", zone), parseTimeEnd("2026-11-28T08:00:00+07:00"))
        assertEquals(1795852800000L, parseTimeEnd("1795852800000"))
        assertEquals(1795852800000L, parseTimeEnd("1795852800"))
        for (v in listOf("2026-11-28T08:00", "2026-11-28 08:00:30", "2026-11-28T08:00:00+07:00", "1795852800000", "1795852800"))
            assertEquals(v, parseTime(v), parseTimeEnd(v))
        assertNull(parseTimeEnd(null))
        assertNull(parseTimeEnd("  "))
        assertNull(parseTimeEnd("next friday"))
    }

    /** Daylight saving time switching day length is 25 or 23 hours: the end point is still the last millisecond of the day, not 24 hours. */
    @Test fun dateOnlyEndFollowsDaylightSavingDays() = inZone("America/New_York") { zone ->
        // 2026-11-01 02:00 returns 01:00, 25 hours this day
        val autumn = parseTimeEnd("2026-11-01")!!
        assertEquals("end of the 25-hour day", ms("2026-11-02T00:00:00", zone) - 1, autumn)
        assertEquals(25 * 3_600_000L - 1, autumn - parseTime("2026-11-01")!!)
        assertTrue(ms("2026-11-01T23:30:00", zone) in parseTime("2026-10-31")!!..autumn)
        // 2026-03-08 02:00 jump to 03:00, 23 hours in this day
        val spring = parseTimeEnd("2026-03-08")!!
        assertEquals("end of the 23-hour day", ms("2026-03-09T00:00:00", zone) - 1, spring)
        assertEquals(23 * 3_600_000L - 1, spring - parseTime("2026-03-08")!!)
    }

    /** The all-day schedule is stored at UTC zero: it is read back according to the UTC date, and the negative time zone will not be different by one day. */
    @Test fun allDayCalendarTimeUsesTheStoredUtcDate() {
        val ms = java.time.Instant.parse("2026-06-01T00:00:00Z").toEpochMilli()
        inZone("America/New_York") {
            assertEquals("2026-06-01", calendarTime(ms, allDay = true))
            assertEquals("2026-05-31 20:00:00", calendarTime(ms, allDay = false))
        }
        inZone("Asia/Shanghai") {
            assertEquals("2026-06-01", calendarTime(ms, allDay = true))
        }
    }
}
