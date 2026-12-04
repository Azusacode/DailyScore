// app/src/main/java/com/dailyscore/app/ui/AIPlanDialog.kt
// AI 一句话规划与操作弹窗：
// - 「安排新计划」：输入一句话 → 生成多天草稿（可勾选、可改）→ 批量添加。
// - 「调整已有计划」：附带 14 天未完成项目编号 → 生成 add/delete/move/update 操作（按类型分组预览、可勾选）→ 执行并反馈结果。
package com.dailyscore.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.dailyscore.app.ai.DSAICommand
import com.dailyscore.app.ai.DSPlanDraft
import com.dailyscore.app.ai.DeepSeekService
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.model.PlaceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

enum class AIPlanMode(val title: String) {
    Plan("安排新计划"),
    Command("调整已有计划"),
}

@Composable
fun AIPlanDialog(
    repo: DayRepository,
    today: LocalDate = LocalDate.now(),
    initialHintDate: LocalDate? = null,
    initialMode: AIPlanMode = AIPlanMode.Plan,
    initialPrompt: String? = null,
    onDismiss: () -> Unit,
    onAdded: (addedCount: Int, skippedCount: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val aiReady = remember(context) {
        DeepSeekService.isEnabled(context) && DeepSeekService.hasKey(context)
    }

    var mode by remember(initialMode) { mutableStateOf(initialMode) }
    var prompt by remember(initialHintDate, initialPrompt) {
        mutableStateOf(
            initialPrompt ?: if (initialHintDate != null && initialHintDate != today) {
                "${initialHintDate.monthValue}月${initialHintDate.dayOfMonth}日 "
            } else {
                ""
            },
        )
    }
    var generating by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf<List<DSPlanDraft>>(emptyList()) }
    var commands by remember { mutableStateOf<List<DSAICommand>>(emptyList()) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var applyResultText by remember { mutableStateOf<String?>(null) }
    var editingDraftId by remember { mutableStateOf<String?>(null) }

    val selectedDraftCount = drafts.count { it.selected }
    val selectedCommandCount = commands.count { it.selected }
    val maxPlanDate = remember(today) { today.plusDays(DayPlanning.planningFutureDays.toLong()) }

    fun generate() {
        if (generating || applying) return
        if (!aiReady) {
            errorText = "请先在「设置 → AI」里开启并填写 DeepSeek API Key。"
            return
        }
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            errorText = "请输入你想安排或调整的内容。"
            return
        }
        generating = true
        errorText = null
        applyResultText = null
        scope.launch {
            try {
                if (mode == AIPlanMode.Plan) {
                    commands = emptyList()
                    drafts = DeepSeekService.parsePlan(context, clean, today)
                } else {
                    drafts = emptyList()
                    val refs = withContext(Dispatchers.IO) {
                        DSAICommand.collectItemRefs(repo, today)
                    }
                    commands = DeepSeekService.parseCommands(context, clean, refs, today)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "生成失败"
            } finally {
                generating = false
            }
        }
    }

    fun confirmAddDrafts() {
        if (applying || generating) return
        val chosen = drafts.filter { it.selected }
        if (chosen.isEmpty()) return
        applying = true
        errorText = null
        scope.launch {
            try {
                val (added, skipped) = withContext(Dispatchers.IO) {
                    var addedCount = 0
                    var skippedCount = 0
                    for (entry in chosen) {
                        if (entry.date.isAfter(maxPlanDate)) {
                            skippedCount += 1
                            continue
                        }
                        val record = DayPlanning.dayForPlanning(repo, entry.date, today)
                        if (record == null) {
                            skippedCount += 1
                            continue
                        }
                        repo.addItem(record, entry.draft)
                        addedCount += 1
                    }
                    addedCount to skippedCount
                }
                onAdded(added, skipped)
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "添加失败"
            } finally {
                applying = false
            }
        }
    }

    fun confirmExecuteCommands() {
        if (applying || generating) return
        val chosen = commands.filter { it.selected }
        if (chosen.isEmpty()) return
        applying = true
        errorText = null
        scope.launch {
            try {
                val now = LocalDateTime.now()
                val (done, failures) = withContext(Dispatchers.IO) {
                    DSAICommand.apply(repo, chosen, today, now)
                }
                onAdded(done, failures.size)
                if (failures.isEmpty()) {
                    onDismiss()
                } else {
                    applyResultText = buildString {
                        append("已完成 $done 项，${failures.size} 项失败：\n")
                        append(failures.joinToString("\n"))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "执行失败"
            } finally {
                applying = false
            }
        }
    }

    Dialog(onDismissRequest = { if (!generating && !applying) onDismiss() }) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
            ) {
                Text(
                    text = "✨ AI 一句话",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    AIPlanMode.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = mode == option,
                            onClick = {
                                if (!generating && !applying) {
                                    mode = option
                                    errorText = null
                                    applyResultText = null
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = AIPlanMode.entries.size,
                            ),
                            label = { Text(option.title) },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (mode == AIPlanMode.Plan) "你想安排什么？" else "你想怎么调整？") },
                    placeholder = {
                        Text(
                            if (mode == AIPlanMode.Plan) {
                                "例如：下周一到周五每晚 8 点背单词，周六去咖啡馆复习电磁学"
                            } else {
                                "例如：把明天的电磁学移到周六下午，删掉周五的健身"
                            },
                        )
                    },
                    maxLines = 4,
                    enabled = !generating && !applying,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (mode == AIPlanMode.Plan) {
                        "只发送这句话和今天的日期，不发送你的计划和位置。"
                    } else {
                        "会发送这句话、今天日期，以及未来 14 天未完成项目的编号、日期、时间和标题（不发送地点和完成情况）。"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (!aiReady) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "当前未开启 AI 或未保存 Key，请先到「设置 → AI」开启并填写。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = ::generate,
                        enabled = !generating && !applying && aiReady && prompt.isNotBlank(),
                    ) {
                        if (generating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("生成中…")
                        } else {
                            val hasResult = if (mode == AIPlanMode.Plan) drafts.isNotEmpty() else commands.isNotEmpty()
                            Text(if (hasResult) "重新生成" else "生成")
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

                val resultMsg = applyResultText
                if (resultMsg != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = resultMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (mode == AIPlanMode.Plan && drafts.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    val grouped = remember(drafts) { drafts.groupBy { it.date } }
                    val overLimitCount = drafts.count { it.selected && it.date.isAfter(maxPlanDate) }
                    if (overLimitCount > 0) {
                        Text(
                            text = "有 $overLimitCount 项超过 21 天规划范围，添加时会自动跳过。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        grouped.forEach { (date, dayDrafts) ->
                            Text(
                                text = DSCopyDates.label(date) + if (date.isAfter(maxPlanDate)) "（超过 21 天，将跳过）" else "",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (date.isAfter(maxPlanDate)) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                            dayDrafts.forEach { entry ->
                                val isEditing = editingDraftId == entry.id
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = entry.selected,
                                                onCheckedChange = { checked ->
                                                    drafts = drafts.map {
                                                        if (it.id == entry.id) it.copy(selected = checked) else it
                                                    }
                                                },
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = entry.draft.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                                val timeLabel = formatRange(entry.draft.start, entry.draft.end)
                                                val placeLabel = if (entry.draft.place != PlaceKind.Any) {
                                                    " · ${placeTitle(entry.draft.place)}"
                                                } else {
                                                    ""
                                                }
                                                Text(
                                                    text = "$timeLabel · ${kindTitle(entry.draft.kind)}$placeLabel · 权重 ${entry.draft.weight.roundToInt()}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    editingDraftId = if (isEditing) null else entry.id
                                                },
                                            ) {
                                                Text(if (isEditing) "收起" else "改")
                                            }
                                        }
                                        if (isEditing) {
                                            OutlinedTextField(
                                                value = entry.draft.title,
                                                onValueChange = { newTitle ->
                                                    drafts = drafts.map {
                                                        if (it.id == entry.id) {
                                                            it.copy(draft = it.draft.copy(title = newTitle.take(40)))
                                                        } else {
                                                            it
                                                        }
                                                    }
                                                },
                                                label = { Text("标题") },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("权重：", style = MaterialTheme.typography.labelSmall)
                                                (1..5).forEach { w ->
                                                    TextButton(
                                                        onClick = {
                                                            drafts = drafts.map {
                                                                if (it.id == entry.id) {
                                                                    it.copy(draft = it.draft.copy(weight = w.toDouble()))
                                                                } else {
                                                                    it
                                                                }
                                                            }
                                                        },
                                                    ) {
                                                        Text(
                                                            text = "$w",
                                                            fontWeight = if (entry.draft.weight.roundToInt() == w) {
                                                                FontWeight.Bold
                                                            } else {
                                                                FontWeight.Normal
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (mode == AIPlanMode.Command && commands.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    val grouped = remember(commands) { commands.groupBy { it.op } }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DSAICommand.Op.entries.forEach { op ->
                            val list = grouped[op].orEmpty()
                            if (list.isNotEmpty()) {
                                Text(
                                    text = op.groupTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                list.forEach { cmd ->
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(
                                                checked = cmd.selected,
                                                onCheckedChange = { checked ->
                                                    commands = commands.map {
                                                        if (it.id == cmd.id) it.copy(selected = checked) else it
                                                    }
                                                },
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = cmd.summary,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                                val detail = when (cmd.op) {
                                                    DSAICommand.Op.Add -> {
                                                        val d = cmd.draft
                                                        if (d != null) "${formatRange(d.start, d.end)} · ${kindTitle(d.kind)}" else ""
                                                    }

                                                    DSAICommand.Op.Update -> buildList {
                                                        cmd.patch.title?.let { add("标题→$it") }
                                                        cmd.patch.start?.let { add("时间→${formatRange(it, cmd.patch.end)}") }
                                                        cmd.patch.place?.let { add("地点→${placeTitle(it)}") }
                                                        cmd.patch.weight?.let { add("权重→${it.roundToInt()}") }
                                                    }.joinToString(" · ")

                                                    else -> ""
                                                }
                                                if (detail.isNotEmpty()) {
                                                    Text(
                                                        text = detail,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !generating && !applying) {
                        Text(if (applyResultText != null) "关闭" else "取消")
                    }
                    if (mode == AIPlanMode.Plan && drafts.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = ::confirmAddDrafts,
                            enabled = !generating && !applying && selectedDraftCount > 0,
                        ) {
                            Text(if (applying) "添加中…" else "添加 $selectedDraftCount 项")
                        }
                    } else if (mode == AIPlanMode.Command && commands.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = ::confirmExecuteCommands,
                            enabled = !generating && !applying && selectedCommandCount > 0,
                        ) {
                            Text(if (applying) "执行中…" else "执行 $selectedCommandCount 项")
                        }
                    }
                }
            }
        }
    }
}
