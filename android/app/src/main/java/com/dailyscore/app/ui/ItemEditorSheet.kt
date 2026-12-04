// app/src/main/java/com/dailyscore/app/ui/ItemEditorSheet.kt
// 添加 / 编辑项目的对话框表单。对应 iOS ItemEditorView.swift（不含 AI 功能）。
// 自建项目可选类型：学习任务 / 固定事项 / 健身 / 随时任务；网页排的系统项目类型与权重只读。
@file:OptIn(ExperimentalMaterial3Api::class)

package com.dailyscore.app.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.dailyscore.app.data.DSItemDraft
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.EditingRules
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.Tutorial
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.place
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.PlaceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * 项目编辑对话框。
 *
 * @param item null 表示新增；非 null 表示编辑该项目（系统项目部分字段只读）。
 * @param onSaved 保存 / 删除 / 放弃成功后回调（刷新今日页并关闭）。
 */
@Composable
fun ItemEditorSheet(
    repo: DayRepository,
    day: DayRecordEntity,
    item: PlannedItemEntity? = null,
    now: LocalDateTime = LocalDateTime.now(),
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    tutorial: Boolean = false,
    onTutorialCancel: () -> Unit = {},
    onGuideDeleted: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val dayDate = remember(day.date) {
        runCatching { LocalDate.parse(day.date) }.getOrDefault(LocalDate.now())
    }
    val defaultStart = remember(day.date, now) {
        if (dayDate == now.toLocalDate()) {
            val addMinutes = (5 - now.minute % 5) % 5
            now.plusMinutes(addMinutes.toLong()).withSecond(0).withNano(0)
        } else {
            dayDate.atTime(9, 0)
        }
    }

    // 导引项目按自建项目处理（可改类型、可真正删除），但权重固定 0、不显示计分区
    val isGuideItem = item != null && Tutorial.isTutorial(item)
    val isCustom = item == null || EditingRules.isCustom(item) || isGuideItem
    val isLocked = day.planLockedAt != null
    val canEditContent = item == null || EditingRules.canEdit(item, day, now)
    val kindEditable = isCustom
    // 权重 1～5：锁定前所有计分项目都能改（包括网页排的系统项目），与 iOS canEditWeight 一致。
    val weightEditable = item == null || EditingRules.canEditWeight(item, day)
    val originalWeight = item?.weight ?: 2.0
    val weightLockReason = when {
        isLocked -> "计划已锁定，权重不能再改。"
        item?.status == ItemStatus.Done -> "已完成"
        else -> "这一项不能改权重。"
    }
    var showCopy by remember { mutableStateOf(false) }

    var title by remember {
        mutableStateOf(if (tutorial) Tutorial.suggestedDraft.title else (item?.title ?: ""))
    }
    var kind by remember {
        mutableStateOf(if (tutorial) Tutorial.suggestedDraft.kind else (item?.kind ?: ItemKind.Weekly))
    }
    var place by remember { mutableStateOf(item?.place ?: PlaceKind.Any) }
    var weightValue by remember { mutableStateOf(((item?.weight ?: 2.0).coerceIn(1.0, 5.0)).toFloat()) }
    var estValue by remember {
        mutableStateOf(((item?.estMinutes ?: 30).coerceIn(10, 240)).toFloat())
    }
    var start by remember { mutableStateOf(item?.startAt() ?: defaultStart) }
    var end by remember { mutableStateOf(item?.endAt() ?: (item?.startAt() ?: defaultStart).plusHours(1)) }
    var showsTime by remember {
        mutableStateOf(!tutorial && (item?.startAt() != null || item == null))
    }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showGiveUpConfirm by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var repeatKind by remember { mutableStateOf(com.dailyscore.app.data.DSRepeatKind.None) }
    var repeatWeekdays by remember(dayDate) { mutableStateOf(setOf(dayDate.dayOfWeek)) }
    var repeatUntil by remember(dayDate) { mutableStateOf(dayDate.plusWeeks(4)) }

    fun pickTime(current: LocalDateTime, onPicked: (LocalDateTime) -> Unit) {
        TimePickerDialog(
            context,
            { _, hour: Int, minute: Int ->
                onPicked(current.toLocalDate().atTime(hour, minute))
            },
            current.hour,
            current.minute,
            true,
        ).show()
    }

    fun save() {
        if (saving) return
        saving = true
        scope.launch {
            try {
                if (showsTime && !end.isAfter(start)) {
                    errorText = "结束时间必须晚于开始时间"
                    return@launch
                }
                val draft = DSItemDraft(
                    title = title,
                    kind = kind,
                    start = if (showsTime) start else null,
                    end = if (showsTime) end else null,
                    place = place,
                    weight = if (weightEditable) weightValue.roundToInt().toDouble() else originalWeight,
                    estMinutes = if (kind == ItemKind.StudyTask) estValue.roundToInt() else null,
                )
                if (item == null && tutorial) {
                    repo.addTutorialItem(day, draft)
                } else if (item == null) {
                    val saved = repo.addItem(day, draft)
                    if (repeatKind != com.dailyscore.app.data.DSRepeatKind.None) {
                        val targets = com.dailyscore.app.data.DSRepeatDates.targetDates(
                            startDate = dayDate,
                            untilDate = repeatUntil,
                            kind = repeatKind,
                            weekdays = repeatWeekdays,
                            today = now.toLocalDate(),
                        )
                        if (targets.isNotEmpty()) {
                            com.dailyscore.app.data.DayPlanning.copyItem(
                                store = repo,
                                sourceDay = day,
                                item = saved,
                                toDates = targets,
                                now = now.toLocalDate(),
                            )
                        }
                    }
                } else {
                    repo.updateItem(day, item, draft, now)
                }
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "保存失败"
            } finally {
                saving = false
            }
        }
    }

    fun deleteItem() {
        val target = item ?: return
        scope.launch {
            try {
                val wasGuide = Tutorial.isTutorial(target)
                repo.deleteItem(day, target)
                if (wasGuide) onGuideDeleted()   // 在编辑页里删也算完成导引的「删除」一步
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "删除失败"
            }
        }
    }

    fun giveUpItem() {
        val target = item ?: return
        scope.launch {
            try {
                repo.giveUp(day, target)
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "放弃失败"
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 660.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Text(
                    text = if (item == null) "添加项目" else "编辑项目",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("名称") },
                    placeholder = { Text("例如：考试A 听力练习") },
                    singleLine = true,
                    enabled = canEditContent,
                )

                if (!canEditContent) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "计划已锁定且项目已开始，不能再改。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(14.dp))
                FieldLabel("类型")
                if (kindEditable) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DSItemDraft.allowedKinds.forEach { option ->
                            FilterChip(
                                selected = kind == option,
                                onClick = {
                                    kind = option
                                    if (option == ItemKind.WordsTask) {
                                        showsTime = false
                                    }
                                },
                                label = { Text(kindPickerTitle(option)) },
                                enabled = canEditContent,
                            )
                        }
                    }
                } else {
                    ReadOnlyRow(label = "类型", value = kindTitle(item?.kind ?: kind))
                    Text(
                        text = "网页排的项目不能改类型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(14.dp))
                FieldLabel("地点")
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlaceKind.entries.forEach { option ->
                        FilterChip(
                            selected = place == option,
                            onClick = { place = option },
                            label = { Text(placeTitle(option)) },
                            enabled = canEditContent,
                        )
                    }
                }

                if (!tutorial && !isGuideItem) {
                Spacer(Modifier.height(14.dp))
                FieldLabel("权重")
                if (weightEditable) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(
                            value = weightValue,
                            onValueChange = { raw ->
                                weightValue = raw.roundToInt().toFloat().coerceIn(1f, 5f)
                            },
                            valueRange = 1f..5f,
                            steps = 3,
                            modifier = Modifier.weight(1f),
                            enabled = canEditContent,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "${weightValue.roundToInt()}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        )
                    }
                    Text(
                        text = "权重越高，这一项在今天总分里占得越多。锁定后不能再改。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ReadOnlyRow(label = "权重", value = formatPoints(originalWeight))
                    Text(
                        text = weightLockReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                }

                if (kind == ItemKind.StudyTask) {
                    Spacer(Modifier.height(14.dp))
                    FieldLabel("预计时长")
                    if (canEditContent) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Slider(
                                value = estValue,
                                onValueChange = { raw -> estValue = (raw / 5f).roundToInt() * 5f },
                                valueRange = 10f..240f,
                                steps = 45,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${estValue.roundToInt()} 分钟",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            )
                        }
                    } else {
                        ReadOnlyRow(label = "预计时长", value = "${estValue.roundToInt()} 分钟")
                    }
                }

                Spacer(Modifier.height(14.dp))
                if (kind == ItemKind.WordsTask) {
                    Text(
                        text = "随时任务没有开始 / 结束时间。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (showsTime) {
                    FieldLabel("时间")
                    TimeRow(label = "开始", value = start, onClick = {
                        if (canEditContent) pickTime(start) { picked ->
                            start = picked
                            if (!end.isAfter(start)) end = start.plusMinutes(60)
                        }
                    }, enabled = canEditContent)
                    TimeRow(label = "结束", value = end, onClick = {
                        if (canEditContent) pickTime(end) { picked -> end = picked }
                    }, enabled = canEditContent)
                    if (canEditContent) {
                        TextButton(onClick = { showsTime = false }) { Text("改为随时完成") }
                    }
                } else if (canEditContent) {
                    TextButton(onClick = { showsTime = true }) { Text("设置时间段") }
                }

                if (item == null && !tutorial) {
                    Spacer(Modifier.height(14.dp))
                    FieldLabel("重复")
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        com.dailyscore.app.data.DSRepeatKind.entries.forEach { option ->
                            FilterChip(
                                selected = repeatKind == option,
                                onClick = { repeatKind = option },
                                label = { Text(option.title) },
                            )
                        }
                    }
                    if (repeatKind == com.dailyscore.app.data.DSRepeatKind.WeeklyDays) {
                        Spacer(Modifier.height(6.dp))
                        val dayLabels = listOf(
                            java.time.DayOfWeek.MONDAY to "一",
                            java.time.DayOfWeek.TUESDAY to "二",
                            java.time.DayOfWeek.WEDNESDAY to "三",
                            java.time.DayOfWeek.THURSDAY to "四",
                            java.time.DayOfWeek.FRIDAY to "五",
                            java.time.DayOfWeek.SATURDAY to "六",
                            java.time.DayOfWeek.SUNDAY to "日",
                        )
                        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            dayLabels.forEach { (dow, label) ->
                                val selected = dow in repeatWeekdays
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        repeatWeekdays = if (selected && repeatWeekdays.size > 1) {
                                            repeatWeekdays - dow
                                        } else {
                                            repeatWeekdays + dow
                                        }
                                    },
                                    label = { Text("周$label") },
                                )
                            }
                        }
                    }
                    if (repeatKind != com.dailyscore.app.data.DSRepeatKind.None) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "到 ${formatDate(repeatUntil)} 为止",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    val candidate = repeatUntil.minusWeeks(1)
                                    if (!candidate.isBefore(dayDate.plusDays(1))) repeatUntil = candidate
                                },
                                enabled = repeatUntil.minusWeeks(1) >= dayDate.plusDays(1),
                            ) { Text("-1周") }
                            TextButton(
                                onClick = { repeatUntil = repeatUntil.plusWeeks(1) },
                            ) { Text("+1周") }
                        }
                        val maxAllowed = now.toLocalDate().plusDays(com.dailyscore.app.data.DayPlanning.planningFutureDays.toLong())
                        if (repeatUntil.isAfter(maxAllowed)) {
                            Text(
                                text = "超出今天起 21 天规划范围的日期会自动跳过。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 复制到其他天：导引项目、提示不显示（与 iOS ItemEditorView 一致）。
                if (item != null && item.kind != ItemKind.Notice && !Tutorial.isTutorial(item)) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { showCopy = true }, enabled = canEditContent) {
                        Text("复制到其他天…")
                    }
                }

                if (item != null) {
                    val canDelete = EditingRules.canDelete(item, day)
                    val canGiveUp = EditingRules.canGiveUp(item, day)
                    if (canDelete || canGiveUp) {
                        Spacer(Modifier.height(8.dp))
                    }
                    if (canDelete) {
                        TextButton(
                            onClick = { showDeleteConfirm = true },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Text(if (isCustom) "删除这一项" else "不计入今天")
                        }
                    } else if (canGiveUp) {
                        TextButton(
                            onClick = { showGiveUpConfirm = true },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Text("放弃这一项（计 0 分）")
                        }
                    }
                }

                val message = errorText
                if (message != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { onTutorialCancel(); onDismiss() }) { Text("取消") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { save() },
                        enabled = canEditContent && title.trim().isNotEmpty() && !saving,
                    ) { Text("保存") }
                }
            }
        }
    }

    if (showDeleteConfirm && item != null) {
        val custom = isCustom
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(if (custom) "删除这一项？" else "今天不计入这一项？") },
            text = {
                Text(if (custom) "自建项目会被直接删除。" else "网页排的项目不会被删除，只是今天不计分。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    deleteItem()
                }) { Text("确认") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showGiveUpConfirm && item != null) {
        AlertDialog(
            onDismissRequest = { showGiveUpConfirm = false },
            title = { Text("放弃这一项？") },
            text = { Text("放弃后这项记 0 分，并且不再提醒。") },
            confirmButton = {
                TextButton(onClick = {
                    showGiveUpConfirm = false
                    giveUpItem()
                }) { Text("放弃（计 0 分）") }
            },
            dismissButton = {
                TextButton(onClick = { showGiveUpConfirm = false }) { Text("取消") }
            },
        )
    }

    val copySource = item
    if (showCopy && copySource != null) {
        CopyToDaysDialog(
            repo = repo,
            sourceDay = day,
            item = copySource,
            today = LocalDate.now(),
            onDismiss = { showCopy = false },
        )
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun ReadOnlyRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TimeRow(
    label: String,
    value: LocalDateTime,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onClick, enabled = enabled) {
            Text(
                text = formatTime(value),
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
        }
    }
}

/// 导引模式顶部的 4 条提示（点「下一条」逐条看）。
@Composable
private fun TutorialTips() {
    val tips = listOf(
        "① 名称可以随意改，比如把「背单词」改成「背 30 个单词」。",
        "② 类型选「随时」：当天任何时间完成都行；22:00 前完成拿满分，22 点后只能拿 6 成。",
        "③ 有固定时间的事（比如图书馆自习）选「学习任务」，填开始和结束时间，迟到会扣分。",
        "④ 导引里的项目不计分。正式项目权重越高占分越多；自建和网页排的项目都能在 1～5 之间调。",
    )
    var index by remember { mutableStateOf(0) }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("导引 ${index + 1} / ${tips.size}", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(6.dp))
            Text(tips[index], style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(onClick = { if (index > 0) index-- }, enabled = index > 0) { Text("上一条") }
                TextButton(onClick = { if (index < tips.size - 1) index++ }, enabled = index < tips.size - 1) { Text("下一条") }
            }
        }
    }
}
