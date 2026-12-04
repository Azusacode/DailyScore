package com.dailyscore.app.ai

import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class DSPlanDraftTest {
    private val today = LocalDate.of(2026, 12, 4)

    @Test
    fun `parse filters past, over 60 days, and empty titles`() {
        val raw = """
            {
              "items": [
                {"date": "2026-12-03", "title": "昨天", "kind": "weekly"},
                {"date": "2027-02-10", "title": "太远", "kind": "weekly"},
                {"date": "2026-12-04", "title": "   ", "kind": "weekly"},
                {"date": "2026-12-05", "title": "复习电磁学", "kind": "studyTask", "start": "15:00", "end": null, "place": "cafe", "weight": 8}
              ]
            }
        """.trimIndent()
        val parsed = DSPlanDraft.parse(raw, today)
        assertEquals(1, parsed.size)
        val item = parsed.first()
        assertEquals(LocalDate.of(2026, 12, 5), item.date)
        assertEquals("复习电磁学", item.draft.title)
        assertEquals(ItemKind.StudyTask, item.draft.kind)
        assertEquals(PlaceKind.Cafe, item.draft.place)
        assertEquals(5.0, item.draft.weight, 0.001)
        assertEquals(LocalDateTime.of(2026, 12, 5, 15, 0), item.draft.start)
        assertEquals(LocalDateTime.of(2026, 12, 5, 16, 0), item.draft.end)
    }

    @Test
    fun `wordsTask strips start and end and sorts by date then start`() {
        val raw = """
            {
              "items": [
                {"date": "2026-12-06", "title": "背单词", "kind": "wordsTask", "start": "20:00", "end": "20:30", "place": "home"},
                {"date": "2026-12-04", "title": "晨跑", "kind": "gym", "start": "07:00", "end": "07:45", "place": "outdoor", "weight": 3},
                {"title": "默认今天", "kind": "unknownKind"}
              ]
            }
        """.trimIndent()
        val parsed = DSPlanDraft.parse(raw, today)
        assertEquals(3, parsed.size)
        assertEquals("晨跑", parsed[0].draft.title)
        assertEquals(PlaceKind.Outdoor, parsed[0].draft.place)
        assertEquals("默认今天", parsed[1].draft.title)
        assertEquals(today, parsed[1].date)
        assertEquals(ItemKind.Weekly, parsed[1].draft.kind)
        assertEquals("背单词", parsed[2].draft.title)
        assertNull(parsed[2].draft.start)
        assertNull(parsed[2].draft.end)
    }

    @Test
    fun `invalid json returns empty list`() {
        assertTrue(DSPlanDraft.parse("not json", today).isEmpty())
    }
}
