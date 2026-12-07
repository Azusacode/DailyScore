// app/src/main/java/com/dailyscore/app/ui/QuietModeUi.kt
// 免打扰的界面（对应 iOS Views/DSQuietModeViews.swift）：今日页右上角的 🌙 菜单、今日页提示条、
// 设置里的分区、长按卡片的「这段时间免打扰」。规则见 reminders/QuietMode.kt。
package com.dailyscore.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dailyscore.app.reminders.QuietMode
import com.dailyscore.app.reminders.QuietWindow
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val QuietColor = Color(0xFF5856D6) // indigo
private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val MD: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")

/** 外面传进来的 now 隔一阵才更新（只用来定时刷新）；判断用真正的现在，刚打开就能显示「免打扰中」。 */
fun quietNow(now: LocalDateTime): LocalDateTime = maxOf(now, LocalDateTime.now())

/** 当前的免打扰时段（改动后自动刷新）。 */
@Composable
fun rememberQuietWindows(now: LocalDateTime): List<QuietWindow> {
    val context = LocalContext.current
    val version by QuietMode.version.collectAsState()
    return remember(version, now) { QuietMode.load(context, now) }
}

/** 今日页右上角：🌙（开着时显示结束时间），点开是菜单。 */
@Composable
fun QuietHeaderButton(now: LocalDateTime) {
    val version by QuietMode.version.collectAsState()
    @Suppress("NAME_SHADOWING") val now = remember(version, now) { quietNow(now) }
    val windows = rememberQuietWindows(now)
    val until = QuietMode.quietUntil(now, windows)
    var expanded by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(
                text = if (until == null) "🌙" else "🌙 ${HM.format(until)}",
                color = if (until == null) MaterialTheme.colorScheme.primary else QuietColor,
                fontWeight = FontWeight.SemiBold,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            QuietMenuItems(now = now, until = until, onDone = { expanded = false }, onPickEnd = {
                expanded = false
                picking = true
            })
        }
    }
    if (picking) QuietEndPickerDialog(onDismiss = { picking = false })
}

@Composable
private fun QuietMenuItems(
    now: LocalDateTime,
    until: LocalDateTime?,
    onDone: () -> Unit,
    onPickEnd: () -> Unit,
) {
    val context = LocalContext.current
    fun change(edit: (List<QuietWindow>) -> List<QuietWindow>) {
        QuietMode.update(context, edit)
        onDone()
    }
    if (until != null) {
        DropdownMenuItem(
            text = { Text("免打扰中，${HM.format(until)} 自动结束", style = MaterialTheme.typography.labelMedium) },
            onClick = {},
            enabled = false,
        )
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text("延长 30 分钟") },
            onClick = { change { QuietMode.startingNow(it, until.plusMinutes(30), LocalDateTime.now()) } },
        )
        DropdownMenuItem(
            text = { Text("结束免打扰", color = MaterialTheme.colorScheme.error) },
            onClick = { change { QuietMode.stopping(it, LocalDateTime.now()) } },
        )
    } else {
        DropdownMenuItem(
            text = { Text("开启免打扰：DailyScore 不响、不震动", style = MaterialTheme.typography.labelMedium) },
            onClick = {},
            enabled = false,
        )
        HorizontalDivider()
        for (preset in QuietMode.presets(now)) {
            DropdownMenuItem(
                text = { Text(preset.title) },
                onClick = {
                    val length = java.time.Duration.between(now, preset.end)
                    change { QuietMode.startingNow(it, LocalDateTime.now().plus(length), LocalDateTime.now()) }
                },
            )
        }
        DropdownMenuItem(text = { Text("选择结束时间…") }, onClick = onPickEnd)
    }
}

/** 选「几点结束」（比现在早就是明天这个时间，最多 24 小时）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuietEndPickerDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val initial = remember { LocalDateTime.now().plusMinutes(90) }
    val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("免打扰到…") },
        text = {
            Column {
                TimePicker(state = state)
                Text(
                    text = "到这个时间之前，DailyScore 的提醒不响、不震动，只留在通知栏；闹钟也不响。到时间自动结束。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val now = LocalDateTime.now()
                val end = QuietMode.endAt(state.hour, state.minute, now)
                QuietMode.update(context) { QuietMode.startingNow(it, end, now) }
                onDismiss()
            }) { Text("开始") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 今日页顶部：免打扰中的提示（带「结束」）；今天稍后有安排好的免打扰时也提一句。 */
@Composable
fun QuietBanner(now: LocalDateTime) {
    val context = LocalContext.current
    val version by QuietMode.version.collectAsState()
    @Suppress("NAME_SHADOWING") val now = remember(version, now) { quietNow(now) }
    val windows = rememberQuietWindows(now)
    val until = QuietMode.quietUntil(now, windows)
    if (until != null) {
        QuietRow(
            title = "🌙 免打扰中",
            detail = "到 ${HM.format(until)} 自动结束 · 提醒不响不震，只留在通知栏",
            button = "结束",
        ) { QuietMode.update(context) { QuietMode.stopping(it, LocalDateTime.now()) } }
        return
    }
    val next = windows.firstOrNull { it.start.isAfter(now) && it.start.toLocalDate() == now.toLocalDate() } ?: return
    QuietRow(
        title = "${HM.format(next.start)}–${HM.format(next.end)} 自动免打扰",
        detail = next.title,
        button = "取消",
    ) { QuietMode.update(context) { list -> list.filter { it.id != next.id } } }
}

@Composable
private fun QuietRow(title: String, detail: String, button: String, onClick: () -> Unit) {
    DsCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = QuietColor)
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onClick) { Text(button, color = QuietColor) }
        }
    }
}

/** 长按菜单里的「这段时间免打扰」：有开始和结束时间、还没结束的项目才有（返回 null 就不显示）。 */
fun quietMenuLabel(window: QuietWindow?, windows: List<QuietWindow>): String? {
    window ?: return null
    return if (windows.any { it.id == window.id }) "取消这段时间的免打扰" else "这段时间免打扰"
}

/** 设置里的「免打扰」分区。 */
@Composable
fun QuietSettingsSection(now: LocalDateTime = LocalDateTime.now()) {
    val context = LocalContext.current
    val version by QuietMode.version.collectAsState()
    @Suppress("NAME_SHADOWING") val now = remember(version, now) { quietNow(now) }
    val windows = rememberQuietWindows(now)
    val until = QuietMode.quietUntil(now, windows)
    var expanded by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DsSectionTitle("免打扰")
        DsCard(modifier = Modifier.fillMaxWidth()) {
            if (until != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🌙 免打扰中，到 ${HM.format(until)}", modifier = Modifier.weight(1f), color = QuietColor)
                    TextButton(onClick = { QuietMode.update(context) { QuietMode.stopping(it, LocalDateTime.now()) } }) {
                        Text("结束", color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Box {
                    OutlinedButton(onClick = { expanded = true }) { Text("🌙 开启免打扰…") }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        QuietMenuItems(now = now, until = null, onDone = { expanded = false }, onPickEnd = {
                            expanded = false
                            picking = true
                        })
                    }
                }
            }
            for (window in windows.filter { !it.contains(now) }) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(window.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        val day = if (window.start.toLocalDate() == now.toLocalDate()) "今天" else MD.format(window.start)
                        Text(
                            "$day ${HM.format(window.start)}–${HM.format(window.end)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { QuietMode.update(context) { list -> list.filter { it.id != window.id } } }) {
                        Text("取消")
                    }
                }
            }
        }
        Text(
            text = "面试、考试时打开：这段时间 DailyScore 的提醒不响、不震动、不弹出，只留在通知栏，全屏闹钟也不响；到时间自动结束。也可以点今日页右上角的 🌙，或长按某一项选「这段时间免打扰」提前安排。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    if (picking) QuietEndPickerDialog(onDismiss = { picking = false })
}
