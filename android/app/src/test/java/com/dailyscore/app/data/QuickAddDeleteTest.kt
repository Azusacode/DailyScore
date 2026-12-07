package com.dailyscore.app.data

import com.dailyscore.app.model.ItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 随手记解析、删除记录（与 iOS QuickAddDeleteTests 对应） */
class QuickAddDeleteTest {
    private val day = LocalDate.of(2026, 12, 7)

    @Test
    fun `quick draft parses leading time`() {
        val timed = EditingRules.quickDraft("15:30 去邮局", day)!!
        assertEquals("去邮局", timed.title)
        assertEquals(day.atTime(15, 30), timed.start)
        assertEquals(day.atTime(16, 0), timed.end)
        assertEquals(ItemKind.Weekly, timed.kind)
        val anytime = EditingRules.quickDraft("  买牛奶 ", day)!!
        assertEquals("买牛奶", anytime.title)
        assertNull(anytime.start)
        assertEquals("晨跑", EditingRules.quickDraft("8：05 晨跑", day)!!.title)
        assertNull(EditingRules.quickDraft("   ", day))
        assertNull(EditingRules.quickDraft("25:00 不是时间", day)!!.start)
    }

    @Test
    fun `deleted ids round trip on the day record`() {
        val record = DayRecordEntity(date = "2026-12-07")
        val once = record.withDeleted("c:1").withDeleted("t:iw:8")
        assertEquals(setOf("c:1", "t:iw:8"), once.deletedIds)
        assertEquals(once, once.withDeleted("c:1"))                 // 重复删除不变
        assertTrue(record.deletedIds.isEmpty())
        assertFalse(once.deletedItemIds.contains(",,"))
    }
}
