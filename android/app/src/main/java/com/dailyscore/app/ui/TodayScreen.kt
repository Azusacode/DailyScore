// app/src/main/java/com/dailyscore/app/ui/TodayScreen.kt
// 今日页：得分环卡、早间确认入口、提示条、时间轴（项目行 + 打卡 / 专注 / 完成）。
// 对应 iOS TodayView.swift + ScoreHeaderView.swift + ItemRowView.swift。
package com.dailyscore.app.ui

import com.dailyscore.app.reminders.QuietMode
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.DayScoreResult
import com.dailyscore.app.data.EditingRules
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.Tutorial
import com.dailyscore.app.data.TutorialController
import com.dailyscore.app.data.TutorialStep
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.isAttendance
import com.dailyscore.app.data.isScored
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.locationMatch
import com.dailyscore.app.data.place
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemScore
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.PlaceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 今日页加载结果。 */
private data class TodayUiState(
    val day: DayRecordEntity? = null,
    val items: List<PlannedItemEntity> = emptyList(),
    val result: DayScoreResult? = null,
    val loading: Boolean = true,
)

@Composable
fun TodayScreen(
    repo: DayRepository,
    tutorial: TutorialController,
    refreshTick: Int = 0,
    onRefresh: () -> Unit = {},
    healthCard: @Composable () -> Unit = {},
    updateBanner: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ds_prefs", Context.MODE_PRIVATE) }
    var state by remember { mutableStateOf(TodayUiState()) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // 日 / 周 切换：状态存 SharedPreferences（键 ds.todayMode，默认 day），对应 iOS @AppStorage。
    var weekMode by remember { mutableStateOf(prefs.getString("ds.todayMode", "day") == "week") }
    // 周视图里点开的那一天（非空时显示某天计划页）；weekStart 记住周视图翻到哪一周。
    var planningDate by remember { mutableStateOf<LocalDate?>(null) }
    var weekStart by remember { mutableStateOf(LocalDate.now()) }
    var copyTarget by remember { mutableStateOf<PlannedItemEntity?>(null) }

    fun setWeekMode(week: Boolean) {
        weekMode = week
        prefs.edit().putString("ds.todayMode", if (week) "week" else "day").apply()
    }

    var showMorningConfirm by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var aiPlanOpen by remember { mutableStateOf(false) }
    var aiInitialMode by remember { mutableStateOf(AIPlanMode.Plan) }
    var aiInitialPrompt by remember { mutableStateOf<String?>(null) }
    var aiNoticeText by remember { mutableStateOf<String?>(null) }
    var editorItem by remember { mutableStateOf<PlannedItemEntity?>(null) }
    var focusItem by remember { mutableStateOf<PlannedItemEntity?>(null) }
    var menuItemId by remember { mutableStateOf<Long?>(null) }
    var giveUpTarget by remember { mutableStateOf<PlannedItemEntity?>(null) }
    var editorTutorial by remember { mutableStateOf(false) }
    var addRect by remember { mutableStateOf<Rect?>(null) }
    var weekRect by remember { mutableStateOf<Rect?>(null) }
    var aiRect by remember { mutableStateOf<Rect?>(null) }
    var ieltsRect by remember { mutableStateOf<Rect?>(null) }
    var guideRect by remember { mutableStateOf<Rect?>(null) }
    var rootOrigin by remember { mutableStateOf(Rect.Zero) }
    var ieltsProgress by remember { mutableStateOf<com.dailyscore.app.data.DSIeltsProgress?>(null) }
    LaunchedEffect(state.items, state.day) {
        ieltsProgress = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.dailyscore.app.data.DSIeltsWords.loadProgress(context, repo) }.getOrNull()
        }
    }
    val tutorialActive by tutorial.active.collectAsState()
    val tutorialStep by tutorial.step.collectAsState()
    val listState = rememberLazyListState()
    // 导引第 4、5 步：把导引卡片滚进屏幕（随时类卡片排在列表最后，常在屏幕外）。
    // 下标要和下面 LazyColumn 的 item 顺序一致：score、health、confirm?、notices?、时间轴标题+项目、随时标题+项目。
    LaunchedEffect(tutorialActive, tutorialStep, state.items) {
        if (!tutorialActive || (tutorialStep != TutorialStep.Card && tutorialStep != TutorialStep.Delete)) return@LaunchedEffect
        val guide = state.items.firstOrNull { Tutorial.isTutorial(it) } ?: return@LaunchedEffect
        val scheduledList = state.items.filter { it.kind != ItemKind.Notice && it.startAt() != null }
        val anytimeList = state.items.filter { it.kind != ItemKind.Notice && it.startAt() == null }
        var index = 2
        if (state.day?.planLockedAt == null && state.day != null) index += 1
        if (state.items.any { it.kind == ItemKind.Notice }) index += 1
        index += if (guide.startAt() != null) {
            1 + scheduledList.indexOf(guide)
        } else {
            (if (scheduledList.isNotEmpty()) 1 + scheduledList.size else 0) + 1 + anytimeList.indexOf(guide)
        }
        listState.animateScrollToItem(index, scrollOffset = -300)
    }
    fun handleAdd() {
        if (tutorialActive && tutorialStep == TutorialStep.TapAdd) {
            tutorial.tapAdd()
            editorTutorial = true
        } else {
            editorTutorial = false
        }
        editorItem = null
        editorOpen = true
    }

    /** 执行一个仓库操作，成功后通知外壳刷新，失败显示中文错误。 */
    fun run(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                onRefresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "操作失败"
            }
        }
    }

    LaunchedEffect(refreshTick) {
        state = state.copy(loading = true)
        now = LocalDateTime.now()
        try {
            repo.refreshIfBundledPlanChanged()   // 自带计划更新后（例如删掉过期内容）重排没锁定的天
            val day = repo.ensureDay(LocalDate.now())
            val items = repo.orderedItems(day)
            val result = repo.score(day)
            state = TodayUiState(day = day, items = items, result = result, loading = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: "加载失败"
            state = state.copy(loading = false)
        }
        // 打开 App / 回到前台（外壳 refreshTick +1）时：当天还没排过提醒就排一次。
        // 提前规划的天到了当天也能排上；每次打开只排一次（SharedPreferences ds.reminders.scheduledDay）。
        runCatching {
            val record = state.day ?: repo.ensureDay(LocalDate.now())
            DayPlanning.scheduleRemindersIfNeeded(context, repo, record)
        }
    }

    // 每 30 秒刷新一次"当前 / 已过时"的判断。
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = LocalDateTime.now()
        }
    }

    if (weekMode) {
        WeekPlanView(
            repo = repo,
            refreshTick = refreshTick,
            initialWeekStart = weekStart,
            onWeekShift = { weekStart = it },
            onSwitchToDay = {
                weekStart = LocalDate.now()
                setWeekMode(false)
            },
            onOpenDay = { date -> planningDate = date },
        )
        return
    }

    val openPlanningDate = planningDate
    if (openPlanningDate != null) {
        DayPlanView(
            repo = repo,
            date = openPlanningDate,
            refreshTick = refreshTick,
            onBack = { planningDate = null },
            onChanged = onRefresh,
        )
        return
    }

    val day = state.day
    val result = state.result
    val quietWindows = rememberQuietWindows(now)
    val breakdown = result?.score?.breakdown.orEmpty()
    val entryById: Map<Long, ItemScore> = if (result == null) {
        emptyMap()
    } else {
        state.items.mapIndexedNotNull { index, item ->
            breakdown.getOrNull(index)?.let { item.id to it }
        }.toMap()
    }
    val slotRanges = state.items
        .filter { it.kind == ItemKind.StudySlot }
        .mapNotNull { slot ->
            val start = slot.startAt()
            val end = slot.endAt()
            if (start != null && end != null) start to end else null
        }
    val indentIds: Set<Long> = state.items
        .filter { item ->
            if (item.kind != ItemKind.StudyTask) return@filter false
            val start = item.startAt() ?: return@filter false
            val end = item.endAt() ?: return@filter false
            slotRanges.any { (slotStart, slotEnd) -> !start.isBefore(slotStart) && !end.isAfter(slotEnd) }
        }
        .map { it.id }
        .toSet()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootOrigin = it.boundsInWindow() },
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        TodayHeader(
            onAiPlan = {
                aiInitialMode = AIPlanMode.Plan
                aiInitialPrompt = null
                aiPlanOpen = true
            },
            onAdd = { handleAdd() },
            onAddPositioned = { addRect = it },
            onWeekPositioned = { weekRect = it },
            onAiPositioned = { aiRect = it },
            onToggleWeek = { setWeekMode(true) },
            quietButton = { QuietHeaderButton(now) },
        )

        updateBanner()

        if (state.loading && day == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "score") {
                ScoreRingCard(result = result, items = state.items)
            }

            val quietCheck = quietNow(now)
            if (QuietMode.quietUntil(quietCheck, quietWindows) != null ||
                quietWindows.any { it.start.isAfter(quietCheck) && it.start.toLocalDate() == quietCheck.toLocalDate() }
            ) {
                item(key = "quiet") { QuietBanner(now) }
            }

            item(key = "health") {
                healthCard()
            }

            val ielts = ieltsProgress
            if (ielts != null) {
                val todayIeltsDone = state.items.any {
                    it.itemId.startsWith("t:iw:") && it.status == ItemStatus.Done
                }
                item(key = "ielts") {
                    IeltsProgressCard(
                        progress = ielts,
                        todayDone = todayIeltsDone,
                        modifier = Modifier.onGloballyPositioned { ieltsRect = it.boundsInWindow() },
                    )
                }
            }

            state.day?.let { quickDay ->
                item(key = "quick-add") {
                    QuickAddBar(onAdd = { text -> run { repo.quickAdd(quickDay, text) } })
                }
            }

            if (day != null && day.planLockedAt == null) {
                item(key = "confirm") {
                    ConfirmPlanCard(now = now, onClick = { showMorningConfirm = true })
                }
            }

            val notices = state.items.filter { it.kind == ItemKind.Notice }
            if (notices.isNotEmpty()) {
                item(key = "notices") {
                    NoticeBanner(notices = notices)
                }
            }

            val scheduled = state.items.filter { it.kind != ItemKind.Notice && it.startAt() != null }
            val anytime = state.items.filter { it.kind != ItemKind.Notice && it.startAt() == null }

            if (scheduled.isNotEmpty()) {
                item(key = "scheduled-title") { DsSectionTitle("时间轴") }
                items(scheduled, key = { item -> "item-${item.id}" }) { item ->
                    val canEdit = day != null && EditingRules.canEdit(item, day, now)
                    val swipeCanDelete = day != null && EditingRules.canDelete(item, day)
                    Box(Modifier.onGloballyPositioned {
                        if (Tutorial.isTutorial(item)) guideRect = it.boundsInWindow()
                    }) {
                    SwipeRow(
                        // 能删就直接删掉；锁定后网页排的项目左滑是「放弃」（会先确认）
                        deleteTitle = if (swipeCanDelete) "删除" else "放弃",
                        onEdit = if (canEdit) ({
                            menuItemId = null
                            editorItem = item
                            editorOpen = true
                        }) else null,
                        onDelete = if (swipeCanDelete && day != null) ({
                            menuItemId = null
                            run {
                                repo.deleteItem(day, item)
                                if (Tutorial.isTutorial(item)) tutorial.didDeleteGuideItem()
                            }
                        }) else if (day != null && EditingRules.canGiveUp(item, day)) ({
                            menuItemId = null
                            giveUpTarget = item
                        }) else null,
                    ) {
                    TimelineRow(
                        item = item,
                        entry = entryById[item.id],
                        now = now,
                        indent = indentIds.contains(item.id),
                        isMenuExpanded = menuItemId == item.id,
                        canEdit = canEdit,
                        canDelete = day != null && EditingRules.canDelete(item, day),
                        canGiveUp = day != null && EditingRules.canGiveUp(item, day),
                        canCopy = item.kind != ItemKind.Notice && !Tutorial.isTutorial(item),
                        onTap = {
                            if (canEdit) {
                                editorItem = item
                                editorOpen = true
                            }
                        },
                        onLongPress = { menuItemId = item.id },
                        onDismissMenu = { menuItemId = null },
                        onEdit = {
                            menuItemId = null
                            editorItem = item
                            editorOpen = true
                        },
                        onDelete = {
                            menuItemId = null
                            if (day != null) run {
                                repo.deleteItem(day, item)
                                if (Tutorial.isTutorial(item)) tutorial.didDeleteGuideItem()
                            }
                        },
                        onGiveUp = {
                            menuItemId = null
                            giveUpTarget = item
                        },
                        onCopy = {
                            menuItemId = null
                            copyTarget = item
                        },
                        onAiAdjust = {
                            menuItemId = null
                            aiInitialMode = AIPlanMode.Command
                            aiInitialPrompt = "调整今天的「${item.title}」："
                            aiPlanOpen = true
                        },
                        quietLabel = quietMenuLabel(
                            if (item.kind != ItemKind.Notice && !Tutorial.isTutorial(item)) {
                                QuietMode.itemWindow(item.itemId, item.title, item.startAt(), item.endAt(), now)
                            } else null,
                            quietWindows,
                        ),
                        onQuietToggle = {
                            menuItemId = null
                            QuietMode.itemWindow(item.itemId, item.title, item.startAt(), item.endAt(), LocalDateTime.now())
                                ?.let { window -> QuietMode.update(context) { QuietMode.toggling(it, window, LocalDateTime.now()) } }
                        },
                        onCheckIn = { run { repo.complete(item) } },
                        onStartFocus = {
                            run {
                                val updated = repo.startFocus(item)
                                focusItem = updated
                            }
                        },
                        onStopFocus = { run { repo.stopFocus(item) } },
                        onShowTimer = { focusItem = item },
                        onComplete = { run { repo.complete(item) } },
                    )
                    }
                    }
                }
            }

            if (anytime.isNotEmpty()) {
                item(key = "anytime-title") { DsSectionTitle("随时") }
                items(anytime, key = { item -> "item-${item.id}" }) { item ->
                    val canEdit = day != null && EditingRules.canEdit(item, day, now)
                    val swipeCanDelete = day != null && EditingRules.canDelete(item, day)
                    Box(Modifier.onGloballyPositioned {
                        if (Tutorial.isTutorial(item)) guideRect = it.boundsInWindow()
                    }) {
                    SwipeRow(
                        // 能删就直接删掉；锁定后网页排的项目左滑是「放弃」（会先确认）
                        deleteTitle = if (swipeCanDelete) "删除" else "放弃",
                        onEdit = if (canEdit) ({
                            menuItemId = null
                            editorItem = item
                            editorOpen = true
                        }) else null,
                        onDelete = if (swipeCanDelete && day != null) ({
                            menuItemId = null
                            run {
                                repo.deleteItem(day, item)
                                if (Tutorial.isTutorial(item)) tutorial.didDeleteGuideItem()
                            }
                        }) else if (day != null && EditingRules.canGiveUp(item, day)) ({
                            menuItemId = null
                            giveUpTarget = item
                        }) else null,
                    ) {
                    TimelineRow(
                        item = item,
                        entry = entryById[item.id],
                        now = now,
                        indent = false,
                        isMenuExpanded = menuItemId == item.id,
                        canEdit = canEdit,
                        canDelete = day != null && EditingRules.canDelete(item, day),
                        canGiveUp = day != null && EditingRules.canGiveUp(item, day),
                        canCopy = item.kind != ItemKind.Notice && !Tutorial.isTutorial(item),
                        onTap = {
                            if (canEdit) {
                                editorItem = item
                                editorOpen = true
                            }
                        },
                        onLongPress = { menuItemId = item.id },
                        onDismissMenu = { menuItemId = null },
                        onEdit = {
                            menuItemId = null
                            editorItem = item
                            editorOpen = true
                        },
                        onDelete = {
                            menuItemId = null
                            if (day != null) run {
                                repo.deleteItem(day, item)
                                if (Tutorial.isTutorial(item)) tutorial.didDeleteGuideItem()
                            }
                        },
                        onGiveUp = {
                            menuItemId = null
                            giveUpTarget = item
                        },
                        onCopy = {
                            menuItemId = null
                            copyTarget = item
                        },
                        onAiAdjust = {
                            menuItemId = null
                            aiInitialMode = AIPlanMode.Command
                            aiInitialPrompt = "调整今天的「${item.title}」："
                            aiPlanOpen = true
                        },
                        quietLabel = quietMenuLabel(
                            if (item.kind != ItemKind.Notice && !Tutorial.isTutorial(item)) {
                                QuietMode.itemWindow(item.itemId, item.title, item.startAt(), item.endAt(), now)
                            } else null,
                            quietWindows,
                        ),
                        onQuietToggle = {
                            menuItemId = null
                            QuietMode.itemWindow(item.itemId, item.title, item.startAt(), item.endAt(), LocalDateTime.now())
                                ?.let { window -> QuietMode.update(context) { QuietMode.toggling(it, window, LocalDateTime.now()) } }
                        },
                        onCheckIn = { run { repo.complete(item) } },
                        onStartFocus = {
                            run {
                                val updated = repo.startFocus(item)
                                focusItem = updated
                            }
                        },
                        onStopFocus = { run { repo.stopFocus(item) } },
                        onShowTimer = { focusItem = item },
                        onComplete = { run { repo.complete(item) } },
                    )
                    }
                }
            }

            if (scheduled.isEmpty() && anytime.isEmpty()) {
                item(key = "empty") {
                    DsCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "今天没有计分项目",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "点右上角的「＋ 添加」添加一个，或到设置页检查计划数据。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    }

        if (tutorialActive && tutorialStep != TutorialStep.EditForm) {
            TutorialOverlay(
                controller = tutorial,
                rootOrigin = rootOrigin,
                addRect = addRect,
                guideRect = guideRect,
                weekRect = weekRect,
                aiRect = aiRect,
                ieltsRect = ieltsRect,
                hasIelts = ieltsProgress != null,
                onStart = { tutorial.welcomeAcknowledged() },
                onNext = { tutorial.next(hasIelts = ieltsProgress != null) },
                onFinish = { tutorial.finish() },
                onSkip = {
                    scope.launch {
                        repo.removeTutorialItems()
                        tutorial.skip()
                        onRefresh()
                    }
                },
            )
        }
    }

    // ---------- 弹层 ----------

    if (showMorningConfirm && day != null) {
        MorningConfirmScreen(
            repo = repo,
            day = day,
            items = state.items,
            now = now,
            onDismiss = { showMorningConfirm = false },
            onChanged = { onRefresh() },
        )
    }

    if (aiPlanOpen) {
        AIPlanDialog(
            repo = repo,
            today = now.toLocalDate(),
            initialMode = aiInitialMode,
            initialPrompt = aiInitialPrompt,
            onDismiss = { aiPlanOpen = false },
            onAdded = { added, skipped ->
                onRefresh()
                if (skipped > 0 && aiInitialMode == AIPlanMode.Plan) {
                    aiNoticeText = "已添加 $added 项；另有 $skipped 项超过 21 天规划范围已跳过。"
                }
            },
        )
    }

    val aiNotice = aiNoticeText
    if (aiNotice != null) {
        AlertDialog(
            onDismissRequest = { aiNoticeText = null },
            title = { Text("已添加到日程") },
            text = { Text(aiNotice) },
            confirmButton = {
                TextButton(onClick = { aiNoticeText = null }) { Text("好") }
            },
        )
    }

    if (editorOpen && day != null) {
        ItemEditorSheet(
            repo = repo,
            day = day,
            item = editorItem,
            now = now,
            onDismiss = {
                editorOpen = false
                editorItem = null
            },
            onSaved = {
                editorOpen = false
                editorItem = null
                if (editorTutorial) tutorial.formSaved()
                onRefresh()
            },
            tutorial = editorTutorial,
            onTutorialCancel = { tutorial.formCancelled() },
            onGuideDeleted = { tutorial.didDeleteGuideItem() },
        )
    }

    focusItem?.let { focus ->
        FocusTimerDialog(
            repo = repo,
            item = focus,
            onStopped = {
                focusItem = null
                onRefresh()
            },
            onDismiss = { focusItem = null },
        )
    }

    giveUpTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { giveUpTarget = null },
            title = { Text("放弃这一项？") },
            text = { Text("「${target.title}」会记 0 分，并且不再提醒。") },
            confirmButton = {
                TextButton(onClick = {
                    giveUpTarget = null
                    if (day != null) run { repo.giveUp(day, target) }
                }) { Text("放弃（计 0 分）") }
            },
            dismissButton = {
                TextButton(onClick = { giveUpTarget = null }) { Text("取消") }
            },
        )
    }

    val copySource = copyTarget
    val copyDay = day
    if (copySource != null && copyDay != null) {
        CopyToDaysDialog(
            repo = repo,
            sourceDay = copyDay,
            item = copySource,
            onDismiss = { copyTarget = null },
            onCopied = { onRefresh() },
        )
    }

    val message = errorText
    if (message != null) {
        AlertDialog(
            onDismissRequest = { errorText = null },
            title = { Text("操作失败") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { errorText = null }) { Text("好") }
            },
        )
    }
}

// ---------- 顶部 ----------

@Composable
private fun TodayHeader(
    onAiPlan: () -> Unit,
    onAdd: () -> Unit,
    onAddPositioned: (Rect) -> Unit = {},
    onWeekPositioned: (Rect) -> Unit = {},
    onAiPositioned: (Rect) -> Unit = {},
    onToggleWeek: () -> Unit = {},
    quietButton: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左上角「日 / 周」切换（日视图时显示日历图标 +「周」）。
        Box(modifier = Modifier.onGloballyPositioned { onWeekPositioned(it.boundsInWindow()) }) {
            DayWeekSwitch(weekMode = false, onChange = { week -> if (week) onToggleWeek() })
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "今日",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = formatDayTitle(LocalDate.now()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 面试、考试时手动开免打扰
        quietButton()
        TextButton(
            onClick = onAiPlan,
            modifier = Modifier.onGloballyPositioned { onAiPositioned(it.boundsInWindow()) },
        ) {
            Text(text = "✨", fontWeight = FontWeight.SemiBold)
        }
        TextButton(
            onClick = onAdd,
            modifier = Modifier.onGloballyPositioned { onAddPositioned(it.boundsInWindow()) },
        ) {
            Text(text = "＋ 添加", fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun IeltsProgressCard(
    progress: com.dailyscore.app.data.DSIeltsProgress,
    todayDone: Boolean,
    modifier: Modifier = Modifier,
) {
    DsCard(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "英语单词",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (todayDone) {
                DsTag(text = "今天已完成 ✓", color = DsColors.success)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "第 ${progress.currentDay} 天 / 共 ${progress.totalDays} 天 · 今天 ${progress.dailyWords} 词 · 还剩 ${progress.remainingDays} 天",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        androidx.compose.material3.LinearProgressIndicator(
            progress = { progress.fraction.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "已背 ${progress.learnedWords} / ${progress.totalWords} 词",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------- 得分环 ----------

@Composable
private fun ScoreRingCard(result: DayScoreResult?, items: List<PlannedItemEntity>) {
    val score = result?.score
    val grade = score?.grade ?: "-"
    val gradeColor = DsColors.gradeColor(grade)
    val fraction = ((score?.total ?: 0) / 100.0).coerceIn(0.0, 1.0)
    val ringTrack = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val scoredItems = items.filter { it.isScored && it.included }
    val doneCount = scoredItems.count { it.status == ItemStatus.Done }

    DsCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(132.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeWidth = 14.dp.toPx()
                    val inset = strokeWidth / 2f
                    val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                    val topLeft = Offset(inset, inset)
                    drawArc(
                        color = ringTrack,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth),
                    )
                    if (fraction > 0.0) {
                        drawArc(
                            color = gradeColor,
                            startAngle = -90f,
                            sweepAngle = 360f * fraction.toFloat(),
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${score?.total ?: 0}",
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif,
                        color = gradeColor,
                    )
                    Text(
                        text = "/ 100",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    color = gradeColor.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = "$grade 级",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        color = gradeColor,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                StatLine(title = "早间", value = score?.morning ?: 0.0, max = 10.0)
                StatLine(
                    title = "作息",
                    value = result?.sleep ?: 0.0,
                    max = 10.0,
                    tint = if ((result?.sleep ?: 0.0) < 5.0) DsColors.warning else null,
                )
                StatLine(title = "任务", value = score?.taskPoints ?: 0.0, max = 80.0)
                Text(
                    text = "已完成 $doneCount / ${scoredItems.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatLine(title: String, value: Double, max: Double, tint: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "${formatPoints(value)}/${max.toInt()}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = tint ?: MaterialTheme.colorScheme.onSurface,
        )
    }
}

// ---------- 早间确认入口 ----------

@Composable
private fun ConfirmPlanCard(now: LocalDateTime, onClick: () -> Unit) {
    val isLate = now.toLocalTime() >= LocalTime.of(9, 0)
    val shape = RoundedCornerShape(20.dp)
    val primary = MaterialTheme.colorScheme.primary
    val gradient = Brush.horizontalGradient(listOf(primary, primary.copy(alpha = 0.72f)))
    val textColor = if (isLate) MaterialTheme.colorScheme.onSurface else Color.White
    val subColor = if (isLate) MaterialTheme.colorScheme.onSurfaceVariant else Color.White.copy(alpha = 0.85f)
    val background = if (isLate) {
        Modifier.background(MaterialTheme.colorScheme.surface, shape)
    } else {
        Modifier.background(gradient, shape)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (isLate) "确认今日计划（早间分已过时）" else "确认今日计划",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (isLate) "现在确认可以拿到任务分，但早间分已经是 0" else "8:30 前锁定才能拿满 10 分早间分",
                style = MaterialTheme.typography.bodySmall,
                color = subColor,
            )
        }
        Text(text = "›", fontSize = 22.sp, color = textColor)
    }
}

// ---------- 提示条 ----------

@Composable
private fun NoticeBanner(notices: List<PlannedItemEntity>) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DsColors.warning.copy(alpha = 0.12f))
            .clickable { expanded = !expanded }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "提示 ${notices.size} 条",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.bodySmall,
                color = DsColors.warning,
            )
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            notices.forEach { notice ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(text = notice.title, style = MaterialTheme.typography.bodyMedium)
                    val range = formatRange(notice.startAt(), notice.endAt())
                    if (range != "随时") {
                        Text(
                            text = range,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

// ---------- 项目行 ----------

@Composable
private fun TimelineRow(
    item: PlannedItemEntity,
    entry: ItemScore?,
    now: LocalDateTime,
    indent: Boolean,
    isMenuExpanded: Boolean,
    canEdit: Boolean,
    canDelete: Boolean,
    canGiveUp: Boolean,
    canCopy: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDismissMenu: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onGiveUp: () -> Unit,
    onCopy: () -> Unit,
    onAiAdjust: () -> Unit = {},
    quietLabel: String? = null,
    onQuietToggle: () -> Unit = {},
    onCheckIn: () -> Unit,
    onStartFocus: () -> Unit,
    onStopFocus: () -> Unit,
    onShowTimer: () -> Unit,
    onComplete: () -> Unit,
) {
    val start = item.startAt()
    val end = item.endAt()
    val isDone = item.status == ItemStatus.Done
    val isSkipped = item.status == ItemStatus.Skipped
    val isFocusing = item.focusStartedAt != null
    val isCurrent = !isDone && !isSkipped && start != null && end != null &&
        !now.isBefore(start) && !now.isAfter(end)
    val isOverdue = !isDone && !isSkipped && item.kind != ItemKind.Notice &&
        end != null && now.isAfter(end)
    val canCheckIn = start != null && !now.isBefore(start.minusMinutes(15)) &&
        (end == null || !now.isAfter(end))
    val canComplete = start == null || !now.isBefore(start.minusMinutes(15))

    val startedAt = item.focusStartedAt?.let { DSTime.toDateTime(it) }
    val runningSeconds = if (startedAt != null) {
        maxOf(0L, Duration.between(startedAt, now).seconds).toInt()
    } else {
        0
    }
    val focusedSeconds = item.focusSeconds + runningSeconds
    val estimatedMinutes = maxOf(item.estMinutes ?: 30, 1)
    val focusFraction = (focusedSeconds.toFloat() / (estimatedMinutes * 60)).coerceIn(0f, 1f)

    val primary = MaterialTheme.colorScheme.primary
    val trackColor = DsColors.trackColor(item.track)
    val barColor: Color = when {
        isSkipped -> MaterialTheme.colorScheme.outline
        isOverdue -> DsColors.warning
        isCurrent -> primary
        isDone -> DsColors.success
        item.kind == ItemKind.StudyTask -> trackColor
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val rowAlpha = when {
        isDone -> 0.62f
        isSkipped -> 0.55f
        else -> 1f
    }
    val shape = RoundedCornerShape(16.dp)
    val cardColor = if (isCurrent) primary.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface

    Box {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(rowAlpha)
                .padding(start = if (indent) 20.dp else 0.dp)
                .drawBehind {
                    val barWidth = 4.dp.toPx()
                    val vertical = 10.dp.toPx()
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(0f, vertical),
                        size = Size(barWidth, size.height - vertical * 2),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                    )
                },
            shape = shape,
            color = cardColor,
            shadowElevation = 1.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(item.id, isDone, isSkipped) {
                            detectTapGestures(
                                onTap = { onTap() },
                                onLongPress = {
                                    if (canEdit || canDelete || canGiveUp || canCopy) onLongPress()
                                },
                            )
                        },
                ) {
                    // 时间 + 标签 + 得分
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatRange(start, end),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = if (isOverdue) DsColors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (isOverdue) {
                            Spacer(Modifier.width(6.dp))
                            DsTag(text = "已过时", color = DsColors.warning)
                        }
                        if (isSkipped) {
                            Spacer(Modifier.width(6.dp))
                            DsTag(text = "已放弃", color = MaterialTheme.colorScheme.outline)
                        }
                        if (Tutorial.isTutorial(item)) {
                            DsTag(text = "导引 · 不计分", color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.weight(1f))
                        if (item.isScored && item.included && entry != null) {
                            Text(
                                text = "${formatPoints(entry.earned)} / ${formatPoints(entry.maxPoints)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(Modifier.height(5.dp))

                    // 标题（最多两行）
                    Row(verticalAlignment = Alignment.Top) {
                        if (isDone) {
                            Text(
                                text = "✓",
                                color = DsColors.success,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textDecoration = if (isSkipped) TextDecoration.LineThrough else null,
                            color = if (isDone || isSkipped) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    // 元信息：类型 · 地点 · 学习线
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = kindTitle(item.kind),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        if (item.place != PlaceKind.Any) {
                            Text(
                                text = " · ${placeTitle(item.place)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        if (item.kind == ItemKind.StudyTask) {
                            Text(
                                text = " · ",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(trackColor, CircleShape),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = trackTitle(item.track),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }

                    // 学习任务专注进度
                    if (item.kind == ItemKind.StudyTask) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { focusFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp)),
                            color = trackColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isFocusing) {
                                "计时中 · 已专注 ${focusedSeconds / 60} 分钟"
                            } else {
                                "已专注 ${focusedSeconds / 60} / 预计 $estimatedMinutes 分钟"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (isFocusing) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 底部操作区
                Spacer(Modifier.height(8.dp))
                if (isDone) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val completedAt = item.completedAt?.let { DSTime.toDateTime(it) }
                        Text(
                            text = "完成于 ${formatTime(completedAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(10.dp))
                        LocationResult(match = item.locationMatch)
                        Spacer(Modifier.weight(1f))
                    }
                } else if (!isSkipped) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (item.isAttendance) {
                            Button(
                                onClick = onCheckIn,
                                enabled = canCheckIn,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) { Text("签到") }
                        } else {
                            if (item.kind == ItemKind.StudyTask) {
                                if (isFocusing) {
                                    OutlinedButton(
                                        onClick = onStopFocus,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) { Text("结束专注") }
                                    TextButton(
                                        onClick = onShowTimer,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                    ) { Text("查看计时") }
                                } else {
                                    OutlinedButton(
                                        onClick = onStartFocus,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) { Text("开始专注") }
                                }
                            }
                            Button(
                                onClick = onComplete,
                                enabled = canComplete,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) { Text("完成") }
                        }
                        Spacer(Modifier.weight(1f))
                    }
                } else {
                    Text(
                        text = "已放弃 · 计 0 分",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        DropdownMenu(expanded = isMenuExpanded, onDismissRequest = onDismissMenu) {
            if (canEdit) {
                DropdownMenuItem(
                    text = { Text("编辑") },
                    onClick = onEdit,
                )
            }
            if (canDelete) {
                DropdownMenuItem(
                    text = { Text("删除") },
                    onClick = onDelete,
                )
            }
            if (canCopy) {
                DropdownMenuItem(
                    text = { Text("复制到其他天…") },
                    onClick = onCopy,
                )
                if (item.status != ItemStatus.Done) {
                    DropdownMenuItem(
                        text = { Text("用 AI 调整…") },
                        onClick = onAiAdjust,
                    )
                }
            }
            if (quietLabel != null) {
                DropdownMenuItem(
                    text = { Text(quietLabel) },
                    onClick = onQuietToggle,
                )
            }
            if (canGiveUp) {
                DropdownMenuItem(
                    text = { Text("放弃（计 0 分）") },
                    onClick = onGiveUp,
                )
            }
        }
    }
}

@Composable
private fun LocationResult(match: LocationMatch?) {
    val (text, color) = when (match) {
        LocationMatch.InPlace -> "在计划地点" to DsColors.success
        LocationMatch.Outside -> "不在计划地点" to DsColors.warning
        LocationMatch.Unknown -> "定位失败" to MaterialTheme.colorScheme.onSurfaceVariant
        LocationMatch.NotRequired, null -> return
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
    )
}
