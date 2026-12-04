package com.dailyscore.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class DSRepeatDatesTest {
    private val today = LocalDate.of(2026, 12, 4) // Friday

    @Test
    fun `none returns empty`() {
        assertTrue(
            DSRepeatDates.targetDates(today, today.plusWeeks(4), DSRepeatKind.None, today = today).isEmpty(),
        )
    }

    @Test
    fun `daily caps at 21 days from today`() {
        val dates = DSRepeatDates.targetDates(
            startDate = today,
            untilDate = today.plusWeeks(4),
            kind = DSRepeatKind.Daily,
            today = today,
        )
        assertEquals(21, dates.size)
        assertEquals(today.plusDays(1), dates.first())
        assertEquals(today.plusDays(21), dates.last())
    }

    @Test
    fun `workdays skips saturday and sunday`() {
        val dates = DSRepeatDates.targetDates(
            startDate = today, // Dec 4 (Fri)
            untilDate = today.plusDays(5), // Dec 9 (Wed)
            kind = DSRepeatKind.Workdays,
            today = today,
        )
        // Dec 7 (Mon), Dec 8 (Tue), Dec 9 (Wed)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9)),
            dates,
        )
    }

    @Test
    fun `weekly days filters selected weekdays`() {
        val dates = DSRepeatDates.targetDates(
            startDate = today,
            untilDate = today.plusDays(14),
            kind = DSRepeatKind.WeeklyDays,
            weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            today = today,
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 14),
                LocalDate.of(2026, 12, 16),
            ),
            dates,
        )
    }
}
