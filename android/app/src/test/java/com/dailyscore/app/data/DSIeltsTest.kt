package com.dailyscore.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DSIeltsTest {
    // 测试自带的小数据（不读 assets 里的个人计划，公开版也能跑）：2820 词、每天 20 词，第 1～7 天已完成
    private val tracks = """{"ielts":{"words":2820,"daily":20}}"""
    private val snapshot = """{"taskDone":{"iw:1":"2026-11-16","iw:2":"2026-11-16","iw:3":"2026-11-17",
        "iw:4":"2026-11-18","iw:5":"2026-11-19","iw:6":"2026-11-20","iw:7":"2026-11-21"}}"""

    @Test
    fun `seven done days shows day 8 of 141 with 134 days remaining`() {
        val p = DSIeltsWords.progress(
            tracksJson = tracks,
            snapshotJson = snapshot,
            appTaskDone = emptyMap(),
            manualDoneThrough = 0,
        )
        assertEquals(2820, p.totalWords)
        assertEquals(20, p.dailyWords)
        assertEquals(141, p.totalDays)
        assertEquals(7, p.doneDays)
        assertEquals(8, p.currentDay)
        assertEquals(134, p.remainingDays)
        assertFalse(p.finished)
    }

    @Test
    fun `appTaskDone and manualDoneThrough advance consecutive progress`() {
        val p = DSIeltsWords.progress(
            tracksJson = tracks,
            snapshotJson = snapshot,
            appTaskDone = mapOf("iw:8" to "2026-12-04", "iw:10" to "2026-12-04"),
            manualDoneThrough = 9,
        )
        // 1..7 (snapshot) + 8 (app) + 9 (manual) + 10 (app) -> consecutive 10
        assertEquals(10, p.doneDays)
        assertEquals(11, p.currentDay)
        assertEquals(131, p.remainingDays)
    }

    @Test
    fun `manualTaskDone maps iw 1 through n to yesterday`() {
        val today = LocalDate.of(2026, 12, 4)
        val map = DSIeltsWords.manualTaskDone(3, today)
        assertEquals(
            mapOf("iw:1" to "2026-12-03", "iw:2" to "2026-12-03", "iw:3" to "2026-12-03"),
            map,
        )
        assertTrue(DSIeltsWords.manualTaskDone(0, today).isEmpty())
    }
}
