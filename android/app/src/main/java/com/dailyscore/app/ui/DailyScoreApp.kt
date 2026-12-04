// app/src/main/java/com/dailyscore/app/ui/DailyScoreApp.kt
// 应用外壳：Material3 Scaffold + 底部三个 Tab（今日 / 统计 / 设置）。
// MainActivity 只负责构造 DayRepository 并调用 DailyScoreApp。
package com.dailyscore.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dailyscore.app.update.DSUpdateInfo
import com.dailyscore.app.update.InstallCheck
import com.dailyscore.app.update.InstallStart
import com.dailyscore.app.update.UpdateBanner
import com.dailyscore.app.update.UpdateChecker
import com.dailyscore.app.update.UpdateController
import com.dailyscore.app.update.UpdateInstaller
import com.dailyscore.app.update.UpdateSettingsSection
import com.dailyscore.app.update.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import com.dailyscore.app.BuildConfig
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.PrefsTutorialStore
import com.dailyscore.app.data.TutorialController

private enum class DsTab(val title: String) {
    Today("今日"),
    Stats("统计"),
    Settings("设置"),
}

/**
 * 应用入口。
 *
 * @param repo 数据仓库（由 MainActivity 构造并传入）。
 * @param currentLocation 获取当前位置的回调，只传给设置页的地点编辑（A5 接入）。
 * @param healthCard 今日页得分卡下方的可选槽位（A6 健康卡）；默认空。
 * @param reminderSection 设置页的提醒槽位（A4 提醒设置）；默认空。
 * @param healthSection 设置页的健康槽位（A6 健康设置）；默认空。
 */
@Composable
fun DailyScoreApp(
    repo: DayRepository,
    currentLocation: suspend () -> Pair<Double, Double>? = { null },
    healthCard: @Composable () -> Unit = {},
    reminderSection: @Composable () -> Unit = {},
    healthSection: @Composable () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tutorial = remember { TutorialController(PrefsTutorialStore(context)) }
    val scope = rememberCoroutineScope()

    val updateController = remember { UpdateController(context) }
    var updateState by remember { mutableStateOf(UpdateUiState(lastCheckText = updateController.lastCheckText())) }
    var autoUpdateCheck by remember { mutableStateOf(updateController.autoCheck) }
    var bannerVersion by remember { mutableStateOf<String?>(null) }

    fun checkUpdates() {
        if (updateState.checking) return
        updateState = updateState.copy(checking = true, downloadError = null, notice = null)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                UpdateChecker.check(BuildConfig.VERSION_NAME)
            }
            updateState = updateState.copy(
                checking = false,
                result = result,
                lastCheckText = updateController.lastCheckText(),
            )
        }
    }

    fun downloadAndInstall(info: DSUpdateInfo) {
        val asset = info.asset
        if (asset == null) {
            updateState = updateState.copy(downloadError = "这个版本没有提供安装包")
            return
        }
        if (updateState.downloading) return
        updateState = updateState.copy(downloading = true, downloadProgress = 0f, downloadError = null, notice = null)
        scope.launch {
            try {
                val file = UpdateInstaller.download(context, asset) { progress ->
                    updateState = updateState.copy(downloadProgress = progress)
                }
                updateState = updateState.copy(downloading = false, downloadProgress = null)
                when (val check = UpdateInstaller.verifyInstallable(context, file)) {
                    is InstallCheck.Rejected -> updateState = updateState.copy(downloadError = check.reason)
                    InstallCheck.Ok -> when (val start = UpdateInstaller.install(context, file)) {
                        is InstallStart.NeedPermission -> {
                            context.startActivity(start.intent)
                            updateState = updateState.copy(notice = "请允许安装未知应用，回来后再次点「下载并安装」")
                        }
                        InstallStart.Started -> updateState = updateState.copy(notice = "已调起系统安装程序")
                    }
                }
            } catch (e: Exception) {
                updateState = updateState.copy(
                    downloading = false,
                    downloadProgress = null,
                    downloadError = e.message ?: "下载失败",
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { repo.removeTutorialItems() }
        tutorial.startIfNeeded()
        if (updateController.autoCheck) {
            val info = withContext(Dispatchers.IO) {
                updateController.checkIfDue(BuildConfig.VERSION_NAME)
            }
            if (info != null && !updateController.isBannerDismissed(info.tagName)) {
                bannerVersion = info.tagName
            }
        }
    }

    DsTheme {
        var selectedTab by rememberSaveable { androidx.compose.runtime.mutableStateOf(0) }
        // 三个 Tab 共用的刷新信号：任何页面改数据后 +1，其它页面重新加载。
        var refreshTick by remember { mutableIntStateOf(0) }

        // 从后台回到前台时刷新一次（打卡、评分随时间变化）。
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    refreshTick += 1
                    scope.launch {
                        runCatching {
                            val day = repo.ensureDay(LocalDate.now())
                            DayPlanning.scheduleRemindersIfNeeded(context, repo, day)
                        }
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        DsTab.entries.forEachIndexed { index, tab ->
                            NavigationBarItem(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                icon = { TabIcon(tab = tab, tint = LocalContentColor.current) },
                                label = { Text(tab.title) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    when (selectedTab) {
                        0 -> TodayScreen(
                            repo = repo,
                            tutorial = tutorial,
                            refreshTick = refreshTick,
                            onRefresh = { refreshTick += 1 },
                            healthCard = healthCard,
                            updateBanner = {
                                val version = bannerVersion
                                if (version != null) {
                                    UpdateBanner(
                                        version = version,
                                        onOpen = { selectedTab = 2 },
                                        onDismiss = {
                                            updateController.dismissBanner(version)
                                            bannerVersion = null
                                        },
                                    )
                                }
                            },
                        )

                        1 -> StatsScreen(
                            repo = repo,
                            refreshTick = refreshTick,
                        )

                        else -> SettingsScreen(
                            repo = repo,
                            currentLocation = currentLocation,
                            refreshTick = refreshTick,
                            onDataChanged = { refreshTick += 1 },
                            reminderSection = reminderSection,
                            healthSection = healthSection,
                            onRestartTutorial = {
                                selectedTab = 0
                                refreshTick += 1
                                tutorial.restart()
                            },
                            updateSection = {
                                UpdateSettingsSection(
                                    state = updateState,
                                    onCheck = { checkUpdates() },
                                    onDownload = {
                                        (updateState.result as? com.dailyscore.app.update.DSUpdateResult.Success)
                                            ?.let { downloadAndInstall(it.info) }
                                    },
                                    onOpenBrowser = { url ->
                                        UpdateInstaller.resolveBrowserDownload(context, url)?.let {
                                            context.startActivity(it)
                                        }
                                    },
                                    autoCheck = autoUpdateCheck,
                                    onAutoCheckChange = {
                                        autoUpdateCheck = it
                                        updateController.autoCheck = it
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

// ---------- Tab 图标：不用 material-icons，直接用 Canvas 画，省依赖 ----------

@Composable
private fun TabIcon(tab: DsTab, tint: Color) {
    Canvas(modifier = Modifier.size(22.dp)) {
        val stroke = 1.8.dp.toPx()
        when (tab) {
            DsTab.Today -> {
                // 太阳：圆 + 八条光线。
                val radius = size.minDimension * 0.22f
                drawCircle(color = tint, radius = radius, style = Stroke(width = stroke))
                val outer = size.minDimension * 0.42f
                for (i in 0 until 8) {
                    val angle = Math.PI * i / 4.0
                    val dx = kotlin.math.cos(angle).toFloat()
                    val dy = kotlin.math.sin(angle).toFloat()
                    drawLine(
                        color = tint,
                        start = Offset(center.x + dx * radius * 1.5f, center.y + dy * radius * 1.5f),
                        end = Offset(center.x + dx * outer, center.y + dy * outer),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }

            DsTab.Stats -> {
                // 柱状图：三根柱子。
                val barWidth = size.minDimension * 0.16f
                val gap = size.minDimension * 0.14f
                val totalWidth = barWidth * 3 + gap * 2
                val left = (size.width - totalWidth) / 2f
                val bottom = size.height * 0.82f
                val heights = listOf(0.36f, 0.62f, 0.48f)
                heights.forEachIndexed { index, factor ->
                    val barHeight = size.height * factor
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(left + index * (barWidth + gap), bottom - barHeight),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barWidth / 2f),
                    )
                }
            }

            DsTab.Settings -> {
                // 滑杆：三条横线 + 三个圆点。
                val knobRadius = size.minDimension * 0.11f
                val lineStart = size.width * 0.12f
                val lineEnd = size.width * 0.88f
                val fractions = listOf(0.3f, 0.62f, 0.45f)
                fractions.forEachIndexed { index, fraction ->
                    val y = size.height * (0.2f + index * 0.3f)
                    drawLine(
                        color = tint,
                        start = Offset(lineStart, y),
                        end = Offset(lineEnd, y),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = tint,
                        radius = knobRadius,
                        center = Offset(lineStart + (lineEnd - lineStart) * fraction, y),
                    )
                }
            }
        }
    }
}
