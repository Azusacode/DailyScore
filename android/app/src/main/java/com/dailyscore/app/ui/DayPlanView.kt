// app/src/main/java/com/dailyscore/app/ui/DayPlanView.kt
// 某一天的计划页：周视图点进来，可提前规划未来几天；过去只读，未来的天不显示打卡按钮。
// 对应 iOS Views/DayPlanView.swift。
package com.dailyscore.app.ui

import androidx.compose.ui.platform.LocalContext
import com.dailyscore.app.reminders.QuietMode
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dailyscore.app.data.DSDayRole
import com.dailyscore.app.data.DayPlanning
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * 某一天的计划页（未来可提前规划，过去只读）。
 *
 * @param onBack 返回周视图。
 * @param onChanged 这一天有增删改后回调（外壳刷新今日页 / 周视图）。
 */
@Composable
fun DayPlanView(
    repo: DayRepository,
    date: LocalDate,
    refreshTick: Int = 0,
    today: LocalDate = LocalDate.now(),
    onBack: () -> Unit = {},
    onChanged: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val now = remember { LocalDateTime.now() }
    val context = LocalContext.current
    val quietWindows = rememberQuietWindows(now)
    var activeDate by remember(date) { mutableStateOf(date) }
    var record by remember { mutableStateOf<DayRecordEntity?>(null) }
    var items by remember { mutableStateOf<List<PlannedItemEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var editorItem by remember { mutableStateOf<PlannedItemEntity?>(null) }
    var copyTarget by remember { mutableStateOf<PlannedItemEntity?>(null) }
    var moveTarget by remember { mutableStateOf<PlannedItemEntity?>(null) }
    var aiPlanOpen by remember { mutableStateOf(false) }
    var aiInitialMode by remember { mutableStateOf(AIPlanMode.Plan) }
    var aiInitialPrompt by remember { mutableStateOf<String?>(null) }
    var menuItemId by remember { mutableStateOf<Long?>(null) }
    var deleteTarget by remember { mutableStateOf<PlannedItemEntity?>(null) }

    LaunchedEffect(activeDate, refreshTick, reloadTick) {
        loading = true
        try {
            // 未来的天没有记录时要生成计划（Rhino），放到 IO 线程，避免卡界面。
            val loaded = withContext(Dispatchers.IO) { DayPlanning.dayForPlanning(repo, activeDate, today) }
            record = loaded
            items = if (loaded != null) withContext(Dispatchers.IO) { repo.orderedItems(loaded) } else emptyList()
            errorText = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    fun reload() {
        reloadTick += 1
        onChanged()
    }

    fun runDelete(item: PlannedItemEntity) {
        val day = record ?: return
        scope.launch {
            try {
                repo.deleteItem(day, item)
                reload()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = e.message ?: "删除失败"
            }
        }
    }

    val role = DayPlanning.role(activeDate, today)
    val canPlan = record?.let { DayPlanning.canPlan(it, today) } ?: false
    val prevDate = activeDate.minusDays(1)
    val nextDate = activeDate.plusDays(1)
    val canPrev = DayPlanning.isWithinPlanningRange(prevDate, today)
    val canNext = DayPlanning.isWithinPlanningRange(nextDate, today)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // 顶栏：返回、日期、标签、＋
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("‹ 周视图") }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${activeDate.monthValue}月${activeDate.dayOfMonth}日",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                DayRoleTag(role, record)
            }
            if (canPlan) {
                TextButton(onClick = {
                    aiInitialMode = AIPlanMode.Plan
                    aiInitialPrompt = null
                    aiPlanOpen = true
                }) {
                    Text("✨", fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = {
                    editorItem = null
                    editorOpen = true
                }) { Text("＋ 添加", fontWeight = FontWeight.SemiBold) }
            }
        }

        // 顶部前一天 / 后一天切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                onClick = { if (canPrev) activeDate = prevDate },
                enabled = canPrev,
            ) { Text("‹ 前一天") }
            TextButton(
                onClick = { if (canNext) activeDate = nextDate },
                enabled = canNext,
            ) { Text("后一天 ›") }
        }

        if (loading && record == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Column
        }

        val day = record
        if (day == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "这一天没有记录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "过去的日子没有生成过计划，只读。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            if (role == DSDayRole.Future) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                ) {
                    Text(
                        text = "提前规划的项目到那天早上会出现在今日页，确认（锁定）后开始计分。",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
            if (role == DSDayRole.Past) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                ) {
                    Text(
                        text = "过去的日子只读，不能添加或修改项目。",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
            }

            Text(
                text = "计划 ${items.count { it.kind != ItemKind.Notice }} 项",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))

            if (canPlan) {
                QuickAddBar(onAdd = { text ->
                    scope.launch {
                        try {
                            repo.quickAdd(day, text)
                            reload()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorText = e.message ?: "添加失败"
                        }
                    }
                })
                Spacer(Modifier.height(8.dp))
            }

            if (items.isEmpty()) {
                DsCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "这一天还没有计划项目",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (canPlan) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "点右上角「＋ 添加」提前安排一项。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { item ->
                        val canEdit = canPlan && EditingRules.canEdit(item, day, now)
                        val canDelete = canPlan && EditingRules.canDelete(item, day)
                        val canCopy = canPlan && item.kind != ItemKind.Notice && !Tutorial.isTutorial(item)
                        val canMove = canCopy && canDelete
                        DayPlanItemRow(
                            item = item,
                            canEdit = canEdit,
                            canDelete = canDelete,
                            canCopy = canCopy,
                            canMove = canMove,
                            menuExpanded = menuItemId == item.id,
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
                            onCopy = {
                                menuItemId = null
                                copyTarget = item
                            },
                            onMove = {
                                menuItemId = null
                                moveTarget = item
                            },
                            onAiAdjust = {
                                menuItemId = null
                                aiInitialMode = AIPlanMode.Command
                                aiInitialPrompt = "调整 ${activeDate.monthValue}/${activeDate.dayOfMonth} 的「${item.title}」："
                                aiPlanOpen = true
                            },
                            onDelete = {
                                menuItemId = null
                                deleteTarget = item
                            },
                            quietLabel = quietMenuLabel(
                                if (item.kind != ItemKind.Notice && !Tutorial.isTutorial(item)) {
                                    QuietMode.itemWindow(item.itemId, item.title, item.startAt(), item.endAt(), LocalDateTime.now())
                                } else null,
                                quietWindows,
                            ),
                            onQuietToggle = {
                                menuItemId = null
                                QuietMode.itemWindow(item.itemId, item.title, item.startAt(), item.endAt(), LocalDateTime.now())
                                    ?.let { window ->
                                        QuietMode.update(context) { QuietMode.toggling(it, window, LocalDateTime.now()) }
                                    }
                            },
                        )
                    }
                }
            }

            val message = errorText
            if (message != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (role == DSDayRole.Future) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "这一天不能打卡、计时或完成：只有到了当天才能做。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // ---------- 弹层 ----------
    if (editorOpen && record != null) {
        ItemEditorSheet(
            repo = repo,
            day = record!!,
            item = editorItem,
            now = now,
            onDismiss = {
                editorOpen = false
                editorItem = null
            },
            onSaved = {
                editorOpen = false
                editorItem = null
                reload()
            },
        )
    }

    copyTarget?.let { target ->
        if (record != null) {
            CopyToDaysDialog(
                repo = repo,
                sourceDay = record!!,
                item = target,
                today = today,
                onDismiss = { copyTarget = null },
                onCopied = { reload() },
            )
        }
    }

    moveTarget?.let { target ->
        val sourceRecord = record
        if (sourceRecord != null) {
            CopyToDaysDialog(
                repo = repo,
                sourceDay = sourceRecord,
                item = target,
                today = today,
                title = "移到其他天",
                actionVerb = "移动",
                onDismiss = { moveTarget = null },
                onCopied = { count ->
                    if (count > 0) {
                        scope.launch {
                            runCatching { repo.deleteItem(sourceRecord, target) }
                            moveTarget = null
                            reload()
                        }
                    } else {
                        moveTarget = null
                    }
                },
            )
        }
    }

    if (aiPlanOpen) {
        AIPlanDialog(
            repo = repo,
            today = today,
            initialHintDate = activeDate,
            initialMode = aiInitialMode,
            initialPrompt = aiInitialPrompt,
            onDismiss = { aiPlanOpen = false },
            onAdded = { _, _ -> reload() },
        )
    }

    deleteTarget?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这一项？") },
            text = {
                Text(
                    if (EditingRules.isCustom(target) || Tutorial.isTutorial(target)) {
                        "自建项目会被直接删除。"
                    } else {
                        "网页排的项目不会被删除，只是这一天不计分。"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    runDelete(target)
                }) { Text("确认") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun DayRoleTag(role: DSDayRole, record: DayRecordEntity?) {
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

/** 计划页里的项目行：使用 SwipeRow（左滑删除、右滑编辑）+ 长按菜单（含移到其他天）。 */
@Composable
private fun DayPlanItemRow(
    item: PlannedItemEntity,
    canEdit: Boolean,
    canDelete: Boolean,
    canCopy: Boolean,
    canMove: Boolean,
    menuExpanded: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDismissMenu: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onAiAdjust: () -> Unit,
    onDelete: () -> Unit,
    quietLabel: String? = null,
    onQuietToggle: () -> Unit = {},
) {
    val shape = RoundedCornerShape(16.dp)
    val isDone = item.status == ItemStatus.Done
    val isSkipped = item.status == ItemStatus.Skipped
    val deleteTitle = "删除"

    Box(modifier = Modifier.fillMaxWidth()) {
        SwipeRow(
            deleteTitle = deleteTitle,
            onEdit = if (canEdit) onEdit else null,
            onDelete = if (canDelete) onDelete else null,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = onTap,
                        onLongClick = {
                            if (canEdit || canDelete || canCopy || canMove) onLongPress()
                        },
                    ),
                shape = shape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatRange(item.startAt(), item.endAt()),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (Tutorial.isTutorial(item)) {
                            Spacer(Modifier.width(6.dp))
                            DsTag(text = "导引 · 不计分", color = MaterialTheme.colorScheme.primary)
                        }
                        if (isSkipped) {
                            Spacer(Modifier.width(6.dp))
                            DsTag(text = "已放弃", color = MaterialTheme.colorScheme.outline)
                        }
                        Spacer(Modifier.weight(1f))
                        if (item.status == ItemStatus.Done) {
                            Text(
                                text = "✓ 已完成",
                                style = MaterialTheme.typography.labelSmall,
                                color = DsColors.success,
                            )
                        } else if (item.weight > 0.0) {
                            Text(
                                text = "权重 ${formatPoints(item.weight)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))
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
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = kindTitle(item.kind),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (item.place != com.dailyscore.app.model.PlaceKind.Any) {
                            Text(
                                text = " · ${placeTitle(item.place)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        DropdownMenu(expanded = menuExpanded, onDismissRequest = onDismissMenu) {
            if (canEdit) {
                DropdownMenuItem(text = { Text("编辑") }, onClick = onEdit)
            }
            if (canCopy) {
                DropdownMenuItem(text = { Text("复制到其他天…") }, onClick = onCopy)
            }
            if (canMove) {
                DropdownMenuItem(text = { Text("移到其他天…") }, onClick = onMove)
            }
            if (canCopy) {
                DropdownMenuItem(text = { Text("用 AI 调整…") }, onClick = onAiAdjust)
            }
            if (quietLabel != null) {
                DropdownMenuItem(text = { Text(quietLabel) }, onClick = onQuietToggle)
            }
            if (canDelete) {
                DropdownMenuItem(
                    text = {
                        Text("删除")
                    },
                    onClick = onDelete,
                )
            }
        }
    }
}
