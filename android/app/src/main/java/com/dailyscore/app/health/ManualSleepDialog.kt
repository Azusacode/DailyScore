// app/src/main/java/com/dailyscore/app/health/ManualSleepDialog.kt
// 手动填写入睡与起床时间（没戴手表时用），对应 iOS Views/ManualSleepView.swift。
// 入睡可选「前一天 18:00 ～ 当天 06:00」（时/分两个下拉，自动换算昨天或今天），起床可选「当天 03:00 ～ 14:00」。
// 手动填写会覆盖健康数据；已有手动数据时可以「改用健康数据」清除。
package com.dailyscore.app.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

/** 入睡窗口下限：前一天 18:00。 */
private const val BEDTIME_LOWER_HOUR = 18

/** 入睡窗口上限：当天 06:00。 */
private const val BEDTIME_UPPER_HOUR = 6

/** 起床窗口下限：当天 03:00。 */
private const val WAKE_LOWER_HOUR = 3

/** 起床窗口上限：当天 14:00。 */
private const val WAKE_UPPER_HOUR = 14

/** 入睡时间与起床时间相差不到这个值时，视为跨过午夜（自动顺延）。 */
private const val FALLBACK_SLEEP_HOURS = 8L

/**
 * 手动睡眠填写弹窗。
 *
 * 用法（界面层）：
 * ```
 * if (showManual) {
 *     ManualSleepDialog(
 *         initialStart = DSTime.toDateTime(day.sleepStart),
 *         initialEnd = DSTime.toDateTime(day.sleepEnd),
 *         hasManualData = day.sleepSource == "manual",
 *         onSave = { start, end ->
 *             scope.launch {
 *                 val updated = repo.setManualSleep(day, start, end)
 *                 showManual = false
 *                 // 用 updated 重建 HealthUiState
 *             }
 *         },
 *         onUseHealth = {
 *             scope.launch {
 *                 val updated = repo.clearManualSleep(day)
 *                 showManual = false
 *                 // 重新 HealthConnectRepository.refresh(...) 读取健康睡眠
 *             }
 *         },
 *         onDismiss = { showManual = false },
 *     )
 * }
 * ```
 * [onSave] / [onUseHealth] 由调用方负责保存并关闭弹窗（弹窗自身不关闭）。
 *
 * @param initialStart 当前入睡时间；没有则传 null（默认昨天 23:00）。
 * @param initialEnd 当前起床时间；没有则传 null（默认今天 07:00）。
 * @param hasManualData 当前数据是否来自手动填写（是则显示「改用健康数据」）。
 * @param onSave 保存回调（入睡, 起床）；起床早于入睡时已自动顺延一天。
 * @param onUseHealth 清除手动填写、下次刷新改用健康数据的回调。
 * @param onDismiss 取消/关闭回调。
 */
@Composable
fun ManualSleepDialog(
    initialStart: LocalDateTime?,
    initialEnd: LocalDateTime?,
    hasManualData: Boolean,
    onSave: (start: LocalDateTime, end: LocalDateTime) -> Unit,
    onUseHealth: () -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    val bedtimeLower = remember(today) { today.minusDays(1).atTime(BEDTIME_LOWER_HOUR, 0) }
    val bedtimeUpper = remember(today) { today.atTime(BEDTIME_UPPER_HOUR, 0) }
    val wakeLower = remember(today) { today.atTime(WAKE_LOWER_HOUR, 0) }
    val wakeUpper = remember(today) { today.atTime(WAKE_UPPER_HOUR, 0) }

    var start by remember(today) {
        mutableStateOf(
            clampDateTime(
                initialStart ?: today.atStartOfDay().minusHours(1),   // 默认昨天 23:00
                bedtimeLower,
                bedtimeUpper,
            ),
        )
    }
    var end by remember(today) {
        mutableStateOf(
            clampDateTime(
                initialEnd ?: today.atStartOfDay().plusHours(7),      // 默认今天 07:00
                wakeLower,
                wakeUpper,
            ),
        )
    }
    var step by remember { mutableStateOf(ManualSleepStep.Idle) }

    when (step) {
        ManualSleepStep.Idle -> SleepEditDialog(
            start = start,
            end = end,
            today = today,
            hasManualData = hasManualData,
            onPickBedtime = { hour, minute ->
                val picked = clampDateTime(
                    resolveBedtime(today, hour, minute),
                    bedtimeLower,
                    bedtimeUpper,
                )
                start = picked
                if (!end.isAfter(picked)) {
                    end = clampDateTime(picked.plusHours(FALLBACK_SLEEP_HOURS), wakeLower, wakeUpper)
                }
            },
            onPickWake = { step = ManualSleepStep.WakeTime },
            onSave = {
                val savedEnd = if (end.isAfter(start)) end else start.plusHours(FALLBACK_SLEEP_HOURS)
                onSave(start, savedEnd)
            },
            onUseHealth = onUseHealth,
            onDismiss = onDismiss,
        )

        ManualSleepStep.WakeTime -> SleepTimePickerDialog(
            title = "起床时间",
            initialHour = end.hour,
            initialMinute = end.minute,
            onConfirm = { hour, minute ->
                end = clampDateTime(
                    LocalDateTime.of(today, LocalTime.of(hour, minute)),
                    wakeLower,
                    wakeUpper,
                )
                step = ManualSleepStep.Idle
            },
            onDismiss = { step = ManualSleepStep.Idle },
        )
    }
}

// MARK: 主弹窗

@Composable
private fun SleepEditDialog(
    start: LocalDateTime,
    end: LocalDateTime,
    today: LocalDate,
    hasManualData: Boolean,
    onPickBedtime: (hour: Int, minute: Int) -> Unit,
    onPickWake: () -> Unit,
    onSave: () -> Unit,
    onUseHealth: () -> Unit,
    onDismiss: () -> Unit,
) {
    val minutes = sleepMinutes(start, end)
    val points = HealthScoring.points(today.atStartOfDay(), start, minutes)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动填写睡眠") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BedtimeDropdownRow(
                    start = start,
                    today = today,
                    onPick = onPickBedtime,
                )
                TimeRow(
                    label = "起床",
                    value = wakeLabel(end, today),
                    onClick = onPickWake,
                )
                SummaryRow(label = "睡了", value = HealthFormat.duration(minutes))
                SummaryRow(
                    label = "作息分",
                    value = "${HealthFormat.points(points)} / 10",
                    highlight = points < 5.0,
                )
                Text(
                    text = "入睡可选前一天 18:00 到当天 06:00，起床可选当天 03:00 到 14:00。" +
                        "手动填写会覆盖健康数据。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasManualData) {
                    TextButton(onClick = onUseHealth) {
                        Text("改用健康数据")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSave) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun TimeRow(label: String, value: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            Spacer(Modifier.weight(1f))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, highlight: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (highlight) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

// MARK: 入睡时 / 分下拉（18…23, 0…6 + 5 分钟一档）

@Composable
private fun BedtimeDropdownRow(
    start: LocalDateTime,
    today: LocalDate,
    onPick: (hour: Int, minute: Int) -> Unit,
) {
    var hourMenuOpen by remember { mutableStateOf(false) }
    var minuteMenuOpen by remember { mutableStateOf(false) }
    val dayPrefix = if (start.toLocalDate() == today.minusDays(1)) "昨天" else "今天"
    val minuteOptions = if (start.hour == BEDTIME_UPPER_HOUR) listOf(0) else BEDTIME_MINUTES

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("入睡", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = dayPrefix,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                TextButton(onClick = { hourMenuOpen = true }) {
                    Text(
                        text = String.format(Locale.US, "%02d 时", start.hour),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                DropdownMenu(expanded = hourMenuOpen, onDismissRequest = { hourMenuOpen = false }) {
                    BEDTIME_HOURS.forEach { hour ->
                        val prefix = if (hour >= BEDTIME_LOWER_HOUR) "昨天" else "今天"
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "$prefix ${String.format(Locale.US, "%02d", hour)} 时",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (hour == start.hour) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                hourMenuOpen = false
                                val nextMinute = if (hour == BEDTIME_UPPER_HOUR) 0 else (start.minute / 5) * 5
                                onPick(hour, nextMinute)
                            },
                        )
                    }
                }
            }
            Box {
                TextButton(onClick = { minuteMenuOpen = true }) {
                    Text(
                        text = String.format(Locale.US, "%02d 分", start.minute),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                DropdownMenu(expanded = minuteMenuOpen, onDismissRequest = { minuteMenuOpen = false }) {
                    minuteOptions.forEach { minute ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = String.format(Locale.US, "%02d 分", minute),
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (minute == start.minute) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                minuteMenuOpen = false
                                onPick(start.hour, minute)
                            },
                        )
                    }
                }
            }
        }
    }
}

// MARK: 时间选择（24 小时制；TimePicker 在 material3 仍是实验 API）

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimePickerDialog(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

// MARK: 内部状态与工具

internal val BEDTIME_HOURS: List<Int> = (18..23).toList() + (0..6).toList()
internal val BEDTIME_MINUTES: List<Int> = (0..55 step 5).toList()

/**
 * 把入睡「时 / 分」换算成完整日期时间：
 * 18～23 点算前一天，0～6 点算当天（例如 23:30 → 前一天 23:30，01:00 → 当天 01:00）。
 */
internal fun resolveBedtime(today: LocalDate, hour: Int, minute: Int): LocalDateTime {
    val safeHour = if (hour in 18..23 || hour in 0..6) hour else 23
    val safeMinute = if (safeHour == BEDTIME_UPPER_HOUR) 0 else minute.coerceIn(0, 55)
    val date = if (safeHour >= BEDTIME_LOWER_HOUR) today.minusDays(1) else today
    return LocalDateTime.of(date, LocalTime.of(safeHour, safeMinute))
}

private enum class ManualSleepStep { Idle, WakeTime }

/** 起床早于入睡时视为跨过午夜，顺延 8 小时（与 iOS ManualSleepView 的 onChange 行为一致）。 */
private fun sleepMinutes(start: LocalDateTime, end: LocalDateTime): Int {
    val realEnd = if (end.isAfter(start)) end else start.plusHours(FALLBACK_SLEEP_HOURS)
    return maxOf(0, Duration.between(start, realEnd).toMinutes().toInt())
}

private fun clampDateTime(value: LocalDateTime, lower: LocalDateTime, upper: LocalDateTime): LocalDateTime =
    when {
        value.isBefore(lower) -> lower
        value.isAfter(upper) -> upper
        else -> value
    }

private fun wakeLabel(end: LocalDateTime, today: LocalDate): String =
    if (end.toLocalDate() == today.minusDays(1)) {
        "昨天 ${HealthFormat.time(end)}"
    } else {
        "今天 ${HealthFormat.time(end)}"
    }
