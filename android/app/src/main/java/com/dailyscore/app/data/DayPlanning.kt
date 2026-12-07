// app/src/main/java/com/dailyscore/app/data/DayPlanning.kt
// 提前规划：周视图里查看、编辑未来几天的计划，把项目复制到别的天。
// 对应 iOS Services/DayPlanning.swift，规则完全一致：
// - 未来的天用网页排程生成（today 传真实的今天，和网页的「预览未来」一致），生成后就和今天一样可以增删改、调权重。
// - 只有「今天」能锁定、签到、计时、完成；未来的天只能编辑。过去的天只读。
// - 复制出来的项目都是自建项目（u:），不能复制的类型（课程、考试、自习时段）复制后变成「固定事项」。
// - 导入新的网页数据时，未锁定的天按新数据重排，但自建 / 复制来的项目保留。
package com.dailyscore.app.data

import android.content.Context
import com.dailyscore.app.model.DayPlan
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.PlanItem
import com.dailyscore.app.reminders.ReminderScheduler
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

enum class DSRepeatKind(val title: String) {
    None("不重复"),
    Daily("每天"),
    Workdays("工作日"),
    WeeklyDays("每周几"),
}

object DSRepeatDates {
    /**
     * 计算新建项目「重复」时要复制到的目标日期（不含 startDate 本身）。
     * 超出 `today + maxFutureDays`（默认 21 天）的日期自动跳过。
     */
    fun targetDates(
        startDate: LocalDate,
        untilDate: LocalDate,
        kind: DSRepeatKind,
        weekdays: Set<DayOfWeek> = emptySet(),
        today: LocalDate = LocalDate.now(),
        maxFutureDays: Int = DayPlanning.planningFutureDays,
    ): List<LocalDate> {
        if (kind == DSRepeatKind.None) return emptyList()
        val maxAllowed = today.plusDays(maxFutureDays.toLong())
        val effectiveEnd = if (untilDate.isAfter(maxAllowed)) maxAllowed else untilDate
        if (!effectiveEnd.isAfter(startDate)) return emptyList()

        val result = ArrayList<LocalDate>()
        var cursor = startDate.plusDays(1)
        while (!cursor.isAfter(effectiveEnd)) {
            val matches = when (kind) {
                DSRepeatKind.None -> false
                DSRepeatKind.Daily -> true
                DSRepeatKind.Workdays -> cursor.dayOfWeek != DayOfWeek.SATURDAY && cursor.dayOfWeek != DayOfWeek.SUNDAY
                DSRepeatKind.WeeklyDays -> cursor.dayOfWeek in weekdays
            }
            if (matches) result += cursor
            cursor = cursor.plusDays(1)
        }
        return result
    }
}

/** 一天的角色（对应 iOS DSDayRole）：过去只读、今天可打卡、未来可提前规划。 */
enum class DSDayRole { Past, Today, Future }

/**
 * DayPlanning 需要的持久化能力。DayRepository 负责实现（Room + PlannerBridge），
 * JVM 单元测试用内存实现，这样周视图的所有规则都能不依赖 Android 运行时测试。
 */
interface DayPlanningStore {
    suspend fun fetchPlanningDay(date: LocalDate): DayRecordEntity?
    suspend fun ensurePlanningDay(date: LocalDate, today: LocalDate): DayRecordEntity
    suspend fun planningItems(day: DayRecordEntity): List<PlannedItemEntity>
    suspend fun planningDays(): List<DayRecordEntity>
    suspend fun insertPlanningItem(item: PlannedItemEntity): Long
    suspend fun updatePlanningItem(item: PlannedItemEntity)
    suspend fun deletePlanningItem(item: PlannedItemEntity)
    suspend fun updatePlanningDay(day: DayRecordEntity)
    suspend fun planFor(date: LocalDate, today: LocalDate): DayPlan
    fun notifyPlanningChanged(dateKey: String)
}

/** 记住「哪一天已经排过提醒」的存储（生产环境用 SharedPreferences；测试用内存实现）。 */
interface ReminderDayStore {
    fun lastScheduledDay(): String?
    fun setLastScheduledDay(dayKey: String)
}

/** SharedPreferences 实现：键 ds.reminders.scheduledDay（与 iOS 键名一致）。 */
class PrefsReminderDayStore(context: Context) : ReminderDayStore {
    private val prefs = context.applicationContext.getSharedPreferences("ds_prefs", Context.MODE_PRIVATE)

    override fun lastScheduledDay(): String? = prefs.getString(DayPlanning.remindersDayKey, null)

    override fun setLastScheduledDay(dayKey: String) {
        prefs.edit().putString(DayPlanning.remindersDayKey, dayKey).apply()
    }
}

object DayPlanning {
    /** 周视图可以看的范围：今天往前 7 天、往后 21 天（与 iOS 一致）。 */
    const val planningPastDays = 7
    const val planningFutureDays = 21

    /** 提醒每天只排一次用的 SharedPreferences 键（与 iOS 一致）。 */
    const val remindersDayKey = "ds.reminders.scheduledDay"

    // MARK: 角色与权限

    fun role(of: LocalDate, now: LocalDate = LocalDate.now()): DSDayRole = when {
        of.isBefore(now) -> DSDayRole.Past
        of.isEqual(now) -> DSDayRole.Today
        else -> DSDayRole.Future
    }

    /** 能不能编辑这一天（今天和未来可以，过去只读）。 */
    fun canPlan(record: DayRecordEntity, now: LocalDate = LocalDate.now()): Boolean =
        role(DSTime.parseDate(record.date), now) != DSDayRole.Past

    /** 能不能对这一天打卡（签到 / 计时 / 完成）：只有今天。 */
    fun canCheckIn(record: DayRecordEntity, now: LocalDate = LocalDate.now()): Boolean =
        role(DSTime.parseDate(record.date), now) == DSDayRole.Today

    /** 某一周（含 date 的那一周，周一开始）的 7 个日期。 */
    fun weekDays(containing: LocalDate): List<LocalDate> {
        val monday = containing.minusDays((containing.dayOfWeek.value - 1).toLong())
        return (0L until 7L).map { monday.plusDays(it) }
    }

    /** 周视图 / 某天计划页是否在规划范围内（今天往前 7 天、往后 21 天）。 */
    fun isWithinPlanningRange(date: LocalDate, now: LocalDate = LocalDate.now()): Boolean =
        !date.isBefore(now.minusDays(planningPastDays.toLong())) &&
            !date.isAfter(now.plusDays(planningFutureDays.toLong()))

    // MARK: 取某天的记录

    /**
     * 周视图用：取某天；过去的天没有记录就返回 null（不补生成），今天和未来没有就生成。
     * 未来天生成时排程的「今天」传真实的今天（和网页的「预览未来」一致）。
     */
    suspend fun dayForPlanning(
        store: DayPlanningStore,
        date: LocalDate,
        now: LocalDate = LocalDate.now(),
    ): DayRecordEntity? {
        store.fetchPlanningDay(date)?.let { return it }
        if (role(date, now) == DSDayRole.Past) return null
        if (date.isAfter(now.plusDays(planningFutureDays.toLong()))) return null
        return store.ensurePlanningDay(date, now)
    }

    // MARK: 复制

    /**
     * 把一个项目复制到其他天（自动生成那些天的计划）。时间保持同一钟点；
     * 同一天已有同名同时间的项目就跳过；过去的天、导引项目、提示不复制。返回实际复制的天数。
     */
    suspend fun copyItem(
        store: DayPlanningStore,
        sourceDay: DayRecordEntity,
        item: PlannedItemEntity,
        toDates: List<LocalDate>,
        now: LocalDate = LocalDate.now(),
    ): Int {
        if (item.kind == ItemKind.Notice || Tutorial.isTutorial(item)) return 0
        // 不能复制的类型（课程、考试、自习时段）复制后变成固定事项。
        val kind = if (DSItemDraft.allowedKinds.contains(item.kind)) item.kind else ItemKind.Weekly
        var copied = 0
        for (date in toDates.distinct().sorted()) {
            if (role(date, now) == DSDayRole.Past) continue
            val record = dayForPlanning(store, date, now) ?: continue
            if (record.date == sourceDay.date) continue
            val start = shift(item.startAt(), date)
            val end = shift(item.endAt(), date)
            val existing = store.planningItems(record)
            if (existing.any { it.title == item.title && it.start == DSTime.toMillis(start) }) continue
            val copy = PlannedItemEntity(
                dayDate = record.date,
                itemId = EditingRules.CUSTOM_PREFIX + UUID.randomUUID().toString(),
                title = item.title,
                kindRaw = kind.raw,
                placeRaw = item.place.raw,
                start = DSTime.toMillis(if (kind == ItemKind.WordsTask) null else start),
                end = DSTime.toMillis(if (kind == ItemKind.WordsTask) null else end),
                weight = EditingRules.clampWeight(item.weight),
                estMinutes = if (kind == ItemKind.StudyTask) {
                    item.estMinutes ?: minutesBetween(start, end) ?: 30
                } else {
                    null
                },
                track = if (kind == ItemKind.StudyTask) (item.track ?: "my") else null,
                strongAlert = false,
                included = true,
                statusRaw = ItemStatus.Pending.raw,
                completedAt = null,
                locationMatchRaw = null,
                focusSeconds = 0,
                focusStartedAt = null,
            )
            store.insertPlanningItem(copy)
            store.notifyPlanningChanged(record.date)
            copied += 1
        }
        return copied
    }

    // MARK: 导入新数据后重排（保留自建项目）

    /**
     * 未锁定的天按最新网页数据重新生成，自建 / 复制来的项目原样保留。已锁定的不动。
     * 原地替换网页排的项目，不删 DayRecord 本身（今日页手里还拿着这条记录）。
     */
    suspend fun regenerateKeepingCustom(
        store: DayPlanningStore,
        record: DayRecordEntity,
        now: LocalDate = LocalDate.now(),
    ): DayRecordEntity {
        if (record.planLockedAt != null) return record
        val day = DSTime.parseDate(record.date)
        val planToday = minOf(now, day)
        val plan = store.planFor(day, planToday)

        val old = store.planningItems(record).filter { !EditingRules.isCustom(it) && !Tutorial.isTutorial(it) }
        // 早间确认里取消勾选的（不计入）重排后保持不计入；用户删掉的不再加回来
        val excluded = old.filter { !it.included }.map { it.itemId }.toSet()
        val deleted = record.deletedIds
        old.forEach { store.deletePlanningItem(it) }
        val kept = plan.items.filter { !deleted.contains(it.id) }
        val fresh = kept.map { entityFor(day, it, done = plan.doneIds.contains(it.id)) }
            .map { if (excluded.contains(it.itemId)) it.copy(included = false) else it }
        fresh.forEach { store.insertPlanningItem(it) }

        val suggested = kept.filter { it.kind != ItemKind.Notice }.sumOf { it.weight }
        val updated = record.copy(suggestedWeight = suggested)
        store.updatePlanningDay(updated)
        return updated
    }

    /** 导入后：今天和所有已生成的未来的天都重排。返回重排的天数。 */
    suspend fun regenerateUpcoming(
        store: DayPlanningStore,
        now: LocalDate = LocalDate.now(),
    ): Int {
        val days = store.planningDays().filter { !DSTime.parseDate(it.date).isBefore(now) }
        var count = 0
        for (record in days) {
            if (record.planLockedAt != null) continue
            regenerateKeepingCustom(store, record, now)
            count += 1
        }
        return count
    }

    /** 只重排今天以后（不含今天）已生成、没锁定的天。完成网页任务后调用。 */
    suspend fun regenerateFuture(
        store: DayPlanningStore,
        now: LocalDate = LocalDate.now(),
    ): Int {
        val tomorrow = now.plusDays(1)
        val days = store.planningDays().filter { !DSTime.parseDate(it.date).isBefore(tomorrow) }
        var count = 0
        for (record in days) {
            if (record.planLockedAt != null) continue
            regenerateKeepingCustom(store, record, now)
            count += 1
        }
        return count
    }

    // MARK: 提醒：提前生成的天到了当天也要排提醒

    /**
     * 当天第一次打开（或日期变了）时调用：今天的提醒还没排就排一次。
     * 以前只在「生成当天计划」时排提醒；提前规划后，当天的计划早就存在，必须另外判断。
     * 返回是否真的排了（每天只排一次）。
     */
    suspend fun scheduleRemindersIfNeeded(
        day: DayRecordEntity,
        store: ReminderDayStore,
        onSchedule: suspend (DayRecordEntity) -> Unit = {},
    ): Boolean {
        val key = dayKey(DSTime.parseDate(day.date))
        if (store.lastScheduledDay() == key) return false
        store.setLastScheduledDay(key)
        onSchedule(day)
        return true
    }

    /** 生产环境用：当天第一次回到前台时排一次提醒（提前规划的天到了当天也会排）。 */
    suspend fun scheduleRemindersIfNeeded(
        context: Context,
        repo: DayRepository,
        day: DayRecordEntity,
        now: LocalDateTime = LocalDateTime.now(),
    ): Boolean = scheduleRemindersIfNeeded(day, PrefsReminderDayStore(context)) { record ->
        ReminderScheduler.reschedule(context, record, repo.orderedItems(record), now)
    }

    fun dayKey(date: LocalDate): String = date.toString()

    // MARK: 内部

    /** 把排程输出的 PlanItem 转成 Room 实体（与 DayRepository.ensureDay 的转换规则相同）。 */
    fun entityFor(day: LocalDate, planItem: PlanItem, done: Boolean = false): PlannedItemEntity =
        PlannedItemEntity(
            dayDate = DSTime.dateKey(day),
            itemId = planItem.id,
            title = planItem.title,
            kindRaw = planItem.kind.raw,
            placeRaw = planItem.place.raw,
            start = DSTime.toMillis(planItem.start),
            end = DSTime.toMillis(planItem.end),
            weight = planItem.weight,
            estMinutes = planItem.estMinutes,
            track = planItem.track,
            strongAlert = planItem.strongAlert,
            included = true,
            statusRaw = if (done) ItemStatus.Done.raw else ItemStatus.Pending.raw,
            completedAt = null,
            locationMatchRaw = null,
            focusSeconds = 0,
            focusStartedAt = null,
        )

    private fun shift(time: LocalDateTime?, day: LocalDate): LocalDateTime? =
        time?.let { day.atTime(it.hour, it.minute) }

    private fun minutesBetween(start: LocalDateTime?, end: LocalDateTime?): Int? {
        if (start == null || end == null) return null
        return java.time.Duration.between(start, end).toMinutes().toInt()
    }
}
