// app/src/test/java/com/dailyscore/app/data/CopyDatesTest.kt
// 对照 iOS DailyScoreTests/CopyToDaysTests.swift：快捷复制日期的纯函数测试。
package com.dailyscore.app.data

import com.dailyscore.app.ui.DSCopyDates
import com.dailyscore.app.ui.DSQuickCopy
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CopyDatesTest {
    /** 2026-12-03 是周四。 */
    private val now: LocalDate = LocalDate.of(2026, 12, 3)

    private fun day(offset: Long): LocalDate = now.plusDays(offset)

    @Test
    fun nextDaysStartsTomorrow() {
        val days = DSCopyDates.nextDays(from = now)
        assertEquals(14, days.size)
        assertEquals(day(1), days.first())
        assertEquals(day(14), days.last())
    }

    @Test
    fun tomorrowQuick() {
        assertEquals(listOf(day(1)), DSCopyDates.quickDates(DSQuickCopy.Tomorrow, from = now))
    }

    @Test
    fun restOfWorkdaysFromThursday() {
        // 周四之后的剩余工作日：周五。
        assertEquals(listOf(day(1)), DSCopyDates.quickDates(DSQuickCopy.RestOfWorkdays, from = now))
    }

    @Test
    fun restOfWorkdaysFromMonday() {
        val monday = LocalDate.of(2026, 11, 30)
        fun m(offset: Long): LocalDate = monday.plusDays(offset)
        val dates = DSCopyDates.quickDates(DSQuickCopy.RestOfWorkdays, from = monday)
        assertEquals(listOf(m(1), m(2), m(3), m(4)), dates)
    }

    @Test
    fun nextWeekSameDay() {
        assertEquals(listOf(day(7)), DSCopyDates.quickDates(DSQuickCopy.NextWeekSameDay, from = now))
    }

    @Test
    fun weeklySameDayFourWeeks() {
        assertEquals(
            listOf(day(7), day(14), day(21), day(28)),
            DSCopyDates.quickDates(DSQuickCopy.WeeklySameDay, from = now),
        )
    }

    @Test
    fun labelFormat() {
        assertEquals("12/4 周五", DSCopyDates.label(day(1)))
    }
}
