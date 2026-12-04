// app/src/main/java/com/dailyscore/app/ui/MorningConfirmScreen.kt
// 早间确认：全屏对话框，逐项开关、权重进度、添加项目、锁定今日计划。对应 iOS MorningConfirmView.swift。
// 说明：DayRepository 没有暴露「切换 included」的方法，这里用同一个 AppDatabase 的 DAO
// 写回 included 字段（不改 data/ 层的任何代码），锁定时调用 repo.lock。
@file:OptIn(ExperimentalMaterial3Api::class)

package com.dailyscore.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dailyscore.app.data.AppDatabase
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.scoring.AppRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import kotlin.math.roundToInt

@Composable
fun MorningConfirmScreen(
    repo: DayRepository,
    day: DayRecordEntity,
    items: List<PlannedItemEntity>,
    now: LocalDateTime = LocalDateTime.now(),
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val dao = remember(context) { AppDatabase.get(context.applicationContext).dayDao() }

    // 本地乐观覆盖：DAO 写回后立即反映在 Switch 上，同时通知今日页刷新。
    var includedOverride by remember { mutableStateOf<Map<Long, Boolean>>(emptyMap()) }
    var showEditor by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var locking by remember { mutableStateOf(false) }

    val isLocked = day.planLockedAt != null
    val minRatio = AppRules.default.minPlanRatio

    fun isIncluded(item: PlannedItemEntity): Boolean = includedOverride[item.id] ?: item.included

    fun toggleIncluded(item: PlannedItemEntity, checked: Boolean) {
        if (isLocked) return
        scope.launch {
            try {
                dao.updateItem(item.copy(included = checked))
                includedOverride = includedOverride + (item.id to checked)
                onChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "切换失败"
            }
        }
    }

    fun delete(item: PlannedItemEntity) {
        if (isLocked || item.status == ItemStatus.Done) return
        scope.launch {
            try {
                repo.deleteItem(day, item)
                onChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "删除失败"
            }
        }
    }

    fun lockPlan() {
        if (locking || isLocked) return
        locking = true
        scope.launch {
            try {
                repo.lock(day, now)
                onChanged()
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "锁定失败"
            } finally {
                locking = false
            }
        }
    }

    val selectedWeight = items
        .filter { it.kind != ItemKind.Notice && isIncluded(it) }
        .sumOf { it.weight }
    val suggestedWeight = day.suggestedWeight
    val ratio = if (suggestedWeight > 0.0) selectedWeight / suggestedWeight else 1.0
    val isLow = ratio < minRatio

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 顶部标题
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "早间确认",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "关掉今天不做的项目，然后锁定计划",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!isLocked) {
                        item(key = "add") {
                            Button(
                                onClick = { showEditor = true },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("＋ 添加项目") }
                        }
                    }

                    item(key = "title") { DsSectionTitle("今日项目") }

                    items(items, key = { item -> item.id }) { item ->
                        SwipeDeleteRow(
                            enabled = !isLocked && item.status != ItemStatus.Done,
                            onDelete = { delete(item) },
                        ) {
                            ProjectRow(
                                item = item,
                                included = isIncluded(item),
                                switchEnabled = !isLocked,
                                onToggle = { checked -> toggleIncluded(item, checked) },
                            )
                        }
                    }

                    item(key = "footer") {
                        Text(
                            text = "关掉今天不做的项目。被关掉的项目不计分，计划权重低于建议的 ${(minRatio * 100).roundToInt()}% 会拿不到早间分。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }

                // 底部汇总
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 8.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "已选权重 ${formatPoints(selectedWeight)}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "/ 建议 ${formatPoints(suggestedWeight)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "${(ratio * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isLow) MaterialTheme.colorScheme.error else DsColors.success,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { ratio.coerceIn(0.0, 1.0).toFloat() },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = if (isLow) MaterialTheme.colorScheme.error else DsColors.success,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        if (isLow && !isLocked) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "低于 ${(minRatio * 100).roundToInt()}%：拿不到早间分，且满分上限会降低",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        if (isLocked) {
                            Text(
                                text = "已于 ${formatTime(DSTime.toDateTime(day.planLockedAt))} 锁定，计划只读",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Button(
                                onClick = { lockPlan() },
                                enabled = !locking,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (locking) "锁定中…" else "锁定今日计划") }
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        ItemEditorSheet(
            repo = repo,
            day = day,
            item = null,
            now = now,
            onDismiss = { showEditor = false },
            onSaved = {
                showEditor = false
                onChanged()
            },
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

@Composable
private fun ProjectRow(
    item: PlannedItemEntity,
    included: Boolean,
    switchEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (included) null else TextDecoration.LineThrough,
                    color = if (included) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatRange(item.startAt(), item.endAt()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (item.kind == ItemKind.StudyTask) {
                        Text(
                            text = " · ${trackTitle(item.track)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = " · 权重 ${formatPoints(item.weight)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = included,
                onCheckedChange = onToggle,
                enabled = switchEnabled,
            )
        }
    }
}

/** 左滑删除：自建项目真删，网页项目等同关掉开关（由仓库层区分）。 */
@Composable
private fun SwipeDeleteRow(
    enabled: Boolean,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
            }
            false
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = "删除",
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(end = 20.dp),
                )
            }
        },
    ) {
        content()
    }
}
