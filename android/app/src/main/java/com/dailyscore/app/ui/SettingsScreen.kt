// app/src/main/java/com/dailyscore/app/ui/SettingsScreen.kt
// 设置页：地点、计划数据导入、提醒 / 健康槽位、评分规则（开关显示）、关于。
// 对应 iOS SettingsView.swift + PlaceEditorView.swift（Android 侧没有地图依赖，只保存坐标与半径）。
@file:OptIn(ExperimentalMaterial3Api::class)

package com.dailyscore.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.dailyscore.app.ai.DeepSeekService
import com.dailyscore.app.data.DSIeltsProgress
import com.dailyscore.app.data.DSIeltsWords
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.SavedPlaceEntity
import com.dailyscore.app.model.DSSleepGoal
import com.dailyscore.app.model.PlaceKind
import com.dailyscore.app.model.ScoringRules
import com.dailyscore.app.scoring.AppRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    repo: DayRepository,
    currentLocation: suspend () -> Pair<Double, Double>? = { null },
    refreshTick: Int = 0,
    onDataChanged: () -> Unit = {},
    reminderSection: @Composable () -> Unit = {},
    healthSection: @Composable () -> Unit = {},
    onRestartTutorial: () -> Unit = {},
    updateSection: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var sleepGoal by remember { mutableStateOf(DSSleepGoal.current) }
    var places by remember { mutableStateOf<List<SavedPlaceEntity>>(emptyList()) }
    var importedDate by remember { mutableStateOf<LocalDate?>(null) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showRules by rememberSaveable { mutableStateOf(false) }
    var editingPlace by remember { mutableStateOf<PlaceKind?>(null) }
    var ieltsProgress by remember { mutableStateOf<DSIeltsProgress?>(null) }
    var ieltsBusy by remember { mutableStateOf(false) }

    LaunchedEffect(refreshTick) {
        try {
            places = repo.places()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorText = e.message ?: "读取地点失败"
        }
        importedDate = repo.importedSnapshotDate()
        ieltsProgress = runCatching { DSIeltsWords.loadProgress(context, repo) }.getOrNull()
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val message = repo.importSnapshot(uri)
                    // 导入新数据后：今天和未来未锁定的天按新数据重排，自建项目保留（对应 iOS regenerateUpcoming）。
                    val regenerated = withContext(Dispatchers.IO) { DayPlanning.regenerateUpcoming(repo) }
                    importMessage = if (regenerated > 0) "$message，已按新数据重排 $regenerated 天" else message
                    importedDate = repo.importedSnapshotDate()
                    onDataChanged()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errorText = e.message ?: "导入失败"
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---------- 地点 ----------
            item(key = "places-title") { DsSectionTitle("地点") }
            item(key = "places") {
                DsCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    PlaceKind.savable.forEachIndexed { index, kind ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        PlaceRow(
                            kind = kind,
                            place = places.firstOrNull { it.kindRaw == kind.raw },
                            onEdit = { editingPlace = kind },
                        )
                    }
                }
            }
            item(key = "places-footer") {
                Text(
                    text = "打卡时用地点判断「在计划地点」；新地点未设置坐标时不核对定位。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            // ---------- 数据 ----------
            item(key = "data-title") { DsSectionTitle("数据") }
            item(key = "data") {
                DsCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    ListItem(
                        headlineContent = { Text("导入计划数据") },
                        supportingContent = {
                            Text(
                                if (importedDate != null) "已导入：${formatDate(importedDate)}" else "未导入",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingContent = {
                            TextButton(
                                onClick = {
                                    importLauncher.launch(
                                        arrayOf("application/json", "text/plain", "application/octet-stream"),
                                    )
                                },
                            ) { Text("导入") }
                        },
                    )
                    val message = importMessage
                    if (message != null) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            item(key = "data-footer") {
                Text(
                    text = "导入网页导出的第 4 版备份后，今天和未来未锁定的计划会按新数据重排，自建项目保留。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            // ---------- 提醒 / 健康：由上层注入的槽位（A4 / A6），ui 层不含任何逻辑 ----------
            item(key = "tutorial") {
                ListItem(
                    headlineContent = { Text("重新查看使用导引") },
                    supportingContent = { Text("从今日页第 1 步开始，带你添加并删除一个示例项目") },
                    modifier = Modifier.clickable { onRestartTutorial() },
                )
            }

            // ---------- 免打扰（面试、考试时手动打开） ----------
            item(key = "quiet") { QuietSettingsSection() }

            item(key = "reminder-slot") { reminderSection() }

            // ---------- 作息目标（在「健康」分区上方，对应 iOS 设置 → 作息目标） ----------
            item(key = "sleep-goal-title") { DsSectionTitle("作息目标") }
            item(key = "sleep-goal") {
                SleepGoalSection(
                    goal = sleepGoal,
                    standardText = sleepStandardText(sleepGoal),
                    onGoalChange = { goal ->
                        val clean = DSSleepGoal.clamp(goal)
                        sleepGoal = clean
                        DSSleepGoal.save(context, clean)
                        onDataChanged()
                    },
                )
            }

            item(key = "health-slot") { healthSection() }

            // ---------- 英语单词 ----------
            val ielts = ieltsProgress
            if (ielts != null && ielts.dailyWords > 0) {
                item(key = "ielts-title") { DsSectionTitle("英语单词") }
                item(key = "ielts-section") {
                    IeltsSettingsSection(
                        progress = ielts,
                        busy = ieltsBusy,
                        onSetDay = { newDay ->
                            if (ieltsBusy) return@IeltsSettingsSection
                            ieltsBusy = true
                            scope.launch {
                                try {
                                    DSIeltsWords.setCurrentDay(context, repo, newDay)
                                    ieltsProgress = DSIeltsWords.loadProgress(context, repo)
                                    onDataChanged()
                                } finally {
                                    ieltsBusy = false
                                }
                            }
                        },
                    )
                }
            }

            // ---------- AI ----------
            item(key = "ai-title") { DsSectionTitle("AI（DeepSeek）") }
            item(key = "ai-section") { AISettingsSection() }

            // ---------- 评分规则 ----------
            item(key = "rules-title") { DsSectionTitle("评分规则") }
            item(key = "rules-switch") {
                DsCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "显示评分规则", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "规则固定，暂不可改。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = showRules, onCheckedChange = { showRules = it })
                    }
                }
            }
            if (showRules) {
                item(key = "rules") {
                    DsCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                        ruleRows().forEach { (title, value) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 关于与更新 ----------
            item(key = "update-slot") { updateSection() }

            item(key = "about-title") { DsSectionTitle("关于") }
            item(key = "about") {
                DsCard(modifier = Modifier.fillMaxWidth()) {
                    AboutRow(label = "应用", value = "DailyScore")
                    AboutRow(label = "版本", value = com.dailyscore.app.BuildConfig.VERSION_NAME)
                    AboutRow(label = "数据", value = "只保存在本机")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "每天 100 分：早间确认 10 分 + 作息 10 分 + 任务 80 分，按完成时间与地点折算。数据只在本机；只在检查更新时访问 GitHub。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // ---------- 地点编辑 ----------
    editingPlace?.let { kind ->
        PlaceEditorDialog(
            kind = kind,
            existing = places.firstOrNull { it.kindRaw == kind.raw },
            currentLocation = currentLocation,
            onDismiss = { editingPlace = null },
            onSave = { name, latitude, longitude, radius ->
                editingPlace = null
                scope.launch {
                    try {
                        repo.savePlace(kind, name, latitude, longitude, radius)
                        places = repo.places()
                        onDataChanged()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorText = e.message ?: "保存地点失败"
                    }
                }
            },
        )
    }

    val message = errorText
    if (message != null) {
        AlertDialog(
            onDismissRequest = { errorText = null },
            title = { Text("操作失败") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { errorText = null }) { Text("好") } },
        )
    }
}

// ---------- 地点行 ----------

@Composable
private fun PlaceRow(
    kind: PlaceKind,
    place: SavedPlaceEntity?,
    onEdit: () -> Unit,
) {
    val title = placeTitle(kind)
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Text(
                text = if (place == null) "未设置" else "已设置 · 半径 ${place.radius.roundToInt()} 米",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            TextButton(onClick = onEdit) { Text("设置") }
        },
    )
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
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

// ---------- 地点编辑对话框 ----------

@Composable
private fun PlaceEditorDialog(
    kind: PlaceKind,
    existing: SavedPlaceEntity?,
    currentLocation: suspend () -> Pair<Double, Double>?,
    onDismiss: () -> Unit,
    onSave: (name: String, latitude: Double, longitude: Double, radius: Double) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val title = placeTitle(kind)

    var latitude by remember { mutableStateOf(existing?.latitude ?: 0.0) }
    var longitude by remember { mutableStateOf(existing?.longitude ?: 0.0) }
    var radius by remember { mutableStateOf((existing?.radius ?: 300.0).coerceIn(100.0, 1000.0).toFloat()) }
    var locating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun locateNow() {
        if (locating) return
        locating = true
        scope.launch {
            try {
                val location = currentLocation()
                if (location != null) {
                    latitude = location.first
                    longitude = location.second
                    message = "已使用当前位置，可以再调整半径"
                } else {
                    message = "没能取到位置，请检查定位权限或走到窗边再试"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "定位失败"
            } finally {
                locating = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            locateNow()
        } else {
            message = "没有定位权限：去 设置 → 应用 → DailyScore → 权限 打开「位置」"
        }
    }

    fun onLocateClick() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            locateNow()
        } else {
            permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Text(
                    text = "设置「$title」位置",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "打卡时，坐标落在半径内就算「在计划地点」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = coordinateText(latitude, longitude),
                    onValueChange = { /* 只读展示 */ },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("坐标") },
                    singleLine = true,
                    readOnly = true,
                )

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "判定半径", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = radius,
                        onValueChange = {
                            radius = (it / 50f).roundToInt() * 50f
                        },
                        valueRange = 100f..1000f,
                        steps = 17,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${radius.roundToInt()} 米",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.width(58.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onLocateClick() },
                    enabled = !locating,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (locating) "定位中…" else "使用当前位置") }

                val hint = message
                if (hint != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            onSave(title, latitude, longitude, radius.toDouble())
                        },
                        enabled = latitude != 0.0 || longitude != 0.0,
                    ) { Text("保存") }
                }
            }
        }
    }
}

private fun coordinateText(latitude: Double, longitude: Double): String {
    if (latitude == 0.0 && longitude == 0.0) return "未设置（点下方按钮获取）"
    return String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
}

@Composable
private fun IeltsSettingsSection(
    progress: DSIeltsProgress,
    busy: Boolean,
    onSetDay: (Int) -> Unit,
) {
    DsCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "今天是第几天", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "共 ${progress.totalDays} 天 · 每天 ${progress.dailyWords} 词 · 还剩 ${progress.remainingDays} 天",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = { onSetDay((progress.currentDay - 1).coerceAtLeast(1)) },
                enabled = !busy && progress.currentDay > 1,
            ) { Text("−") }
            Text(
                text = "第 ${progress.currentDay} 天",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
            TextButton(
                onClick = { onSetDay((progress.currentDay + 1).coerceAtMost(progress.totalDays)) },
                enabled = !busy && progress.currentDay < progress.totalDays,
            ) { Text("＋") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "修改后会自动重排今天（未锁定时）和以后的英语单词计划。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AISettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(DeepSeekService.isEnabled(context)) }
    var hasKey by remember { mutableStateOf(DeepSeekService.hasKey(context)) }
    var keyInput by remember { mutableStateOf("") }
    var modelInput by remember { mutableStateOf(DeepSeekService.model(context)) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    DsCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "启用 AI 一句话规划", style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "关闭时不发送任何网络请求。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = { checked ->
                    enabled = checked
                    DeepSeekService.setEnabled(context, checked)
                    testResult = null
                },
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        Text(
            text = if (hasKey) "API Key：已保存 ••••" else "API Key：未保存",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(
                value = keyInput,
                onValueChange = { keyInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(if (hasKey) "更换 API Key" else "输入 DeepSeek API Key") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = {
                    DeepSeekService.saveKey(context, keyInput)
                    hasKey = DeepSeekService.hasKey(context)
                    keyInput = ""
                    testResult = if (hasKey) "已保存 Key" else "已清除 Key"
                },
                enabled = keyInput.isNotBlank(),
            ) { Text("保存") }
            if (hasKey) {
                TextButton(
                    onClick = {
                        DeepSeekService.deleteKey(context)
                        hasKey = false
                        keyInput = ""
                        testResult = "已清除 Key"
                    },
                ) { Text("清除", color = MaterialTheme.colorScheme.error) }
            }
        }

        Spacer(Modifier.height(10.dp))
        androidx.compose.material3.OutlinedTextField(
            value = modelInput,
            onValueChange = { value ->
                modelInput = value
                DeepSeekService.setModel(context, value)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("模型名") },
            placeholder = { Text(DeepSeekService.DEFAULT_MODEL) },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "默认 deepseek-flash（最便宜；需要更强可填 deepseek-v4-pro）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    if (testing) return@TextButton
                    testing = true
                    testResult = null
                    scope.launch {
                        try {
                            val reply = DeepSeekService.testConnection(context)
                            testResult = "连接成功：$reply"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            testResult = e.message ?: "连接失败"
                        } finally {
                            testing = false
                        }
                    }
                },
                enabled = enabled && hasKey && !testing,
            ) {
                Text(if (testing) "测试中…" else "测试连接")
            }
            if (testing) {
                Spacer(Modifier.width(6.dp))
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }
        val status = testResult
        if (status != null) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = if (status.startsWith("连接成功") || status.startsWith("已保存")) {
                    DsColors.success
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
    }
}

// ---------- 作息目标 ----------

/** 目标入睡时间：相对 00:00 的分钟数（-180…120）→「23:30」。 */
private fun bedtimeText(minutes: Int): String {
    val value = ((minutes % 1440) + 1440) % 1440
    return String.format(Locale.US, "%02d:%02d", value / 60, value % 60)
}

/** 目标睡眠时长：分钟 →「7 小时 30 分」/「8 小时」。 */
private fun durationText(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分"
}

/** 「入睡：23:30 前 5 分 · 24:00 前 3 分 · 00:30 前 1 分；时长：≥8 小时 5 分 · …」 */
private fun sleepStandardText(goal: DSSleepGoal): String {
    val rules = ScoringRules.standard.with(goal)
    val bed = rules.bedtimeTiers.joinToString(" · ") {
        "${bedtimeText(it.threshold)} 前 ${it.points.roundToInt()} 分"
    }
    val duration = rules.durationTiers.joinToString(" · ") {
        "≥${durationText(it.threshold)} ${it.points.roundToInt()} 分"
    }
    return "入睡：$bed ；时长：$duration"
}

@Composable
private fun SleepGoalSection(
    goal: DSSleepGoal,
    standardText: String,
    onGoalChange: (DSSleepGoal) -> Unit,
) {
    var bedtimeMenuOpen by remember { mutableStateOf(false) }
    val bedtimeOptions = remember { DSSleepGoal.bedtimeRange.step(15).toList() }
    DsCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "目标入睡时间", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.weight(1f))
            Box {
                TextButton(onClick = { bedtimeMenuOpen = true }) {
                    Text(
                        text = bedtimeText(goal.bedtimeMinutes),
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    )
                }
                DropdownMenu(expanded = bedtimeMenuOpen, onDismissRequest = { bedtimeMenuOpen = false }) {
                    bedtimeOptions.forEach { minutes ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = bedtimeText(minutes),
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    fontWeight = if (minutes == goal.bedtimeMinutes) {
                                        FontWeight.SemiBold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            },
                            onClick = {
                                bedtimeMenuOpen = false
                                onGoalChange(goal.copy(bedtimeMinutes = minutes))
                            },
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "目标睡眠时长", style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { onGoalChange(goal.copy(durationMinutes = goal.durationMinutes - 30)) },
                enabled = goal.durationMinutes > DSSleepGoal.durationRange.first,
            ) { Text("−") }
            Text(
                text = durationText(goal.durationMinutes),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
            TextButton(
                onClick = { onGoalChange(goal.copy(durationMinutes = goal.durationMinutes + 30)) },
                enabled = goal.durationMinutes < DSSleepGoal.durationRange.last,
            ) { Text("＋") }
        }
        Text(
            text = standardText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "改目标后，过去几天的作息分也按新目标重算。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------- 评分规则行 ----------

private fun ruleRows(): List<Pair<String, String>> {
    // 作息规则按设置里的当前目标显示（与 iOS ScoringRules.default 一致）。
    val rules = AppRules.default.with(DSSleepGoal.current)
    val morningFull = String.format(
        Locale.US, "%02d:%02d",
        rules.morningFullBefore.first, rules.morningFullBefore.second,
    )
    val morningPartial = String.format(
        Locale.US, "%02d:%02d",
        rules.morningPartialBefore.first, rules.morningPartialBefore.second,
    )
    val bedtimeRule = rules.bedtimeTiers.joinToString(" · ") { tier ->
        "${bedtimeText(tier.threshold)} 前 ${tier.points.roundToInt()} 分"
    }
    val durationRule = rules.durationTiers.joinToString(" · ") { tier ->
        "≥${durationText(tier.threshold)} ${tier.points.roundToInt()} 分"
    }
    return listOf(
        "早间满分" to "${formatPoints(rules.morningMax)} 分",
        "作息满分" to "${formatPoints(rules.sleepMax)} 分",
        "入睡时间" to bedtimeRule,
        "睡眠时长" to durationRule,
        "任务满分" to "${formatPoints(rules.tasksMax)} 分",
        "拿满早间分" to "$morningFull 前锁定计划",
        "部分早间分" to "$morningPartial 前锁定 ${formatPoints(rules.morningPartialPoints)} 分",
        "计划下限" to "建议权重的 ${(rules.minPlanRatio * 100).roundToInt()}%",
        "签到时限" to "开始后 ${rules.checkInMinutes} 分钟",
        "迟到签到" to "完成度 ${(rules.lateAttendanceCompletion * 100).roundToInt()}%",
        "完成宽限" to "计划结束后 ${rules.graceMinutes} 分钟",
        "22 点后完成" to "时间系数 ${(rules.afterNightFactor * 100).roundToInt()}%",
        "超时完成" to "时间系数 ${(rules.lateFactor * 100).roundToInt()}%",
        "不在计划地点" to "地点系数 ${(rules.outsideFactor * 100).roundToInt()}%",
        "定位失败" to "地点系数 ${(rules.unknownLocationFactor * 100).roundToInt()}%",
        "专注达标" to "预计时长的 ${(rules.studyFullRatio * 100).roundToInt()}%",
        "没开计时" to "完成度 ${(rules.studyNoTimerCompletion * 100).roundToInt()}%",
        "屏幕惩罚上限" to "${rules.screenPenaltyCap} 分",
    )
}
