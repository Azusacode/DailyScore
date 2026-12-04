// app/src/main/java/com/dailyscore/app/ui/WeekPlanView.kt
// 周视图：看这一周的 7 天，点今天回日视图，点其他天进入那天的计划。
// 对应 iOS Views/WeekPlanView.swift，规则见 W2：范围今天往前 7 天、往后 21 天。
package com.dailyscore.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dailyscore.app.data.DSDayMark
import com.dailyscore.app.data.DSDayRole
import com.dailyscore.app.data.DSMonthMarks
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.startAt
import com.dailyscore.app.model.ItemKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

private enum class PlanCalendarMode(val title: String) {
    Week("周"),
    Month("月"),
}

/** 周视图里一天要显示的内容。 */
private data class WeekDayUi(
    val day: LocalDate,
    val role: DSDayRole,
    val record: DayRecordEntity? = null,
    val total: Int? = null,
    val grade: String? = null,
    val plannedCount: Int = 0,
    val plannedWeight: Double = 0.0,
    val preview: List<String> = emptyList(),
)

/**
 * 周视图。
 *
 * @param onSwitchToDay 点今天（或左上角「日」）切回日视图。
 * @param onOpenDay 点其他有记录的天，进入那天的计划页。
 */
@Composable
fun WeekPlanView(
    repo: DayRepository,
    refreshTick: Int = 0,
    nowDate: LocalDate = LocalDate.now(),
    initialWeekStart: LocalDate? = null,
    onWeekShift: (LocalDate) -> Unit = {},
    onSwitchToDay: () -> Unit = {},
    onOpenDay: (LocalDate) -> Unit = {},
) {
    val thisWeekStart = remember(nowDate) { DayPlanning.weekDays(nowDate).first() }
    // 首日可以来自上层（从某天计划页返回时保持原来那一周）。
    var weekStart by remember(nowDate) {
        mutableStateOf(initialWeekStart?.let { DayPlanning.weekDays(it).first() } ?: thisWeekStart)
    }
    var daysUi by remember { mutableStateOf<List<WeekDayUi>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var mode by remember { mutableStateOf(PlanCalendarMode.Week) }
    val thisMonth = remember(nowDate) { YearMonth.from(nowDate) }
    var selectedMonth by remember(nowDate) { mutableStateOf(thisMonth) }
    var monthMarks by remember { mutableStateOf<Map<LocalDate, DSDayMark>>(emptyMap()) }
    var selectedOutOfRangeDay by remember { mutableStateOf<LocalDate?>(null) }

    var editorDay by remember { mutableStateOf<DayRecordEntity?>(null) }
    var aiHintDate by remember { mutableStateOf<LocalDate?>(null) }
    var aiPlanOpen by remember { mutableStateOf(false) }
    var localReloadTick by remember { mutableStateOf(0) }

    val days = remember(weekStart) { (0L until 7L).map { weekStart.plusDays(it) } }
    val isCurrentWeek = weekStart == thisWeekStart

    LaunchedEffect(weekStart, refreshTick, localReloadTick, mode) {
        if (mode != PlanCalendarMode.Week) return@LaunchedEffect
        loading = true
        try {
            // 未来几天没有记录时要用网页排程生成（Rhino），放到 IO 线程，避免卡界面。
            daysUi = withContext(Dispatchers.IO) {
                days.map { day -> loadDay(repo, day, nowDate) }
            }
            errorText = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(selectedMonth, refreshTick, mode) {
        if (mode != PlanCalendarMode.Month) return@LaunchedEffect
        selectedOutOfRangeDay = null
        try {
            monthMarks = withContext(Dispatchers.IO) {
                DSMonthMarks.marks(selectedMonth, repo.currentSnapshotJson())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            monthMarks = emptyMap()
        }
    }

    fun canShift(by: Long): Boolean {
        val target = weekStart.plusDays(by)
        val earliest = nowDate.minusDays(DayPlanning.planningPastDays.toLong())
        val latest = nowDate.plusDays(DayPlanning.planningFutureDays.toLong())
        return !target.isBefore(earliest) && !target.isAfter(latest)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // 顶栏：左上角「日 / 周」切换 + 标题 +「周 / 月」切换。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DayWeekSwitch(weekMode = true, onChange = { week -> if (!week) onSwitchToDay() })
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (mode == PlanCalendarMode.Week) "周视图" else "月视图",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (mode == PlanCalendarMode.Week) {
                        if (isCurrentWeek) "本周" else rangeText(weekStart)
                    } else {
                        "${selectedMonth.year}年${selectedMonth.monthValue}月"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SingleChoiceSegmentedButtonRow {
                PlanCalendarMode.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = mode == option,
                        onClick = { mode = option },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = PlanCalendarMode.entries.size,
                        ),
                        label = { Text(option.title) },
                    )
                }
            }
        }

        if (mode == PlanCalendarMode.Month) {
            MonthPlanContent(
                selectedMonth = selectedMonth,
                thisMonth = thisMonth,
                nowDate = nowDate,
                marks = monthMarks,
                selectedOutOfRangeDay = selectedOutOfRangeDay,
                onSelectMonth = { selectedMonth = it },
                onTapDay = { date ->
                    when {
                        date == nowDate -> onSwitchToDay()
                        DayPlanning.isWithinPlanningRange(date, nowDate) -> onOpenDay(date)
                        else -> selectedOutOfRangeDay = date
                    }
                },
            )
            return@Column
        }

        // 周切换：‹ 12月1日 – 12月7日 ›
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = {
                if (canShift(-7)) {
                    weekStart = weekStart.minusDays(7)
                    onWeekShift(weekStart)
                }
            }, enabled = canShift(-7)) {
                Text("‹", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = rangeText(weekStart),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = {
                if (canShift(7)) {
                    weekStart = weekStart.plusDays(7)
                    onWeekShift(weekStart)
                }
            }, enabled = canShift(7)) {
                Text("›", style = MaterialTheme.typography.titleLarge)
            }
            if (!isCurrentWeek) {
                TextButton(onClick = {
                    weekStart = thisWeekStart
                    onWeekShift(thisWeekStart)
                }) { Text("本周") }
            }
        }

        if (loading && daysUi.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(daysUi, key = { it.day.toString() }) { ui ->
                WeekDayRow(
                    ui = ui,
                    onClick = {
                        if (ui.role == DSDayRole.Today) {
                            onSwitchToDay()
                        } else if (ui.record != null) {
                            onOpenDay(ui.day)
                        }
                    },
                    onQuickAdd = {
                        ui.record?.let { editorDay = it }
                    },
                    onAiPlan = {
                        aiHintDate = ui.day
                        aiPlanOpen = true
                    },
                )
            }
            val message = errorText
            if (message != null) {
                item(key = "error") {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    val targetEditorDay = editorDay
    if (targetEditorDay != null) {
        ItemEditorSheet(
            repo = repo,
            day = targetEditorDay,
            item = null,
            now = java.time.LocalDateTime.now(),
            onDismiss = { editorDay = null },
            onSaved = {
                editorDay = null
                localReloadTick += 1
            },
        )
    }

    if (aiPlanOpen) {
        AIPlanDialog(
            repo = repo,
            today = nowDate,
            initialHintDate = aiHintDate,
            onDismiss = { aiPlanOpen = false },
            onAdded = { _, _ -> localReloadTick += 1 },
        )
    }
}

/** 读一天的数据（未来没有记录会生成；过去没有记录返回 null）。 */
private suspend fun loadDay(repo: DayRepository, day: LocalDate, nowDate: LocalDate): WeekDayUi {
    val role = DayPlanning.role(day, nowDate)
    val record = DayPlanning.dayForPlanning(repo, day, nowDate)
        ?: return WeekDayUi(day = day, role = role)
    val items = repo.orderedItems(record)
    val planned = items.filter { it.kind != ItemKind.Notice && it.included }
    val score = if (role != DSDayRole.Future) runCatching { repo.score(record).score }.getOrNull() else null
    val preview = items
        .filter { it.kind != ItemKind.Notice }
        .take(3)
        .map { "${formatRange(it.startAt(), it.endAt())}  ${it.title}" }
    return WeekDayUi(
        day = day,
        role = role,
        record = record,
        total = score?.total,
        grade = score?.grade,
        plannedCount = planned.size,
        plannedWeight = planned.sumOf { it.weight },
        preview = preview,
    )
}

@Composable
private fun WeekDayRow(
    ui: WeekDayUi,
    onClick: () -> Unit,
    onQuickAdd: () -> Unit = {},
    onAiPlan: () -> Unit = {},
) {
    val enabled = ui.role == DSDayRole.Today || ui.record != null
    val canPlan = ui.role != DSDayRole.Past && ui.record != null
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = DSCopyDates.label(ui.day),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                RoleTag(ui.role, ui.record)
                Spacer(Modifier.weight(1f))
                if (ui.role != DSDayRole.Future && ui.record != null && ui.total != null) {
                    Text(
                        text = "${ui.total} 分 · ${ui.grade}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = DsColors.gradeColor(ui.grade ?: "D"),
                    )
                } else if (ui.role == DSDayRole.Future && ui.record != null) {
                    Text(
                        text = "计划 ${ui.plannedCount} 项 · 权重 ${formatPoints(ui.plannedWeight)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canPlan) {
                    TextButton(
                        onClick = onQuickAdd,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    ) {
                        Text("＋", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (ui.preview.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ui.preview.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            } else if (ui.role == DSDayRole.Future && ui.record != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "还没有安排",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onQuickAdd,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) { Text("＋ 添加") }
                    TextButton(
                        onClick = onAiPlan,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) { Text("✨ 一句话规划") }
                }
            } else if (ui.role == DSDayRole.Past && ui.record == null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "这一天没有记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RoleTag(role: DSDayRole, record: DayRecordEntity?) {
    when (role) {
        DSDayRole.Today -> DsTag(text = "今天", color = MaterialTheme.colorScheme.primary)
        DSDayRole.Future -> DsTag(text = "未来", color = MaterialTheme.colorScheme.onSurfaceVariant)
        DSDayRole.Past -> if (record?.planLockedAt != null) {
            DsTag(text = "已锁定", color = DsColors.success)
        } else {
            DsTag(text = "过去", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val MONTH_EXAM_COLOR = Color(0xFFE5484D)
private val MONTH_HOLIDAY_COLOR = Color(0xFF30A46C)
private val MONTH_CLASS_COLOR = Color(0xFF3B82F6)
private val MONTH_WORK_COLOR = Color(0xFFF59E0B)

@Composable
private fun MonthPlanContent(
    selectedMonth: YearMonth,
    thisMonth: YearMonth,
    nowDate: LocalDate,
    marks: Map<LocalDate, DSDayMark>,
    selectedOutOfRangeDay: LocalDate?,
    onSelectMonth: (YearMonth) -> Unit,
    onTapDay: (LocalDate) -> Unit,
) {
    val minMonth = remember(thisMonth) { thisMonth.minusMonths(2) }
    val maxMonth = remember(thisMonth) { thisMonth.plusMonths(3) }
    val canPrev = selectedMonth.isAfter(minMonth)
    val canNext = selectedMonth.isBefore(maxMonth)

    val firstDay = selectedMonth.atDay(1)
    val leadingBlanks = firstDay.dayOfWeek.value - 1 // 周一 = 0 .. 周日 = 6
    val totalDays = selectedMonth.lengthOfMonth()
    val cells: List<LocalDate?> = buildList {
        repeat(leadingBlanks) { add(null) }
        for (d in 1..totalDays) add(selectedMonth.atDay(d))
        while (size % 7 != 0) add(null)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { if (canPrev) onSelectMonth(selectedMonth.minusMonths(1)) }, enabled = canPrev) {
                Text("‹", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = "${selectedMonth.year}年${selectedMonth.monthValue}月",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = { if (canNext) onSelectMonth(selectedMonth.plusMonths(1)) }, enabled = canNext) {
                Text("›", style = MaterialTheme.typography.titleLarge)
            }
            if (selectedMonth != thisMonth) {
                TextButton(onClick = { onSelectMonth(thisMonth) }) { Text("本月") }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEach { name ->
                Text(
                    text = name,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            cells.chunked(7).forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    week.forEach { date ->
                        if (date == null) {
                            Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
                        } else {
                            MonthDayCell(
                                date = date,
                                isToday = date == nowDate,
                                inRange = DayPlanning.isWithinPlanningRange(date, nowDate),
                                mark = marks[date] ?: DSDayMark(),
                                modifier = Modifier.weight(1f).aspectRatio(1f),
                                onClick = { onTapDay(date) },
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MonthLegendItem(color = MONTH_EXAM_COLOR, label = "考试")
            MonthLegendItem(color = MONTH_HOLIDAY_COLOR, label = "假日")
            MonthLegendItem(color = MONTH_CLASS_COLOR, label = "课程")
            MonthLegendItem(color = MONTH_WORK_COLOR, label = "打工")
        }

        val infoDay = selectedOutOfRangeDay
        if (infoDay != null) {
            val infoMark = marks[infoDay]
            Spacer(Modifier.height(12.dp))
            DsCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = DSCopyDates.label(infoDay),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                val detail = buildList {
                    if (infoMark != null) {
                        addAll(infoMark.titles)
                        if (infoMark.classes) add("课程日")
                        if (infoMark.work) add("打工")
                    }
                }.distinct().joinToString(" · ")
                Text(
                    text = if (detail.isNotEmpty()) detail else "不在 21 天规划范围内，只读预览。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MonthDayCell(
    date: LocalDate,
    isToday: Boolean,
    inRange: Boolean,
    mark: DSDayMark,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val primaryColor: Color? = when {
        mark.exam -> MONTH_EXAM_COLOR
        mark.holiday -> MONTH_HOLIDAY_COLOR
        mark.classes -> MONTH_CLASS_COLOR
        else -> null
    }
    val shape = RoundedCornerShape(10.dp)
    val fillAlpha = 0.28f

    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (isToday) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            when {
                primaryColor != null && mark.work -> {
                    val topLeft = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, 0f)
                        lineTo(0f, size.height)
                        close()
                    }
                    val bottomRight = Path().apply {
                        moveTo(size.width, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(topLeft, color = primaryColor.copy(alpha = fillAlpha))
                    drawPath(bottomRight, color = MONTH_WORK_COLOR.copy(alpha = fillAlpha))
                }

                primaryColor != null -> {
                    drawRect(color = primaryColor.copy(alpha = fillAlpha))
                }

                mark.work -> {
                    drawRect(color = MONTH_WORK_COLOR.copy(alpha = fillAlpha))
                }
            }
        }
        Text(
            text = "${date.dayOfMonth}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
            color = when {
                isToday -> MaterialTheme.colorScheme.primary
                inRange -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun MonthLegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(color.copy(alpha = 0.7f)),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun rangeText(weekStart: LocalDate): String {
    val end = weekStart.plusDays(6)
    return "${weekStart.monthValue}月${weekStart.dayOfMonth}日 – ${end.monthValue}月${end.dayOfMonth}日"
}

/**
 * 左上角的「日 / 周」切换按钮：日视图显示日历图标 +「周」，周视图显示列表图标 +「日」。
 * 图标用 Canvas 画，不额外引入 material-icons 依赖；颜色跟随 MaterialTheme，深色模式自动适配。
 */
@Composable
internal fun DayWeekSwitch(weekMode: Boolean, onChange: (Boolean) -> Unit) {
    val tint = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable { onChange(!weekMode) }
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(17.dp)) {
            val stroke = 1.6.dp.toPx()
            if (!weekMode) {
                // 当前是日视图 → 显示日历图标（切到周视图）。
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(0f, size.height * 0.16f),
                    size = Size(size.width, size.height * 0.8f),
                    cornerRadius = CornerRadius(size.width * 0.16f),
                    style = Stroke(width = stroke),
                )
                drawLine(
                    color = tint,
                    start = Offset(0f, size.height * 0.38f),
                    end = Offset(size.width, size.height * 0.38f),
                    strokeWidth = stroke,
                )
                for (i in 0..2) {
                    val x = size.width * (0.22f + i * 0.28f)
                    drawLine(
                        color = tint,
                        start = Offset(x, size.height * 0.16f),
                        end = Offset(x, size.height * 0.28f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            } else {
                // 当前是周视图 → 显示列表图标（切回日视图）。
                for (i in 0..2) {
                    val y = size.height * (0.22f + i * 0.28f)
                    drawCircle(color = tint, radius = stroke * 0.9f, center = Offset(stroke, y))
                    drawLine(
                        color = tint,
                        start = Offset(stroke * 3.2f, y),
                        end = Offset(size.width, y),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = if (!weekMode) "周" else "日",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
    }
}
