// app/src/main/java/com/dailyscore/app/data/DayRepository.kt
// 移植 iOS DayLifecycle + DayEditing：生成、排序、评分、锁定、打卡、计时、结算、增删改、放弃。
package com.dailyscore.app.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.dailyscore.app.model.DSSleepGoal
import com.dailyscore.app.model.DayPlan
import com.dailyscore.app.model.DayScore
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.PlaceKind
import com.dailyscore.app.model.ScoringDayInput
import com.dailyscore.app.planner.PlannerBridge
import com.dailyscore.app.scoring.AppRules
import com.dailyscore.app.scoring.ScoringEngine
import com.dailyscore.app.scoring.SleepScoring
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import kotlin.math.roundToInt

/** 新建或修改项目时的草稿。 */
data class DSItemDraft(
    val title: String = "",
    val kind: ItemKind = ItemKind.Weekly,
    val start: LocalDateTime? = null,
    val end: LocalDateTime? = null,
    val place: PlaceKind = PlaceKind.Any,
    val weight: Double = 2.0,
    val estMinutes: Int? = null,
) {
    companion object {
        /** 所有权重范围相同：自建项目和网页排的项目都是 1～5 的整数（与 iOS DSItemDraft.weightRange 一致）。 */
        val weightRange: ClosedRange<Double> = 1.0..5.0

        /** 兼容旧名：自建权重上限（W4 起从 3 改为 5）。 */
        const val MAX_CUSTOM_WEIGHT = 5.0

        val allowedKinds = listOf(ItemKind.StudyTask, ItemKind.Weekly, ItemKind.Gym, ItemKind.WordsTask)
    }
}

class DSEditException(message: String) : Exception(message)

/** 评分结果：score 的总分已包含作息分；sleep 单独给界面显示。 */
data class DayScoreResult(val score: DayScore, val sleep: Double)

/** 打卡时的定位判定；默认实现不访问定位（A5 接入系统 LocationManager）。 */
fun interface LocationChecker {
    suspend fun check(place: PlaceKind): LocationMatch
}

/** 权限判断与草稿校验（纯函数，便于 JVM 测试）。 */
object EditingRules {
    /** 自建项目的 itemId 前缀（与 iOS DayLifecycle.customPrefix 一致）。 */
    const val CUSTOM_PREFIX = "u:"

    fun isCustom(item: PlannedItemEntity): Boolean = item.itemId.startsWith(CUSTOM_PREFIX)

    /** 所有权重取整并夹在 1～5（对应 iOS DayLifecycle.clampWeight）。 */
    fun clampWeight(weight: Double): Double =
        weight.roundToInt().toDouble().coerceIn(DSItemDraft.weightRange.start, DSItemDraft.weightRange.endInclusive)

    /** 兼容旧调用：权重上限已从 3 改为 5。 */
    fun cappedWeight(weight: Double): Double = clampWeight(weight)

    /**
     * 能不能改权重：锁定前的所有计分项目（导引项目固定 0，提示不计分，已完成的不能再改）。
     * 与 iOS DayLifecycle.canEditWeight 一致。
     */
    fun canEditWeight(item: PlannedItemEntity, day: DayRecordEntity): Boolean =
        day.planLockedAt == null &&
            item.kind != ItemKind.Notice &&
            !Tutorial.isTutorial(item) &&
            item.status != ItemStatus.Done

    fun canEdit(item: PlannedItemEntity, day: DayRecordEntity, now: LocalDateTime): Boolean {
        if (item.status == ItemStatus.Done || item.kind == ItemKind.Notice) return false
        if (day.planLockedAt == null) return true
        if (isCustom(item)) return true                 // 自己加的事项：锁定后也随时能改
        val start = DSTime.toDateTime(item.start) ?: return true
        return now.isBefore(start)
    }

    fun canDelete(item: PlannedItemEntity, day: DayRecordEntity): Boolean {
        if (Tutorial.isTutorial(item)) return true      // 导引项目任何时候都能删
        if (item.status == ItemStatus.Done) return false
        if (isCustom(item)) return true                 // 自己加的事项：锁定后也能删
        return day.planLockedAt == null
    }

    fun canGiveUp(item: PlannedItemEntity, day: DayRecordEntity): Boolean =
        day.planLockedAt != null &&
            item.status != ItemStatus.Done &&
            item.status != ItemStatus.Skipped &&
            item.isScored

    /**
     * 随手记：「15:30 去邮局」→ 15:30 开始 30 分钟；没有时间就是「随时」。标题为空返回 null。
     * 与 iOS DayLifecycle.quickDraft 一致。
     */
    fun quickDraft(text: String, day: java.time.LocalDate): DSItemDraft? {
        var title = text.trim()
        if (title.isEmpty()) return null
        var start: LocalDateTime? = null
        val match = Regex("^(\\d{1,2})[:：](\\d{2})\\s*").find(title)
        if (match != null) {
            val h = match.groupValues[1].toInt()
            val m = match.groupValues[2].toInt()
            if (h in 0..23 && m in 0..59) {
                start = day.atTime(h, m)
                title = title.substring(match.range.last + 1).trim()
            }
        }
        if (title.isEmpty()) return null
        return DSItemDraft(
            title = title.take(40), kind = ItemKind.Weekly, start = start,
            end = start?.plusMinutes(30), place = PlaceKind.Any, weight = 2.0,
        )
    }

    /** 与 iOS DayEditing.validated 完全一致；失败抛中文错误。 */
    fun validate(draft: DSItemDraft, requireAllowedKind: Boolean = true): DSItemDraft {
        var clean = draft.copy(title = draft.title.trim())
        if (clean.title.isEmpty()) throw DSEditException("请填写项目名称")
        if (requireAllowedKind && clean.kind !in DSItemDraft.allowedKinds) {
            throw DSEditException("自建项目只能是学习任务、周固定事项、健身或随时任务")
        }
        if (clean.kind == ItemKind.WordsTask) clean = clean.copy(start = null, end = null)
        val start = clean.start
        val end = clean.end
        if (start != null && end != null && !end.isAfter(start)) {
            throw DSEditException("结束时间必须晚于开始时间")
        }
        if (start != null && end == null) {
            clean = clean.copy(end = start.plusMinutes((clean.estMinutes ?: 60).toLong()))
        }
        return clean
    }

    /** 新建自建项目的实体（纯函数：DayRepository.addItem 与 JVM 测试共用，不碰数据库）。 */
    fun buildCustomItem(dayKey: String, draft: DSItemDraft): PlannedItemEntity {
        val clean = validate(draft)
        val minutes = if (clean.start != null && clean.end != null) {
            Duration.between(clean.start, clean.end).toMinutes().toInt()
        } else {
            null
        }
        return PlannedItemEntity(
            dayDate = dayKey,
            itemId = "u:" + UUID.randomUUID().toString(),
            title = clean.title,
            kindRaw = clean.kind.raw,
            placeRaw = clean.place.raw,
            start = DSTime.toMillis(clean.start),
            end = DSTime.toMillis(clean.end),
            weight = clampWeight(clean.weight),
            estMinutes = if (clean.kind == ItemKind.StudyTask) (clean.estMinutes ?: minutes ?: 30) else null,
            track = if (clean.kind == ItemKind.StudyTask) "my" else null,
            strongAlert = false,
            included = true,
            statusRaw = ItemStatus.Pending.raw,
            completedAt = null,
            locationMatchRaw = null,
            focusSeconds = 0,
            focusStartedAt = null,
        )
    }

    /**
     * 应用草稿后的项目（纯函数，对应 iOS DayLifecycle.updateItem 的字段写入规则）：
     * 网页排的项目不能改类型；权重要过 canEditWeight 才写入（网页排的项目也能改）；导引项目永远 0 分。
     */
    fun applyUpdate(
        item: PlannedItemEntity,
        draft: DSItemDraft,
        day: DayRecordEntity,
        now: LocalDateTime,
    ): PlannedItemEntity {
        if (item.status == ItemStatus.Done) throw DSEditException("已完成的项目不能修改")
        if (!canEdit(item, day, now)) throw DSEditException("计划已锁定，已经开始的项目不能再改")

        val customLike = isCustom(item) || Tutorial.isTutorial(item)
        val clean = validate(draft, requireAllowedKind = customLike)

        var updated = item.copy(
            title = clean.title,
            start = DSTime.toMillis(clean.start),
            end = DSTime.toMillis(clean.end),
            placeRaw = clean.place.raw,
        )
        if (canEditWeight(item, day)) updated = updated.copy(weight = clampWeight(clean.weight))
        if (customLike) {
            updated = updated.copy(
                kindRaw = clean.kind.raw,
                estMinutes = if (clean.kind == ItemKind.StudyTask) (clean.estMinutes ?: item.estMinutes) else null,
            )
        } else if (item.kind == ItemKind.StudyTask && clean.estMinutes != null) {
            updated = updated.copy(estMinutes = clean.estMinutes)
        }
        // 导引项目不计分，权重固定 0（对应 iOS updateItem 里的 isTutorial 分支）。
        if (Tutorial.isTutorial(item)) updated = updated.copy(weight = 0.0)
        return updated
    }
}

class DayRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val location: LocationChecker = LocationChecker { place ->
        if (place == PlaceKind.School || place == PlaceKind.Home) LocationMatch.Unknown else LocationMatch.NotRequired
    },
    private val nowProvider: () -> LocalDateTime = { LocalDateTime.now() },
) : DayPlanningStore {
    private val dao = db.dayDao()

    init {
        // 作息目标存在 SharedPreferences 里：注册应用 Context 后，ScoringRules() 默认值和健康卡都能读到。
        DSSleepGoal.install(context)
    }

    /** 任何改动后回调（日期 key），用来刷新小组件、重排提醒。 */
    var onChange: ((String) -> Unit)? = null

    private fun notify(date: String) {
        onChange?.invoke(date)
    }

    // MARK: 生成

    suspend fun fetchDay(date: LocalDate): DayRecordEntity? = dao.day(DSTime.dateKey(date))

    suspend fun ensureDay(date: LocalDate, today: LocalDate = date): DayRecordEntity {
        val key = DSTime.dateKey(date)
        dao.day(key)?.let { return it }

        val plan = bridge().dayPlan(date, today)
        val suggested = plan.items.filter { it.kind != ItemKind.Notice }.sumOf { it.weight }
        return db.withTransaction {
            dao.day(key)?.let { return@withTransaction it }
            val record = DayRecordEntity(date = key, suggestedWeight = suggested)
            dao.upsertDay(record)
            for (item in plan.items) {
                dao.insertItem(item.toEntity(key, done = plan.doneIds.contains(item.id)))
            }
            record
        }
    }

    /** 未锁定时按最新快照重生成（导入后调用）。自建 / 导引项目保留，原地替换，不删 DayRecord。 */
    suspend fun regenerateIfUnlocked(day: DayRecordEntity): DayRecordEntity =
        DayPlanning.regenerateKeepingCustom(this, day)

    /**
     * 应用自带的 planner_snapshot.json 变了（且没有导入自己的快照）时，重排没锁定的今天和以后。
     * 第一次运行只记下指纹。返回重排的天数。
     */
    suspend fun refreshIfBundledPlanChanged(): Int {
        val changed = withContext(Dispatchers.IO) {
            if (File(context.filesDir, "planner_snapshot.json").exists()) return@withContext false
            val bytes = context.assets.open("planner_snapshot.json").use { it.readBytes() }
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val prefs = context.applicationContext.getSharedPreferences("ds_prefs", android.content.Context.MODE_PRIVATE)
            val old = prefs.getString("ds.bundledPlanHash", null)
            prefs.edit().putString("ds.bundledPlanHash", hash).apply()
            old != null && old != hash
        }
        return if (changed) DayPlanning.regenerateUpcoming(this) else 0
    }

    /** App 里已完成的网页任务（itemId "t:<taskId>"）+ 手动设定的英语单词进度 → 最早完成日期 yyyy-MM-dd。 */
    suspend fun appTaskDone(): Map<String, String> {
        val today = nowProvider().toLocalDate()
        val manual = DSIeltsWords.manualTaskDone(DSIeltsWords.readDoneThrough(context), today)
        val completed = buildAppTaskDone(dao.completedPlannerTasks(), today)
        return manual + completed
    }

    companion object {
        /** 纯函数：把已完成的 "t:" 项目按 taskId → 最早完成日期 yyyy-MM-dd 汇总。 */
        fun buildAppTaskDone(
            items: List<PlannedItemEntity>,
            fallbackDate: LocalDate = LocalDate.now(),
        ): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            val fallbackKey = DSTime.dateKey(fallbackDate)
            for (item in items) {
                if (item.status != ItemStatus.Done || !item.itemId.startsWith("t:")) continue
                val taskId = item.itemId.removePrefix("t:")
                val completedDate = DSTime.toDateTime(item.completedAt)?.toLocalDate()?.let { DSTime.dateKey(it) }
                val dateKey = completedDate ?: item.dayDate.ifEmpty { fallbackKey }
                val old = result[taskId]
                if (old == null || dateKey < old) {
                    result[taskId] = dateKey
                }
            }
            return result
        }
    }

    suspend fun currentSnapshotJson(): String = withContext(Dispatchers.IO) {
        val imported = File(context.filesDir, "planner_snapshot.json")
        if (imported.exists()) {
            imported.readText()
        } else {
            context.assets.open("planner_snapshot.json").bufferedReader().use { it.readText() }
        }
    }

    suspend fun currentTracksJson(): String = withContext(Dispatchers.IO) {
        context.assets.open("tracks.json").bufferedReader().use { it.readText() }
    }

    private suspend fun bridge(): PlannerBridge {
        val done = appTaskDone()
        return withContext(Dispatchers.IO) {
            val snapshot = currentSnapshotJson()
            val tracks = currentTracksJson()
            val script = context.assets.open("planner-core.js").bufferedReader().use { it.readText() }
            PlannerBridge(script = script, snapshot = snapshot, tracks = tracks, appTaskDone = done)
        }
    }

    private fun com.dailyscore.app.model.PlanItem.toEntity(dayKey: String, done: Boolean): PlannedItemEntity =
        PlannedItemEntity(
            dayDate = dayKey,
            itemId = id,
            title = title,
            kindRaw = kind.raw,
            placeRaw = place.raw,
            start = DSTime.toMillis(start),
            end = DSTime.toMillis(end),
            weight = weight,
            estMinutes = estMinutes,
            track = track,
            strongAlert = strongAlert,
            included = true,
            statusRaw = if (done) ItemStatus.Done.raw else ItemStatus.Pending.raw,
            completedAt = null,
            locationMatchRaw = null,
            focusSeconds = 0,
            focusStartedAt = null,
        )

    // MARK: 排序与评分

    suspend fun orderedItems(day: DayRecordEntity): List<PlannedItemEntity> =
        dao.items(day.date).sortedWith(compareBy({ it.start ?: Long.MAX_VALUE }, { it.itemId }))

    suspend fun score(day: DayRecordEntity): DayScoreResult {
        val items = orderedItems(day)
        val start = day.dayStart()
        val sleepStart = DSTime.toDateTime(day.sleepStart)
        // 作息档位跟着设置里的作息目标走；用户改目标后过去几天的作息分也按新目标重算。
        val rules = AppRules.default.with(DSSleepGoal.current)
        val score = ScoringEngine.score(
            ScoringDayInput(
                date = DSTime.parseDate(day.date),
                planLockedAt = day.lockedAt(),
                suggestedWeight = day.suggestedWeight,
                items = items.map { it.toScoringInput() },
                screenTimePenalty = day.screenTimePenalty,
            ),
            rules,
            sleepStart,
            day.asleepMinutes,
        )
        return DayScoreResult(score, SleepScoring.points(start, sleepStart, day.asleepMinutes, rules.bedtimeTiers, rules.durationTiers))
    }

    // MARK: 早间锁定

    suspend fun lock(day: DayRecordEntity, now: LocalDateTime = nowProvider()): DayRecordEntity {
        if (day.planLockedAt != null) return day
        val updated = day.copy(planLockedAt = DSTime.toMillis(now))
        dao.upsertDay(updated)
        notify(day.date)
        return updated
    }

    // MARK: 打卡与计时

    suspend fun complete(item: PlannedItemEntity, now: LocalDateTime = nowProvider()): PlannedItemEntity {
        if (item.status == ItemStatus.Done) return item
        var updated = item
        if (updated.focusStartedAt != null) updated = stopFocus(updated, now)
        updated = updated.copy(
            statusRaw = ItemStatus.Done.raw,
            completedAt = DSTime.toMillis(now),
        )
        dao.updateItem(updated)
        val match = location.check(updated.place)
        updated = updated.copy(locationMatchRaw = match.raw)
        dao.updateItem(updated)
        notify(updated.dayDate)
        // 做完了网页任务：重排明天及以后已生成、未锁定的天（不然明天还是同一项）
        if (updated.itemId.startsWith("t:")) {
            runCatching { DayPlanning.regenerateFuture(this, now.toLocalDate()) }
        }
        return updated
    }

    suspend fun startFocus(item: PlannedItemEntity, now: LocalDateTime = nowProvider()): PlannedItemEntity {
        if (item.focusStartedAt != null || item.status == ItemStatus.Done) return item
        val updated = item.copy(
            focusStartedAt = DSTime.toMillis(now),
            statusRaw = ItemStatus.InProgress.raw,
        )
        dao.updateItem(updated)
        notify(updated.dayDate)
        return updated
    }

    suspend fun stopFocus(item: PlannedItemEntity, now: LocalDateTime = nowProvider()): PlannedItemEntity {
        val started = DSTime.toDateTime(item.focusStartedAt) ?: return item
        val seconds = maxOf(0L, Duration.between(started, now).seconds)
        val updated = item.copy(
            focusSeconds = item.focusSeconds + seconds.toInt(),
            focusStartedAt = null,
        )
        dao.updateItem(updated)
        notify(updated.dayDate)
        return updated
    }

    // MARK: 结算

    suspend fun settleIfNeeded(before: LocalDate) {
        for (record in dao.unsettled(DSTime.dateKey(before))) {
            val endOfDay = DSTime.parseDate(record.date).atTime(23, 59, 59)
            for (item in dao.items(record.date)) {
                if (item.focusStartedAt != null) stopFocus(item, endOfDay)
            }
            val total = score(record).score.total
            dao.upsertDay(record.copy(finalScore = total))
        }
    }

    // MARK: 编辑

    /** 想到一件事就加进这一天（今天锁定后也能加） */
    suspend fun quickAdd(day: DayRecordEntity, text: String): PlannedItemEntity? {
        val draft = EditingRules.quickDraft(text, DSTime.parseDate(day.date)) ?: return null
        return addItem(day, draft)
    }

    suspend fun addItem(day: DayRecordEntity, draft: DSItemDraft): PlannedItemEntity {
        val entity = EditingRules.buildCustomItem(day.date, draft)
        val id = dao.insertItem(entity)
        notify(day.date)
        return entity.copy(id = id)
    }

    suspend fun updateItem(
        day: DayRecordEntity,
        item: PlannedItemEntity,
        draft: DSItemDraft,
        now: LocalDateTime = nowProvider(),
    ): PlannedItemEntity {
        val updated = EditingRules.applyUpdate(item, draft, day, now)
        dao.updateItem(updated)
        notify(updated.dayDate)
        return updated
    }

    suspend fun deleteItem(day: DayRecordEntity, item: PlannedItemEntity) {
        if (!EditingRules.canDelete(item, day)) {
            throw DSEditException("计划已锁定，不能删除；可以选择「放弃」（该项计 0 分）")
        }
        // 直接从这一天删掉；网页排的项目记下 itemId，重新生成时不再加回来
        if (!EditingRules.isCustom(item) && !Tutorial.isTutorial(item)) {
            val latest = dao.day(day.date) ?: day
            dao.upsertDay(latest.withDeleted(item.itemId))
        }
        dao.deleteItem(item.id)
        notify(day.date)
    }

    suspend fun giveUp(day: DayRecordEntity, item: PlannedItemEntity, now: LocalDateTime = nowProvider()): PlannedItemEntity {
        if (!EditingRules.canGiveUp(item, day)) return item
        var updated = item
        if (updated.focusStartedAt != null) updated = stopFocus(updated, now)
        updated = updated.copy(statusRaw = ItemStatus.Skipped.raw)
        dao.updateItem(updated)
        notify(day.date)
        return updated
    }

    // MARK: DayPlanningStore（周视图 / 提前规划 / 导入重排复用同一套持久化）

    override suspend fun fetchPlanningDay(date: LocalDate): DayRecordEntity? = fetchDay(date)

    override suspend fun ensurePlanningDay(date: LocalDate, today: LocalDate): DayRecordEntity =
        ensureDay(date, today)

    override suspend fun planningItems(day: DayRecordEntity): List<PlannedItemEntity> = orderedItems(day)

    override suspend fun planningDays(): List<DayRecordEntity> = allDays()

    override suspend fun insertPlanningItem(item: PlannedItemEntity): Long = dao.insertItem(item)

    override suspend fun updatePlanningItem(item: PlannedItemEntity) = dao.updateItem(item)

    override suspend fun deletePlanningItem(item: PlannedItemEntity) = dao.deleteItem(item.id)

    override suspend fun updatePlanningDay(day: DayRecordEntity) {
        dao.upsertDay(day)
        notify(day.date)
    }

    override suspend fun planFor(date: LocalDate, today: LocalDate): DayPlan = bridge().dayPlan(date, today)

    override fun notifyPlanningChanged(dateKey: String) = notify(dateKey)

    // MARK: 导引

    fun isTutorial(item: PlannedItemEntity): Boolean = Tutorial.isTutorial(item)

    /** 导引里添加项目：权重固定 0、不提醒、不计分。 */
    suspend fun addTutorialItem(day: DayRecordEntity, draft: DSItemDraft): PlannedItemEntity {
        val clean = EditingRules.validate(draft)
        val entity = PlannedItemEntity(
            dayDate = day.date,
            itemId = Tutorial.PREFIX + UUID.randomUUID().toString(),
            title = clean.title,
            kindRaw = clean.kind.raw,
            placeRaw = clean.place.raw,
            start = DSTime.toMillis(clean.start),
            end = DSTime.toMillis(clean.end),
            weight = 0.0,
            estMinutes = if (clean.kind == ItemKind.StudyTask) (clean.estMinutes ?: 30) else null,
            track = null,
            strongAlert = false,
            included = true,
            statusRaw = ItemStatus.Pending.raw,
            completedAt = null,
            locationMatchRaw = null,
            focusSeconds = 0,
            focusStartedAt = null,
        )
        val id = dao.insertItem(entity)
        notify(day.date)
        return entity.copy(id = id)
    }

    /** 跳过导引 / 启动清理：删掉所有天的导引项目，返回删除个数。 */
    suspend fun removeTutorialItems(): Int {
        val leftovers = dao.tutorialItems()
        if (leftovers.isEmpty()) return 0
        leftovers.forEach { dao.deleteItem(it.id) }
        notify(leftovers.first().dayDate)
        return leftovers.size
    }

    // MARK: 健康 / 睡眠（A6 用）

    suspend fun updateSleep(
        day: DayRecordEntity,
        start: LocalDateTime?,
        end: LocalDateTime?,
        asleepMinutes: Int?,
        source: String?,
    ): DayRecordEntity {
        val updated = day.copy(
            sleepStart = DSTime.toMillis(start),
            sleepEnd = DSTime.toMillis(end),
            asleepMinutes = asleepMinutes,
            sleepSource = source,
        )
        dao.upsertDay(updated)
        notify(day.date)
        return updated
    }

    suspend fun setManualSleep(day: DayRecordEntity, start: LocalDateTime, end: LocalDateTime): DayRecordEntity {
        val realEnd = if (end.isAfter(start)) end else end.plusDays(1)
        return updateSleep(
            day,
            start,
            realEnd,
            Duration.between(start, realEnd).toMinutes().toInt(),
            "manual",
        )
    }

    suspend fun clearManualSleep(day: DayRecordEntity): DayRecordEntity =
        updateSleep(day, null, null, null, null)

    // MARK: 地点

    suspend fun places(): List<SavedPlaceEntity> = dao.places()

    suspend fun savePlace(kind: PlaceKind, name: String, latitude: Double, longitude: Double, radius: Double) {
        dao.upsertPlace(SavedPlaceEntity(kind.raw, name, latitude, longitude, radius))
    }

    // MARK: 统计用

    suspend fun allDays(): List<DayRecordEntity> = dao.allDays()

    suspend fun daysBetween(from: LocalDate, to: LocalDate): List<DayRecordEntity> =
        dao.daysBetween(DSTime.dateKey(from), DSTime.dateKey(to))

    // MARK: 导入

    fun importedSnapshotDate(): LocalDate? {
        val file = File(context.filesDir, "planner_snapshot.json")
        if (!file.exists()) return null
        return java.time.Instant.ofEpochMilli(file.lastModified())
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    }

    suspend fun importSnapshot(uri: Uri): String = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: throw DSEditException("无法读取这个文件")
        val version = runCatching { JSONObject(text).optInt("version") }
            .getOrElse { throw DSEditException("不是有效的计划数据") }
        if (version != 4) throw DSEditException("不支持的快照版本：$version（只支持第 4 版）")
        File(context.filesDir, "planner_snapshot.json").writeText(text)
        "已导入计划数据（第 $version 版）"
    }
}
