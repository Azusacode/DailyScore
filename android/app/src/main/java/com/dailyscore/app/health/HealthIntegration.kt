// app/src/main/java/com/dailyscore/app/health/HealthIntegration.kt
// 把健康数据接进界面：今日页健康卡片 + 设置页健康分区。
package com.dailyscore.app.health

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 今日页分数卡下面的健康卡片。 */
@Composable
fun HealthCardSection(repo: DayRepository, refreshTick: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var day by remember { mutableStateOf<DayRecordEntity?>(null) }
    var state by remember { mutableStateOf(HealthUiState(loading = true)) }
    var showManual by remember { mutableStateOf(false) }

    suspend fun reload() {
        val record = repo.ensureDay(LocalDate.now())
        day = record
        val current = repo.fetchDay(LocalDate.now()) ?: record
        val health = if (HealthConnectRepository.isAvailable(context) && HealthConnectRepository.isEnabled(context)) {
            runCatching { HealthConnectRepository.refresh(current, repo, context) }.getOrNull()
        } else {
            null
        }
        val scored = repo.score(current)
        state = HealthUiState.from(
            day = current,
            health = health,
            sleepScore = scored.sleep,
            candidates = HealthConnectRepository.gymCandidates(repo.orderedItems(current), health),
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        HealthConnectRepository.requestPermissionContract(),
    ) { granted ->
        val ok = granted.isNotEmpty()
        HealthConnectRepository.setEnabled(context, ok)
        scope.launch { reload() }
    }

    LaunchedEffect(refreshTick) { reload() }

    fun requestRefresh() {
        val client = HealthConnectRepository.createClient(context)
        if (client == null || !HealthConnectRepository.isAvailable(context)) {
            scope.launch { reload() }
            return
        }
        scope.launch {
            val missing = runCatching { HealthConnectRepository.missingReadPermissions(client) }
                .getOrElse { emptySet() }
            if (missing.isNotEmpty()) {
                permissionLauncher.launch(missing)
            } else {
                HealthConnectRepository.setEnabled(context, true)
                reload()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (HealthConnectRepository.isAvailable(context)) {
            HealthCard(
                state = state,
                onManualClick = { showManual = true },
                onRefresh = { requestRefresh() },
                onCompleteGym = { item, workout ->
                    scope.launch {
                        runCatching { HealthConnectRepository.completeGym(repo, item, workout) }
                        reload()
                    }
                },
            )
        } else {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("健康数据不可用", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "这台设备没有 Health Connect（部分国行系统）。可以手动填写睡眠。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { showManual = true }) { Text("手动填写睡眠") }
                }
            }
        }
    }

    if (showManual) {
        val current = day
        ManualSleepDialog(
            initialStart = state.sleepStart,
            initialEnd = state.sleepEnd,
            hasManualData = state.hasManualSleep,
            onSave = { start, end ->
                val record = current
                if (record != null) {
                    scope.launch {
                        repo.setManualSleep(record, start, end)
                        showManual = false
                        reload()
                    }
                }
            },
            onUseHealth = {
                val record = current
                if (record != null) {
                    scope.launch {
                        repo.clearManualSleep(record)
                        showManual = false
                        reload()
                    }
                }
            },
            onDismiss = { showManual = false },
        )
    }
}

/** 设置页的「健康」分区。 */
@Composable
fun HealthSettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val available = remember { HealthConnectRepository.isAvailable(context) }
    var enabled by remember { mutableStateOf(HealthConnectRepository.isEnabled(context)) }
    var share by remember { mutableStateOf(HealthConnectRepository.shareWithAI(context)) }
    var message by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        HealthConnectRepository.requestPermissionContract(),
    ) { granted ->
        val ok = granted.isNotEmpty()
        HealthConnectRepository.setEnabled(context, ok)
        enabled = ok
        message = if (ok) "已获得健康数据权限" else "没有获得权限：去 设置 → 健康 → 数据访问与设备 检查"
    }

    Column {
        ListItem(
            headlineContent = { Text("读取健康数据") },
            supportingContent = {
                Text(if (available) "睡眠、步数、心率、体能训练，只在本机使用" else "这台设备不支持 Health Connect，请用手动填写")
            },
            trailingContent = {
                Switch(
                    checked = enabled && available,
                    enabled = available,
                    onCheckedChange = { on ->
                        if (!on) {
                            HealthConnectRepository.setEnabled(context, false)
                            enabled = false
                        } else {
                            val client = HealthConnectRepository.createClient(context)
                            if (client == null) {
                                message = "这台设备不支持 Health Connect"
                            } else {
                                scope.launch {
                                    val granted = runCatching {
                                        HealthConnectRepository.hasAllReadPermissions(client)
                                    }.getOrDefault(false)
                                    if (granted) {
                                        HealthConnectRepository.setEnabled(context, true)
                                        enabled = true
                                    } else {
                                        permissionLauncher.launch(HealthConnectRepository.readPermissions)
                                    }
                                }
                            }
                        }
                    },
                )
            },
        )
        ListItem(
            headlineContent = { Text("AI 点评附上健康摘要") },
            supportingContent = { Text("会发送睡眠时长、入睡时间、步数、心率等数值给 DeepSeek；关掉后不发送") },
            trailingContent = {
                Switch(
                    checked = share,
                    onCheckedChange = {
                        share = it
                        HealthConnectRepository.setShareWithAI(context, it)
                    },
                )
            },
        )
        Text(
            "小米：在「小米运动健康 → 我的 → 第三方数据管理 → Health Connect」打开同步。\n" +
                "华为运动健康不支持第三方读取，请用手动填写。\n" +
                "读不到数据时：打开「Health Connect → 应用权限 → DailyScore」，确认睡眠、步数等权限已打开" +
                "（Android 14 起在 设置 → 安全与隐私 → 隐私控制 → Health Connect）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (message != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(message!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
