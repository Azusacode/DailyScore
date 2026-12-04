package com.dailyscore.app.ai

import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class DSAICommandTest {
    private val today = LocalDate.of(2026, 12, 4)
    private val refs = listOf(
        DSAIItemRef(
            ref = "a1",
            date = today,
            itemId = "u:1",
            title = "复习电磁学",
            start = LocalDateTime.of(2026, 12, 4, 14, 0),
            end = LocalDateTime.of(2026, 12, 4, 15, 30),
            kind = ItemKind.StudyTask,
        ),
        DSAIItemRef(
            ref = "a2",
            date = today.plusDays(1),
            itemId = "u:2",
            title = "背单词",
            start = null,
            end = null,
            kind = ItemKind.WordsTask,
        ),
    )

    @Test
    fun `parses add delete move update and drops invalid refs`() {
        val raw = """
            {
              "actions": [
                {"op": "add", "date": "2026-12-06", "title": "去健身", "kind": "gym", "start": "18:00", "place": "gym", "weight": 3},
                {"op": "delete", "ref": "a2"},
                {"op": "delete", "ref": "a99"},
                {"op": "move", "ref": "a1", "date": "2026-12-07"},
                {"op": "move", "ref": "a1", "date": "2026-12-04"},
                {"op": "update", "ref": "a1", "start": "16:00", "place": "cafe", "weight": 4}
              ]
            }
        """.trimIndent()
        val cmds = DSAICommand.parse(raw, refs, today)
        assertEquals(4, cmds.size)

        assertEquals(DSAICommand.Op.Add, cmds[0].op)
        assertEquals(LocalDate.of(2026, 12, 6), cmds[0].date)
        assertEquals("去健身", cmds[0].draft?.title)

        assertEquals(DSAICommand.Op.Delete, cmds[1].op)
        assertEquals("a2", cmds[1].target?.ref)

        assertEquals(DSAICommand.Op.Move, cmds[2].op)
        assertEquals(LocalDate.of(2026, 12, 7), cmds[2].date)

        assertEquals(DSAICommand.Op.Update, cmds[3].op)
        // Original duration was 90 minutes (14:00-15:30), so 16:00 -> 17:30
        assertEquals(LocalDateTime.of(2026, 12, 4, 16, 0), cmds[3].patch.start)
        assertEquals(LocalDateTime.of(2026, 12, 4, 17, 30), cmds[3].patch.end)
        assertEquals(PlaceKind.Cafe, cmds[3].patch.place)
        assertEquals(4.0, cmds[3].patch.weight ?: 0.0, 0.001)
    }

    @Test
    fun `update with no valid fields is dropped`() {
        val raw = """{"actions":[{"op":"update","ref":"a1"}]}"""
        assertTrue(DSAICommand.parse(raw, refs, today).isEmpty())
    }
}
