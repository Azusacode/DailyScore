// app/src/test/java/com/dailyscore/app/data/DayPlanningTest.kt
// 对照 iOS DailyScoreTests/DayPlanningTests.swift：作息目标、权重 1～5、提前规划
// （未来的天、复制）、导入重排保留自建项目、提醒每天排一次。全部用 JVM 内存实现。
package com.dailyscore.app.data

import com.dailyscore.app.model.DSSleepGoal
import com.dailyscore.app.model.DayPlan
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import com.dailyscore.app.model.PlanItem
import com.dailyscore.app.model.ScoringDayInput
import com.dailyscore.app.model.ScoringRules
import com.dailyscore.app.scoring.ScoringEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class DayPlanningTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 3)   // 周四
    private fun day(offset: Long): LocalDate = today.plusDays(offset)

    // ---------- 内存版 DayPlanningStore（替代 SwiftData） ----------

    private class FakeStore(
        var plan: (LocalDate, LocalDate) -> DayPlan = { _, _ -> DayPlan(emptyList(), emptySet()) },
    ) : DayPlanningStore {
        private val days = linkedMapOf<String, DayRecordEntity>()
        private val items = mutableListOf<PlannedItemEntity>()
        private var nextId = 1L
        val changes = mutableListOf<String>()

        override suspend fun fetchPlanningDay(date: LocalDate): DayRecordEntity? =
            days[DSTime.dateKey(date)]

        override suspend fun ensurePlanningDay(date: LocalDate, today: LocalDate): DayRecordEntity {
            fetchPlanningDay(date)?.let { return it }
            val built = plan(date, today)
            val suggested = built.items.filter { it.kind != ItemKind.Notice }.sumOf { it.weight }
            val record = DayRecordEntity(date = DSTime.dateKey(date), suggestedWeight = suggested)
            days[record.date] = record
            for (item in built.items) {
                insertPlanningItem(DayPlanning.entityFor(date, item, built.doneIds.contains(item.id)))
            }
            return record
        }

        override suspend fun planningItems(day: DayRecordEntity): List<PlannedItemEntity> =
            items.filter { it.dayDate == day.date }
                .sortedWith(compareBy({ it.start ?: Long.MAX_VALUE }, { it.itemId }))

        override suspend fun planningDays(): List<DayRecordEntity> = days.values.toList()

        override suspend fun insertPlanningItem(item: PlannedItemEntity): Long {
            val id = nextId++
            items += item.copy(id = id)
            return id
        }

        override suspend fun updatePlanningItem(item: PlannedItemEntity) {
            val index = items.indexOfFirst { it.id == item.id }
            if (index >= 0) items[index] = item
        }

        override suspend fun deletePlanningItem(item: PlannedItemEntity) {
            items.removeAll { it.id == item.id }
        }

        override suspend fun updatePlanningDay(day: DayRecordEntity) {
            days[day.date] = day
            changes += day.date
        }

        override suspend fun planFor(date: LocalDate, today: LocalDate): DayPlan = plan(date, today)

        override fun notifyPlanningChanged(dateKey: String) {
            changes += dateKey
        }

        /** 生成某天的记录（对应 iOS DayEditingTests.makeDay）。 */
        suspend fun seed(
            date: LocalDate,
            planItems: List<PlanItem>,
            locked: Boolean = false,
        ): DayRecordEntity {
            plan = { target, _ ->
                if (target == date) DayPlan(planItems, emptySet()) else DayPlan(emptyList(), emptySet())
            }
            var record = ensurePlanningDay(date, date)
            if (locked) {
                record = record.copy(planLockedAt = DSTime.toMillis(date.atTime(8, 0)))
                updatePlanningDay(record)
            }
            return record
        }
    }

    private class MemoryReminderStore : ReminderDayStore {
        var value: String? = null
        override fun lastScheduledDay(): String? = value
        override fun setLastScheduledDay(dayKey: String) {
            value = dayKey
        }
    }

    // ---------- 测试数据 ----------

    private fun planItem(
        id: String,
        title: String,
        kind: ItemKind,
        start: LocalDateTime?,
        end: LocalDateTime?,
        weight: Double,
        place: PlaceKind = PlaceKind.School,
    ) = PlanItem(
        id = id,
        title = title,
        kind = kind,
        start = start,
        end = end,
        place = place,
        weight = weight,
        estMinutes = if (kind == ItemKind.StudyTask) 25 else null,
        track = if (kind == ItemKind.StudyTask) "jt" else null,
        strongAlert = false,
    )

    private fun basePlan(date: LocalDate): List<PlanItem> = listOf(
        planItem("c:1", "课", ItemKind.ClassSession, date.atTime(13, 0), date.atTime(14, 30), 2.0),
        planItem("t:jt:1", "考试A", ItemKind.StudyTask, date.atTime(14, 40), date.atTime(15, 5), 5.0),
    )

    private fun draftOf(item: PlannedItemEntity, weight: Double = item.weight): DSItemDraft = DSItemDraft(
        title = item.title,
        kind = item.kind,
        start = item.startAt(),
        end = item.endAt(),
        place = item.place,
        weight = weight,
        estMinutes = item.estMinutes,
    )

    // ---------- 作息目标 ----------

    @Test
    fun sleepGoalShiftsTiers() {
        val goal = DSSleepGoal(bedtimeMinutes = -60, durationMinutes = 480)   // 23:00、8 小时
        val rules = ScoringRules.standard.with(goal)
        assertEquals(listOf(-60, -30, 0), rules.bedtimeTiers.map { it.threshold })
        assertEquals(listOf(480, 420, 360), rules.durationTiers.map { it.threshold })
        assertEquals(10.0, rules.sleepMax, 0.0001)
        assertEquals(100.0, rules.morningMax + rules.sleepMax + rules.tasksMax, 0.0001)
        assertEquals("23:00", goal.bedtimeText)
    }

    @Test
    fun sleepGoalScoring() {
        val dayStart = today.atStartOfDay()
        val rules = ScoringRules.standard.with(DSSleepGoal(bedtimeMinutes = -60, durationMinutes = 480))

        fun input(bedMinutes: Int, asleep: Int): ScoringDayInput = ScoringDayInput(
            date = today,
            planLockedAt = null,
            suggestedWeight = 0.0,
            items = emptyList(),
            screenTimePenalty = 0,
        )

        // 只取作息分：总分 − 早间分 − 任务分（空计划给满 80）。
        fun sleepPoints(bedMinutes: Int, asleep: Int, scoringRules: ScoringRules = rules): Double {
            val result = ScoringEngine.score(
                input(bedMinutes, asleep),
                scoringRules,
                sleepStart = dayStart.plusMinutes(bedMinutes.toLong()),
                asleepMinutes = asleep,
            )
            return result.total - result.morning - result.taskPoints
        }

        assertEquals(10.0, sleepPoints(-70, 490), 0.0001)   // 22:50 睡、8h10m
        assertEquals(4.0, sleepPoints(-20, 430), 0.0001)    // 晚 40 分 1 + 少 50 分 3
        assertEquals(6.0, sleepPoints(-40, 430), 0.0001)    // 晚 20 分 3 + 少 50 分 3
        assertEquals(0.0, sleepPoints(10, 300), 0.0001)     // 晚 70 分、5 小时
        // 出厂标准不变：24:00 / 7 小时。
        assertEquals(10.0, sleepPoints(-10, 425, ScoringRules.standard), 0.0001)
    }

    // ---------- 权重 ----------

    @Test
    fun builtInWeightEditableBeforeLock() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        val record = store.seed(today, basePlan(today), locked = false)
        val course = store.planningItems(record).first { it.itemId == "c:1" }
        assertTrue(EditingRules.canEditWeight(course, record))

        // 网页排的项目也能把权重改到 5，但类型仍然是课程。
        val updated = EditingRules.applyUpdate(course, draftOf(course, 5.0), record, today.atTime(1, 0))
        assertEquals(5.0, updated.weight, 0.0001)
        assertEquals(ItemKind.ClassSession, updated.kind)

        // 超过 5 会被夹到 5。
        val capped = EditingRules.applyUpdate(course, draftOf(course, 9.0), record, today.atTime(1, 0))
        assertEquals(5.0, capped.weight, 0.0001)
        // 分母下限仍按网页原始权重记录（2 + 5 = 7）。
        assertEquals(7.0, record.suggestedWeight, 0.0001)
    }

    @Test
    fun customWeightUpToFiveAndLockedFrozen() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        val unlocked = store.seed(today, basePlan(today), locked = false)
        val item = EditingRules.buildCustomItem(
            unlocked.date,
            DSItemDraft(title = "刷题", kind = ItemKind.StudyTask, weight = 5.0),
        )
        assertEquals(5.0, item.weight, 0.0001)

        val lockedStore = FakeStore()
        val locked = lockedStore.seed(today, basePlan(today), locked = true)
        val course = lockedStore.planningItems(locked).first { it.itemId == "c:1" }
        assertFalse(EditingRules.canEditWeight(course, locked))
        val frozen = EditingRules.applyUpdate(course, draftOf(course, 1.0), locked, today.atTime(9, 0))
        assertEquals(2.0, frozen.weight, 0.0001)
    }

    // ---------- 未来的天 ----------

    @Test
    fun rolesAndPlanningRange() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        assertEquals(DSDayRole.Past, DayPlanning.role(day(-1), today))
        assertEquals(DSDayRole.Today, DayPlanning.role(day(0), today))
        assertEquals(DSDayRole.Future, DayPlanning.role(day(3), today))
        assertNull(DayPlanning.dayForPlanning(store, day(-2), today))
        assertNull(DayPlanning.dayForPlanning(store, day(30), today))

        val future = DayPlanning.dayForPlanning(store, day(2), today)
        assertNotNull(future)
        val futureRecord = future!!
        assertNull(futureRecord.planLockedAt)
        assertTrue(DayPlanning.canPlan(futureRecord, today))
        assertFalse(DayPlanning.canCheckIn(futureRecord, today))

        val week = DayPlanning.weekDays(today)
        assertEquals(7, week.size)
        assertEquals(java.time.DayOfWeek.MONDAY, week[0].dayOfWeek)   // 周一开始
    }

    @Test
    fun copyItemToOtherDays() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        val todayRecord = store.ensurePlanningDay(today, today)
        val source = EditingRules.buildCustomItem(
            todayRecord.date,
            DSItemDraft(
                title = "图书馆复习",
                kind = ItemKind.StudyTask,
                start = today.atTime(19, 0),
                end = today.atTime(20, 30),
                place = PlaceKind.School,
                weight = 4.0,
            ),
        )
        store.insertPlanningItem(source)

        val copied = DayPlanning.copyItem(
            store,
            todayRecord,
            source,
            listOf(day(1), day(2), day(-1), day(0), day(2)),
            today,
        )
        assertEquals(2, copied)   // 过去的天、当天本身、重复的日期都跳过

        val tomorrow = store.fetchPlanningDay(day(1))!!
        val copy = store.planningItems(tomorrow).first { it.title == "图书馆复习" }
        assertTrue(copy.itemId.startsWith("u:"))
        assertEquals(4.0, copy.weight, 0.0001)
        assertEquals(PlaceKind.School, copy.place)
        assertEquals(ItemKind.StudyTask, copy.kind)
        assertEquals(19, copy.startAt()!!.hour)
        assertEquals(day(1), copy.startAt()!!.toLocalDate())

        // 再复制一次不会重复。
        assertEquals(0, DayPlanning.copyItem(store, todayRecord, source, listOf(day(1)), today))
    }

    @Test
    fun copyBuiltInClassBecomesWeekly() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        val record = store.seed(today, basePlan(today), locked = false)
        val course = store.planningItems(record).first { it.itemId == "c:1" }
        val tomorrow = day(1)
        assertEquals(1, DayPlanning.copyItem(store, record, course, listOf(tomorrow), today))
        val copy = store.planningItems(store.fetchPlanningDay(tomorrow)!!).first { it.title == "课" }
        assertEquals(ItemKind.Weekly, copy.kind)
    }

    // ---------- 导入重排 ----------

    @Test
    fun regenerateKeepsCustomItems() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        val planItems = basePlan(day(2))
        store.plan = { target, _ ->
            if (target == day(2)) DayPlan(planItems, emptySet()) else DayPlan(emptyList(), emptySet())
        }
        val future = DayPlanning.dayForPlanning(store, day(2), today)!!
        store.insertPlanningItem(
            EditingRules.buildCustomItem(future.date, DSItemDraft(title = "自己加的", kind = ItemKind.Weekly)),
        )
        val plannedCount = store.planningItems(future).count { !EditingRules.isCustom(it) }

        val same = DayPlanning.regenerateKeepingCustom(store, future, today)
        assertEquals(future.date, same.date)   // 原地更新，记录本身不删
        assertTrue(store.planningItems(same).any { it.title == "自己加的" })
        assertEquals(plannedCount, store.planningItems(same).count { !EditingRules.isCustom(it) })

        assertEquals(1, DayPlanning.regenerateUpcoming(store, today))
    }

    // ---------- 提醒 ----------

    @Test
    fun remindersScheduledOncePerDay() = kotlinx.coroutines.runBlocking {
        val store = FakeStore()
        val record = store.ensurePlanningDay(today, today)
        val reminders = MemoryReminderStore()
        var scheduled = 0
        assertTrue(DayPlanning.scheduleRemindersIfNeeded(record, reminders) { scheduled++ })
        assertFalse(DayPlanning.scheduleRemindersIfNeeded(record, reminders) { scheduled++ })
        assertEquals(1, scheduled)
    }
}
