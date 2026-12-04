// app/src/main/java/com/dailyscore/app/ui/CopyToDaysView.kt
// 把项目复制到未来几天的选择对话框。对应 iOS Views/CopyToDaysView.swift。
// 快捷日期的计算是纯函数（DSCopyDates），可以在 JVM 里测试。
package com.dailyscore.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PlannedItemEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate

/** 快捷选择（对应 iOS DSQuickCopy）。 */
enum class DSQuickCopy(val title: String) {
    Tomorrow("明天"),
    RestOfWorkdays("本周剩下的工作日"),
    NextWeekSameDay("下周同一天"),
    WeeklySameDay("之后每周同一天（4 周）"),
}

/** 复制到其他天的纯日期计算（与 iOS DSCopyDates 完全一致，JVM 可测）。 */
object DSCopyDates {
    /** 从明天开始的 count 天。 */
    fun nextDays(from: LocalDate = LocalDate.now(), count: Int = 14): List<LocalDate> =
        (1..count).map { from.plusDays(it.toLong()) }

    fun quickDates(quick: DSQuickCopy, from: LocalDate = LocalDate.now()): List<LocalDate> = when (quick) {
        DSQuickCopy.Tomorrow -> listOf(from.plusDays(1))

        DSQuickCopy.RestOfWorkdays -> {
            // 本周剩下的工作日：明天开始，到本周日为止，跳过周六周日。
            val weekday = from.dayOfWeek.value   // 周一 = 1 … 周日 = 7
            val daysToSunday = if (weekday == 7) 0 else 7 - weekday
            if (daysToSunday <= 0) {
                emptyList()
            } else {
                (1..daysToSunday)
                    .map { from.plusDays(it.toLong()) }
                    .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            }
        }

        DSQuickCopy.NextWeekSameDay -> listOf(from.plusDays(7))

        DSQuickCopy.WeeklySameDay -> (1..4).map { from.plusDays(7L * it) }
    }

    /** 「12/5 周五」。 */
    fun label(date: LocalDate): String {
        val names = listOf("一", "二", "三", "四", "五", "六", "日")
        return "${date.monthValue}/${date.dayOfMonth} 周${names[date.dayOfWeek.value - 1]}"
    }
}

/**
 * 复制到其他天对话框（未来 14 天多选 + 4 个快捷按钮）。
 *
 * @param sourceDay 来源项目所在的那天（来源当天不可选）。
 * @param item 要复制的项目。
 * @param onCopied 复制完成后的回调（参数为实际复制的天数）。
 */
@Composable
fun CopyToDaysDialog(
    repo: DayRepository,
    sourceDay: DayRecordEntity,
    item: PlannedItemEntity,
    today: LocalDate = LocalDate.now(),
    title: String = "复制到其他天",
    actionVerb: String = "复制",
    onDismiss: () -> Unit,
    onCopied: (Int) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val days = remember(today) { DSCopyDates.nextDays(from = today) }
    val sourceDate = remember(sourceDay.date) { DSTime.parseDate(sourceDay.date) }
    var selected by remember { mutableStateOf<Set<LocalDate>>(emptySet()) }
    var message by remember { mutableStateOf<String?>(null) }
    var copying by remember { mutableStateOf(false) }

    fun isSelectable(day: LocalDate): Boolean = day.isAfter(today) && day != sourceDate

    fun toggle(day: LocalDate) {
        if (!isSelectable(day)) return
        selected = if (selected.contains(day)) selected - day else selected + day
    }

    fun applyQuick(quick: DSQuickCopy) {
        selected = DSCopyDates.quickDates(quick, from = today).filter { isSelectable(it) }.toSet()
    }

    fun copyNow() {
        if (selected.isEmpty() || copying) return
        copying = true
        scope.launch {
            try {
                val count = DayPlanning.copyItem(repo, sourceDay, item, selected.toList(), today)
                message = "已复制到 $count 天"
                onCopied(count)
                if (count > 0) {
                    delay(600)
                    onDismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "复制失败"
            } finally {
                copying = false
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "「${item.title}」同一钟点${actionVerb}到其他天",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "快捷选择",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DSQuickCopy.entries.forEach { quick ->
                    TextButton(
                        onClick = { applyQuick(quick) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    ) {
                        Text(text = quick.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "未来 14 天",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                // 2 列 × 7 行（14 天），不用 LazyGrid，避免嵌套滚动。
                for (row in 0 until 7) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (column in 0..1) {
                            val index = row * 2 + column
                            val day = days.getOrNull(index)
                            if (day != null) {
                                DayCell(
                                    day = day,
                                    selected = selected.contains(day),
                                    enabled = isSelectable(day),
                                    onClick = { toggle(day) },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                Text(
                    text = "只复制到未来；来源当天和过去的天不能选。已存在的同名同时间项目会自动跳过。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val hint = message
                if (hint != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hint.startsWith("已复制")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { copyNow() },
                        enabled = selected.isNotEmpty() && !copying,
                    ) {
                        Text(if (copying) "${actionVerb}中…" else "${actionVerb}到 ${selected.size} 天")
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: LocalDate,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) {
                    primary.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (selected) "✓" else "○",
            color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = DSCopyDates.label(day),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            },
        )
    }
}
