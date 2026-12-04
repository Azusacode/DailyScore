package com.dailyscore.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class DSMonthMarksTest {
    private val sampleSnapshot = """
        {
          "version": 4,
          "events": [
            {"date": "2026-12-05", "end": "2026-12-07", "kind": "holiday", "title": "小长假"},
            {"date": "2026-12-10", "end": "", "kind": "exam", "title": "量子力学考试"},
            {"date": "2026-12-09", "end": "", "kind": "exam", "title": "試験準備"}
          ],
          "weeks": {
            "2026-11-30": {
              "rows": [
                {
                  "cells": ["高数", "", "物理考试", "", "", "", ""],
                  "tags": ["", "", "red", "", "", "", ""]
                }
              ]
            }
          },
          "rules": [
            {
              "kind": "work",
              "freq": "weekly",
              "days": [0, 4],
              "from": "2026-12-01",
              "until": "2026-12-20",
              "skip": ["2026-12-04"]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `holiday range marks all days within start and end`() {
        val marks = DSMonthMarks.marks(YearMonth.of(2026, 12), sampleSnapshot)
        assertTrue(marks[LocalDate.of(2026, 12, 5)]?.holiday == true)
        assertTrue(marks[LocalDate.of(2026, 12, 6)]?.holiday == true)
        assertTrue(marks[LocalDate.of(2026, 12, 7)]?.holiday == true)
        assertFalse(marks[LocalDate.of(2026, 12, 8)]?.holiday == true)
    }

    @Test
    fun `exam excludes preparation events and includes red exam class cells`() {
        val marks = DSMonthMarks.marks(YearMonth.of(2026, 12), sampleSnapshot)
        assertFalse(marks[LocalDate.of(2026, 12, 9)]?.exam == true)
        assertTrue(marks[LocalDate.of(2026, 12, 10)]?.exam == true)
        assertEquals(listOf("量子力学考试"), marks[LocalDate.of(2026, 12, 10)]?.titles)
        // 2026-12-02 is Wednesday (weekday=2) in week 2026-11-30
        assertTrue(marks[LocalDate.of(2026, 12, 2)]?.exam == true)
        // 2026-11-30 is Monday (weekday=0) with "高数"
        val monday = DSMonthMarks.mark(LocalDate.of(2026, 11, 30), sampleSnapshot)
        assertTrue(monday.classes)
    }

    @Test
    fun `work rule respects days from until and skip`() {
        // 2026-11-30 is before "from" (2026-12-01) -> no work
        assertFalse(DSMonthMarks.mark(LocalDate.of(2026, 11, 30), sampleSnapshot).work)
        // 2026-12-04 is Friday (weekday=4) but in skip -> no work
        assertFalse(DSMonthMarks.mark(LocalDate.of(2026, 12, 4), sampleSnapshot).work)
        // 2026-12-07 is Monday (weekday=0) -> work + holiday
        val dec7 = DSMonthMarks.mark(LocalDate.of(2026, 12, 7), sampleSnapshot)
        assertTrue(dec7.work)
        assertTrue(dec7.holiday)
        // 2026-12-21 is after until (2026-12-20) -> no work
        assertFalse(DSMonthMarks.mark(LocalDate.of(2026, 12, 21), sampleSnapshot).work)
    }
}
