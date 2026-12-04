package com.dailyscore.app.health

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ManualSleepBedtimeTest {
    private val today = LocalDate.of(2026, 12, 4)

    @Test
    fun `evening hour resolves to previous day`() {
        assertEquals(LocalDateTime.of(2026, 12, 3, 23, 30), resolveBedtime(today, 23, 30))
        assertEquals(LocalDateTime.of(2026, 12, 3, 18, 0), resolveBedtime(today, 18, 0))
    }

    @Test
    fun `after midnight hour resolves to today`() {
        assertEquals(LocalDateTime.of(2026, 12, 4, 1, 0), resolveBedtime(today, 1, 0))
        assertEquals(LocalDateTime.of(2026, 12, 4, 0, 15), resolveBedtime(today, 0, 15))
        assertEquals(LocalDateTime.of(2026, 12, 4, 6, 0), resolveBedtime(today, 6, 30))
    }

    @Test
    fun `bedtime hours include 18 to 23 and 0 to 6`() {
        assertEquals(listOf(18, 19, 20, 21, 22, 23, 0, 1, 2, 3, 4, 5, 6), BEDTIME_HOURS)
        assertEquals(listOf(0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55), BEDTIME_MINUTES)
    }
}
