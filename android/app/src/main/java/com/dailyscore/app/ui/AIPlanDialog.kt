// app/src/main/java/com/dailyscore/app/ui/AIPlanDialog.kt
// AI 一句话规划弹窗：输入一句话 → 调用 DeepSeek 生成 → 按日期分组预览（可勾选、可改）→ 批量添加到对应天。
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
import com.dailyscore.app.ai.DSPlanDraft
import com.dailyscore.app.ai.DeepSeekService
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable
fun AIPlanDialog(
    repo: DayRepository,
    today: LocalDate = LocalDate.now(),
    initialHintDate: LocalDate? = null,
    onDismiss: () -> Unit,
    onAdded: (addedCount: Int, skippedCount: Int) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val aiReady = remember(context) {
        DeepSeekService.isEnabled(context) && DeepSeekService.hasKey(context)
    }

    var prompt by remember(initialHintDate) {
        mutableStateOf(
            if (initialHintDate != null && initialHintDate != today) {
                "${initialHintDate.monthValue}月${initialHintDate.dayOfMonth}日 "
            } else {
                ""
            },
        )
    }
    var generating by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf<List<DSPlanDraft>>(emptyList()) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var editingDraftId by remember { mutableStateOf<String?>(null) }

    val selectedCount = drafts.count { it.selected }
    val maxPlanDate = remember(today) { today.plusDays(DayPlanning.planningFutureDays.toLong()) }

    fun generate() {
        if (generating || adding) return
        if (!aiReady) {
            errorText = "请先在「设置 → AI」里开启并填写 DeepSeek API Key。"
            return
        }
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            errorText = "请输入你想安排的内容。"
            return
        }
        generating = true
        errorText = null
        scope.launch {
            try {
                drafts = DeepSeekService.parsePlan(context, clean, today)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "生成失败"
            } finally {
                generating = false
            }
        }
    }

    fun confirmAdd() {
        if (adding || generating) return
        val chosen = drafts.filter { it.selected }
        if (chosen.isEmpty()) return
        adding = true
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
                adding = false
            }
        }
    }

    Dialog(onDismissRequest = { if (!generating && !adding) onDismiss() }) {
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
                    text = "✨ 一句话规划",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("你想安排什么？") },
                    placeholder = { Text("例如：下周一到周五每晚 8 点背单词，周六去咖啡馆复习电磁学") },
                    maxLines = 4,
                    enabled = !generating && !adding,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "只发送这句话和今天的日期，不发送你的计划和位置。",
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
                        enabled = !generating && !adding && aiReady && prompt.isNotBlank(),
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
                            Text(if (drafts.isEmpty()) "生成" else "重新生成")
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

                if (drafts.isNotEmpty()) {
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
                            .heightIn(max = 280.dp)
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

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !generating && !adding) {
                        Text("取消")
                    }
                    if (drafts.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = ::confirmAdd,
                            enabled = !generating && !adding && selectedCount > 0,
                        ) {
                            Text(if (adding) "添加中…" else "添加 $selectedCount 项")
                        }
                    }
                }
            }
        }
    }
}
