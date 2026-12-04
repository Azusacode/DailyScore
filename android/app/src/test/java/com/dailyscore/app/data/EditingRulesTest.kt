// app/src/test/java/com/dailyscore/app/data/EditingRulesTest.kt
// 对照 iOS DayEditingTests 的编辑规则测试（纯 JVM，不依赖 Android 运行时）。
package com.dailyscore.app.data

import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class EditingRulesTest {
    private val day: LocalDate = LocalDate.of(2026, 12, 3)
    private fun at(h: Int, m: Int): LocalDateTime = day.atTime(h, m)

    private fun dayRecord(locked: Boolean) = DayRecordEntity(
        date = day.toString(),
        planLockedAt = if (locked) DSTime.toMillis(at(8, 0)) else null,
        suggestedWeight = 7.0,
    )

    private fun item(
        status: ItemStatus = ItemStatus.Pending,
        start: LocalDateTime = at(14, 40),
        kind: ItemKind = ItemKind.StudyTask,
        itemId: String = "t:jt:1",
    ) = PlannedItemEntity(
        dayDate = day.toString(),
        itemId = itemId,
        title = "考试A",
        kindRaw = kind.raw,
        placeRaw = PlaceKind.School.raw,
        start = DSTime.toMillis(start),
        end = DSTime.toMillis(start.plusMinutes(25)),
        weight = 5.0,
        estMinutes = 25,
        track = "jt",
        statusRaw = status.raw,
    )

    @Test
    fun unlockedCanEditAndDeleteButNotGiveUp() {
        val record = dayRecord(locked = false)
        val target = item()
        assertTrue(EditingRules.canEdit(target, record, at(12, 0)))
        assertTrue(EditingRules.canDelete(target, record))
        assertFalse(EditingRules.canGiveUp(target, record))
    }

    @Test
    fun lockedCanOnlyEditBeforeStart() {
        val record = dayRecord(locked = true)
        val target = item()
        assertTrue(EditingRules.canEdit(target, record, at(12, 0)))
        assertFalse(EditingRules.canEdit(target, record, at(14, 50)))
        assertFalse(EditingRules.canDelete(target, record))
        assertTrue(EditingRules.canGiveUp(target, record))
    }

    @Test
    fun finishedItemHasNoActions() {
        val record = dayRecord(locked = false)
        val target = item(status = ItemStatus.Done)
        assertFalse(EditingRules.canEdit(target, record, at(12, 0)))
        assertFalse(EditingRules.canDelete(target, record))
        assertFalse(EditingRules.canGiveUp(target, record))
    }

    @Test
    fun addCapsWeightAndKind() {
        // W4：权重范围改为 1～5（自建和网页排的项目相同），原来自建上限 3。
        assertEquals(5.0, EditingRules.cappedWeight(5.0), 0.0001)
        assertEquals(2.0, EditingRules.cappedWeight(2.0), 0.0001)
        val bad = runCatching { EditingRules.validate(DSItemDraft(title = "x", kind = ItemKind.Exam)) }
        assertTrue(bad.exceptionOrNull() is DSEditException)
        val empty = runCatching { EditingRules.validate(DSItemDraft(title = "  ")) }
        assertTrue(empty.exceptionOrNull() is DSEditException)
    }

    @Test
    fun validateTimes() {
        val words = EditingRules.validate(
            DSItemDraft(title = "单词", kind = ItemKind.WordsTask, start = at(9, 0), end = at(10, 0))
        )
        assertEquals(null, words.start)
        assertEquals(null, words.end)

        val badTime = runCatching {
            EditingRules.validate(DSItemDraft(title = "x", start = at(10, 0), end = at(9, 0)))
        }
        assertTrue(badTime.exceptionOrNull() is DSEditException)

        val filled = EditingRules.validate(
            DSItemDraft(title = "x", kind = ItemKind.StudyTask, start = at(9, 0), estMinutes = 45)
        )
        assertEquals(at(9, 45), filled.end)
    }

    @Test
    fun customIdPrefix() {
        assertTrue(EditingRules.isCustom(item(itemId = "u:abc")))
        assertFalse(EditingRules.isCustom(item(itemId = "t:jt:1")))
    }
}
