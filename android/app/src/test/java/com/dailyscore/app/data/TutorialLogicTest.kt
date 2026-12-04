// app/src/test/java/com/dailyscore/app/data/TutorialLogicTest.kt
package com.dailyscore.app.data

import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.PlaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialLogicTest {
    private class MemoryStore(var flag: Boolean = false) : TutorialStore {
        override fun isDone(): Boolean = flag
        override fun setDone(done: Boolean) { flag = done }
    }

    private fun guideItem(weight: Double = 0.0) = PlannedItemEntity(
        id = 1,
        dayDate = "2026-12-03",
        itemId = "guide:abc",
        title = "背单词",
        kindRaw = ItemKind.WordsTask.raw,
        placeRaw = PlaceKind.Any.raw,
        weight = weight,
    )

    private fun day(locked: Boolean) = DayRecordEntity(
        date = "2026-12-03",
        planLockedAt = if (locked) 1L else null,
        suggestedWeight = 7.0,
    )

    @Test
    fun guideItemIsNotScoredAndDeletableAfterLock() {
        val item = guideItem()
        assertTrue(Tutorial.isTutorial(item))
        assertFalse(item.isScored)
        assertTrue(EditingRules.canDelete(item, day(locked = true)))
        assertFalse(EditingRules.canGiveUp(item, day(locked = true)))
        assertTrue(EditingRules.canDelete(item, day(locked = false)))
    }

    @Test
    fun followsStepOrder() {
        val store = MemoryStore()
        val controller = TutorialController(store)
        assertTrue(controller.startIfNeeded())
        assertEquals(TutorialStep.Welcome, controller.step.value)
        controller.welcomeAcknowledged()
        assertEquals(TutorialStep.TapAdd, controller.step.value)
        controller.tapAdd()
        assertEquals(TutorialStep.EditForm, controller.step.value)
        controller.formCancelled()
        assertEquals(TutorialStep.TapAdd, controller.step.value)
        controller.tapAdd()
        controller.formSaved()
        assertEquals(TutorialStep.Card, controller.step.value)
        controller.cardAcknowledged()
        assertEquals(TutorialStep.Delete, controller.step.value)
        controller.didDeleteGuideItem()
        assertEquals(TutorialStep.Rules, controller.step.value)
        controller.next(hasIelts = false)
        assertEquals(TutorialStep.Calendar, controller.step.value)
        controller.next(hasIelts = false)
        assertEquals(TutorialStep.AiPlan, controller.step.value)
        controller.next(hasIelts = false)
        assertTrue(store.flag)
        assertFalse(controller.active.value)
    }

    @Test
    fun includesIeltsStepWhenHasIeltsIsTrue() {
        val store = MemoryStore()
        val controller = TutorialController(store)
        controller.startIfNeeded()
        controller.welcomeAcknowledged()
        controller.tapAdd()
        controller.formSaved()
        controller.next(hasIelts = true)
        controller.didDeleteGuideItem()
        assertEquals(TutorialStep.Rules, controller.step.value)
        controller.next(hasIelts = true)
        assertEquals(TutorialStep.Calendar, controller.step.value)
        controller.next(hasIelts = true)
        assertEquals(TutorialStep.AiPlan, controller.step.value)
        controller.next(hasIelts = true)
        assertEquals(TutorialStep.Ielts, controller.step.value)
        controller.next(hasIelts = true)
        assertTrue(store.flag)
        assertFalse(controller.active.value)
    }

    @Test
    fun skipCleansUpAndWritesDone() {
        val store = MemoryStore()
        val controller = TutorialController(store)
        var cleaned = 0
        controller.startIfNeeded()
        controller.skip { cleaned += 1; 2 }
        assertEquals(1, cleaned)
        assertTrue(store.flag)
        assertFalse(controller.active.value)
    }

    @Test
    fun restartReturnsToWelcome() {
        val store = MemoryStore(flag = true)
        val controller = TutorialController(store)
        controller.restart()
        assertEquals(TutorialStep.Welcome, controller.step.value)
        assertTrue(controller.active.value)
        assertFalse(store.flag)
    }

    @Test
    fun launchCleanupOnlyWhenInactive() {
        val controller = TutorialController(MemoryStore())
        var cleaned = 0
        controller.cleanupOnLaunch { cleaned += 1; 0 }
        assertEquals(1, cleaned)
        controller.startIfNeeded()
        controller.cleanupOnLaunch { cleaned += 1; 0 }
        assertEquals(1, cleaned)
    }
}
