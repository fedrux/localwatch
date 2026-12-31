package org.localwatch.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TimeUtilTest {
    @Test
    fun `normalizes date only input`() {
        assertEquals("2026-12-01T00:00:00", TimeUtil.normalizeTs("2026-12-01"))
    }

    @Test
    fun `normalizes space separated datetime`() {
        assertEquals("2026-12-01T08:30:00", TimeUtil.normalizeTs(" 2026-12-01 08:30:00 "))
    }

    @Test
    fun `accepts fractional seconds`() {
        assertEquals("2026-12-01T08:30:00", TimeUtil.normalizeTs("2026-12-01T08:30:00.987"))
    }

    @Test
    fun `rejects garbage and empty input`() {
        assertThrows(IllegalArgumentException::class.java) { TimeUtil.normalizeTs("not-a-date") }
        assertThrows(IllegalArgumentException::class.java) { TimeUtil.normalizeTs("   ") }
    }

    @Test
    fun `converts epoch seconds with pinned offset`() {
        assertEquals("2026-01-01T01:00:00", TimeUtil.epochToTs(1_767_225_600.0, 60))
    }

    @Test
    fun `converts epoch milliseconds with pinned offset`() {
        assertEquals("2026-01-01T01:00:00", TimeUtil.epochToTs(1_767_225_600_000.0, 60))
    }

    @Test
    fun `converts epoch with zero offset`() {
        assertEquals("2026-01-01T00:00:00", TimeUtil.epochToTs(1_767_225_600.0, 0))
    }

    @Test
    fun `computes minutes between timestamps`() {
        assertEquals(30.0, TimeUtil.minutesBetween("2026-12-01T23:00:00", "2026-12-01T23:30:00"))
        assertEquals(-15.0, TimeUtil.minutesBetween("2026-12-01T23:30:00", "2026-12-01T23:15:00"))
    }
}
