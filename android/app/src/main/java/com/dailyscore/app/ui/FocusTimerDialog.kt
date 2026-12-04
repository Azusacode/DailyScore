// app/src/main/java/com/dailyscore/app/ui/FocusTimerDialog.kt
// 专注计时全屏对话框：每秒按 focusStartedAt + focusSeconds 重新计算已专注时长。
// 对应 iOS FocusTimerView.swift。
@file:OptIn(ExperimentalMaterial3Api::class)

package com.dailyscore.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PlannedItemEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime

@Composable
fun FocusTimerDialog(
    repo: DayRepository,
    item: PlannedItemEntity,
    onStopped: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val estimatedMinutes = maxOf(item.estMinutes ?: 30, 1)
    val estimatedSeconds = estimatedMinutes * 60
    val trackColor = DsColors.trackColor(item.track)

    var elapsedSeconds by remember { mutableIntStateOf(initialElapsedSeconds(item)) }
    var stopping by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(item.focusStartedAt) {
        val started = item.focusStartedAt ?: return@LaunchedEffect
        while (true) {
            val start = DSTime.toDateTime(started) ?: break
            val running = maxOf(0L, Duration.between(start, LocalDateTime.now()).seconds).toInt()
            elapsedSeconds = item.focusSeconds + running
            delay(1000)
        }
    }

    val fraction = (elapsedSeconds.toFloat() / estimatedSeconds).coerceIn(0f, 1f)
    val reached = elapsedSeconds >= estimatedSeconds

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(28.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "专注计时",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("收起") }
                }

                Spacer(Modifier.weight(1f))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = trackTitle(item.track),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(28.dp))

                    Text(
                        text = formatDuration(elapsedSeconds),
                        fontSize = 64.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = trackColor,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "预计 $estimatedMinutes 分钟",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(20.dp))

                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(10.dp),
                        color = trackColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (reached) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "已达成预计时长",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = DsColors.success,
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                val message = errorText
                if (message != null) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Button(
                    onClick = {
                        if (stopping) return@Button
                        stopping = true
                        scope.launch {
                            try {
                                repo.stopFocus(item)
                                onStopped()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                errorText = e.message ?: "结束专注失败"
                                stopping = false
                            }
                        }
                    },
                    enabled = !stopping,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (stopping) "正在结束…" else "结束专注")
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "收起不会停止计时，回到今日页可以继续查看。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun initialElapsedSeconds(item: PlannedItemEntity): Int {
    val started = item.focusStartedAt?.let { DSTime.toDateTime(it) } ?: return item.focusSeconds
    val running = maxOf(0L, Duration.between(started, LocalDateTime.now()).seconds).toInt()
    return item.focusSeconds + running
}
