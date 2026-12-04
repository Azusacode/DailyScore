// app/src/main/java/com/dailyscore/app/ui/StatsScreen.kt
// 统计页：得分折线图（Canvas 自绘）、学习线完成率条、关键指标卡。
// 对应 iOS StatsView.swift（不做「本周回顾」）。
@file:OptIn(ExperimentalMaterial3Api::class)

package com.dailyscore.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.dailyscore.app.data.CustomTrackRule
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.StatsTrackConfig
import com.dailyscore.app.data.TrackDisplayConfig
import com.dailyscore.app.data.TrackStatEntry
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.isAttendance
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.locationMatch
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.scoring.AppRules
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

// ---------- 数据模型 ----------

private enum class StatsPeriod(val title: String, val days: Int) {
    Week("近 7 天", 7),
    Month("近 30 天", 30),
}

private data class ScorePoint(val date: LocalDate, val total: Int, val grade: String)

private data class TrackStat(val track: String, val done: Int, val total: Int) {
    val rate: Double get() = if (total <= 0) 0.0 else done.toDouble() / total
}

private data class Metric(val title: String, val value: String, val detail: String?)

private data class StatsSnapshot(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val axisTicks: List<LocalDate>,
    val points: List<ScorePoint>,
    val trackStats: List<TrackStatEntry>,
    val availableBuiltIn: List<Pair<String, String>>,
    val metrics: List<Metric>,
)

private val TRACK_ORDER = listOf("dk", "ip", "iw", "my")

// ---------- 页面 ----------

@Composable
fun StatsScreen(repo: DayRepository, refreshTick: Int = 0) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var period by remember { mutableStateOf(StatsPeriod.Week) }
    var snapshot by remember { mutableStateOf<StatsSnapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var trackEditOpen by remember { mutableStateOf(false) }
    var configTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick, period, configTick) {
        loading = true
        snapshot = null
        try {
            snapshot = loadStats(context, repo, period)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: "统计加载失败"
        } finally {
            loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "统计",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.weight(1f))
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "period") {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    StatsPeriod.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = period == option,
                            onClick = { period = option },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = StatsPeriod.entries.size,
                            ),
                            label = { Text(option.title) },
                        )
                    }
                }
            }

            val data = snapshot
            if (data == null) {
                item(key = "loading") {
                    Box(modifier = Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        if (loading) {
                            CircularProgressIndicator()
                        } else {
                            Text(
                                text = "还没有可统计的数据",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else if (data.points.isEmpty()) {
                item(key = "empty") {
                    DsCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "还没有可统计的数据",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "完成今天的计划后，这里会出现得分趋势。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                item(key = "chart") { ScoreChartCard(snapshot = data) }
                item(key = "tracks") {
                    TrackBarsCard(
                        stats = data.trackStats,
                        onEdit = { trackEditOpen = true },
                    )
                }
                item(key = "metrics") { MetricsGrid(metrics = data.metrics) }
            }
        }
    }

    val message = errorText
    if (message != null) {
        AlertDialog(
            onDismissRequest = { errorText = null },
            title = { Text("统计加载失败") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { errorText = null }) { Text("好") } },
        )
    }

    val currentBuiltIn = snapshot?.availableBuiltIn
    if (trackEditOpen && currentBuiltIn != null) {
        TrackConfigDialog(
            availableBuiltIn = currentBuiltIn,
            initial = StatsTrackConfig.load(context, currentBuiltIn.map { it.first }.toSet()),
            onDismiss = { trackEditOpen = false },
            onSave = { updated ->
                StatsTrackConfig.save(context, updated)
                trackEditOpen = false
                configTick += 1
            },
        )
    }
}

// ---------- 折线图 ----------

@Composable
private fun ScoreChartCard(snapshot: StatsSnapshot) {
    val primary = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val targetLineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
    DsCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "每日得分",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth().height(190.dp)) {
            Column(
                modifier = Modifier.width(32.dp).fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                listOf("100", "80", "60", "40", "20", "0").forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.width(6.dp))

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val hPad = 10.dp.toPx()
                    val plotWidth = (size.width - hPad * 2).coerceAtLeast(1f)
                    val height = size.height
                    val startDay = snapshot.startDate.toEpochDay()
                    val spanDays = maxOf(1L, snapshot.endDate.toEpochDay() - startDay)
                    fun xOfDate(date: LocalDate): Float =
                        hPad + ((date.toEpochDay() - startDay).toFloat() / spanDays.toFloat()) * plotWidth
                    fun xOf(point: ScorePoint): Float = xOfDate(point.date)

                    fun yOf(total: Int): Float = height * (1f - (total / 100f).coerceIn(0f, 1f))

                    // 横向参考线：0 / 20 / 40 / 60 / 80 / 100
                    listOf(0, 20, 40, 60, 80, 100).forEach { value ->
                        val y = yOf(value)
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    // 纵向刻度参考线
                    snapshot.axisTicks.forEach { tick ->
                        val x = xOfDate(tick)
                        drawLine(
                            color = gridColor,
                            start = Offset(x, 0f),
                            end = Offset(x, height),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    // 80 分目标虚线
                    val y80 = yOf(80)
                    drawLine(
                        color = targetLineColor,
                        start = Offset(0f, y80),
                        end = Offset(size.width, y80),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
                    )

                    if (snapshot.points.isNotEmpty()) {
                        val linePath = Path()
                        val areaPath = Path()
                        snapshot.points.forEachIndexed { index, point ->
                            val x = xOf(point)
                            val y = yOf(point.total)
                            if (index == 0) {
                                linePath.moveTo(x, y)
                                areaPath.moveTo(x, y)
                            } else {
                                linePath.lineTo(x, y)
                                areaPath.lineTo(x, y)
                            }
                        }
                        if (snapshot.points.size >= 2) {
                            val lastX = xOf(snapshot.points.last())
                            val firstX = xOf(snapshot.points.first())
                            areaPath.lineTo(lastX, height)
                            areaPath.lineTo(firstX, height)
                            areaPath.close()
                            drawPath(
                                path = areaPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(primary.copy(alpha = 0.22f), Color.Transparent),
                                    startY = 0f,
                                    endY = height,
                                ),
                            )
                            drawPath(
                                path = linePath,
                                color = primary,
                                style = Stroke(
                                    width = 2.5.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                ),
                            )
                        }
                        snapshot.points.forEach { point ->
                            drawCircle(
                                color = DsColors.gradeColor(point.grade),
                                radius = 4.dp.toPx(),
                                center = Offset(xOf(point), yOf(point.total)),
                            )
                        }
                    }
                }

                Text(
                    text = "目标 80",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        val textMeasurer = rememberTextMeasurer()
        val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
        val labelStyle = MaterialTheme.typography.labelSmall.merge(TextStyle(color = labelColor))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 38.dp)
                .height(18.dp),
        ) {
            val hPad = 10.dp.toPx()
            val plotWidth = (size.width - hPad * 2).coerceAtLeast(1f)
            val startDay = snapshot.startDate.toEpochDay()
            val spanDays = maxOf(1L, snapshot.endDate.toEpochDay() - startDay)
            var lastRight = Float.NEGATIVE_INFINITY
            val minGap = 4.dp.toPx()
            snapshot.axisTicks.forEach { tick ->
                val text = formatMonthDay(tick)
                val measured = textMeasurer.measure(text, style = labelStyle)
                val centerX = hPad + ((tick.toEpochDay() - startDay).toFloat() / spanDays.toFloat()) * plotWidth
                val x = (centerX - measured.size.width / 2f).coerceIn(0f, (size.width - measured.size.width).coerceAtLeast(0f))
                if (x >= lastRight + minGap) {
                    drawText(measured, topLeft = Offset(x, 0f))
                    lastRight = x + measured.size.width
                }
            }
        }
    }
}

// ---------- 学习线完成率 ----------

@Composable
private fun TrackBarsCard(
    stats: List<TrackStatEntry>,
    onEdit: () -> Unit,
) {
    DsCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "学习任务完成率",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onEdit) {
                Text("编辑")
            }
        }
        Spacer(Modifier.height(6.dp))
        if (stats.isEmpty()) {
            Text(
                text = "未启用任何学习线，点右上角「编辑」勾选。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            stats.forEach { stat ->
                val barColor = stat.colorHex?.let { Color(it) } ?: DsColors.trackColor(stat.id)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stat.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(76.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        if (stat.total > 0 && stat.rate > 0.0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(stat.rate.toFloat().coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(barColor),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (stat.total <= 0) "—" else formatPercent(stat.done, stat.total),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(40.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackConfigDialog(
    availableBuiltIn: List<Pair<String, String>>,
    initial: TrackDisplayConfig,
    onDismiss: () -> Unit,
    onSave: (TrackDisplayConfig) -> Unit,
) {
    var enabled by remember { mutableStateOf(initial.enabledBuiltIn) }
    var customRules by remember { mutableStateOf(initial.customRules) }
    var newName by remember { mutableStateOf("") }
    var newKeywords by remember { mutableStateOf("") }
    var newColor by remember { mutableStateOf(StatsTrackConfig.colorPresets.first().second) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义学习任务分类") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("内置学习线", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                availableBuiltIn.forEach { (id, title) ->
                    val checked = id in enabled
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                enabled = if (isChecked) enabled + id else enabled - id
                            },
                        )
                        Text(text = title, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                if (customRules.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text("自定义分类", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    customRules.forEach { rule ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color(rule.colorHex)),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rule.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = rule.keywords.joinToString(" "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { customRules = customRules.filterNot { it.id == rule.id } }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text("添加自定义分类", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                androidx.compose.material3.OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("分类名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                androidx.compose.material3.OutlinedTextField(
                    value = newKeywords,
                    onValueChange = { newKeywords = it },
                    label = { Text("关键词（空格分隔）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("颜色：", style = MaterialTheme.typography.labelSmall)
                    StatsTrackConfig.colorPresets.forEach { (label, hex) ->
                        TextButton(onClick = { newColor = hex }) {
                            Text(
                                text = if (newColor == hex) "● $label" else label,
                                color = Color(hex),
                                fontWeight = if (newColor == hex) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
                TextButton(
                    onClick = {
                        val name = newName.trim()
                        val kws = newKeywords.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                        if (name.isNotEmpty() && kws.isNotEmpty()) {
                            customRules = customRules + CustomTrackRule(name = name, keywords = kws, colorHex = newColor)
                            newName = ""
                            newKeywords = ""
                        }
                    },
                    enabled = newName.isNotBlank() && newKeywords.isNotBlank(),
                ) { Text("＋ 添加分类") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(TrackDisplayConfig(enabledBuiltIn = enabled, customRules = customRules)) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

// ---------- 指标卡 ----------

@Composable
private fun MetricsGrid(metrics: List<Metric>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        metrics.chunked(2).forEach { rowMetrics ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowMetrics.forEach { metric ->
                    MetricCard(metric = metric, modifier = Modifier.weight(1f))
                }
                if (rowMetrics.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MetricCard(metric: Metric, modifier: Modifier = Modifier) {
    DsCard(modifier = modifier) {
        Text(
            text = metric.value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = metric.title,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val detail = metric.detail
        if (detail != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- 统计计算 ----------

private suspend fun loadStats(
    context: android.content.Context,
    repo: DayRepository,
    period: StatsPeriod,
): StatsSnapshot {
    // 在 LaunchedEffect（主线程协程）里被挂起调用，Room 的 suspend DAO 会自己切到 IO 线程。
    val today = LocalDate.now()
    val start = today.minusDays((period.days - 1).toLong())
    val rules = AppRules.default

    val availableBuiltIn = StatsTrackConfig.availableBuiltInTracks(repo.currentTracksJson())
    val trackConfig = StatsTrackConfig.load(context, availableBuiltIn.map { it.first }.toSet())

    val days: List<Pair<DayRecordEntity, LocalDate>> = repo.allDays()
        .mapNotNull { record ->
            val date = runCatching { LocalDate.parse(record.date) }.getOrNull()
                ?: return@mapNotNull null
            if (date.isBefore(start) || date.isAfter(today)) null else record to date
        }
        .sortedBy { (_, date) -> date }
        .distinctBy { (_, date) -> date }

    val step = if (period == StatsPeriod.Week) 1 else 7
    val axisTicks = buildList {
        var cursor = start
        var index = 0
        while (!cursor.isAfter(today)) {
            if (index % step == 0) add(cursor)
            cursor = cursor.plusDays(1)
            index += 1
        }
    }

    val points = ArrayList<ScorePoint>(days.size)
    val allItems = ArrayList<com.dailyscore.app.data.PlannedItemEntity>()
    var scoreSum = 0
    var attendanceTotal = 0
    var attendanceOnTime = 0
    var doneTotal = 0
    var onTimeDone = 0
    var locatedTotal = 0
    var inPlace = 0
    var lateNight = 0
    var focusSeconds = 0

    for ((record, date) in days) {
        val items = repo.orderedItems(record)
        allItems += items
        val total = record.finalScore ?: repo.score(record).score.total
        scoreSum += total
        points += ScorePoint(date = date, total = total, grade = DsColors.gradeForTotal(total))

        for (item in items) {
            focusSeconds += item.focusSeconds

            if (item.isAttendance) {
                attendanceTotal += 1
                val startAt = item.startAt()
                val completedAt = item.completedAt?.let { DSTime.toDateTime(it) }
                if (item.status == ItemStatus.Done && startAt != null && completedAt != null &&
                    !completedAt.isAfter(startAt.plusMinutes(rules.checkInMinutes.toLong()))
                ) {
                    attendanceOnTime += 1
                }
            }

            if (item.status == ItemStatus.Done && item.kind != ItemKind.Notice) {
                doneTotal += 1
                val completedAt = item.completedAt?.let { DSTime.toDateTime(it) }
                if (completedAt != null) {
                    val deadline = item.endAt()
                        ?: LocalDateTime.of(item.startAt()?.toLocalDate() ?: date, LocalTime.of(rules.nightCutoffHour, 0))
                    if (!completedAt.isAfter(deadline)) onTimeDone += 1
                    if (completedAt.hour >= rules.nightCutoffHour) lateNight += 1
                }
                when (item.locationMatch) {
                    LocationMatch.InPlace -> {
                        locatedTotal += 1
                        inPlace += 1
                    }

                    LocationMatch.Outside, LocationMatch.Unknown -> locatedTotal += 1
                    LocationMatch.NotRequired, null -> Unit
                }
            }
        }
    }

    val trackStats = StatsTrackConfig.computeStats(allItems, availableBuiltIn, trackConfig)

    val average = if (points.isEmpty()) 0.0 else scoreSum.toDouble() / points.size
    val focusHours = focusSeconds / 3600.0

    val metrics = listOf(
        Metric(
            title = "平均分",
            value = String.format(Locale.US, "%.1f", average),
            detail = "${points.size} 天",
        ),
        Metric(
            title = "出席率",
            value = formatPercent(attendanceOnTime, attendanceTotal),
            detail = "$attendanceOnTime/$attendanceTotal 次按时签到",
        ),
        Metric(
            title = "按时完成率",
            value = formatPercent(onTimeDone, doneTotal),
            detail = "$onTimeDone/$doneTotal 项",
        ),
        Metric(
            title = "计划地点完成率",
            value = formatPercent(inPlace, locatedTotal),
            detail = "$inPlace/$locatedTotal 项",
        ),
        Metric(
            title = "22 点后完成",
            value = "$lateNight 次",
            detail = "只算 ${(rules.afterNightFactor * 100).roundToInt()}% 的时间系数",
        ),
        Metric(
            title = "累计专注",
            value = String.format(Locale.US, "%.1f 小时", focusHours),
            detail = "计时累计",
        ),
    )

    return StatsSnapshot(
        startDate = start,
        endDate = today,
        axisTicks = axisTicks,
        points = points,
        trackStats = trackStats,
        availableBuiltIn = availableBuiltIn,
        metrics = metrics,
    )
}
