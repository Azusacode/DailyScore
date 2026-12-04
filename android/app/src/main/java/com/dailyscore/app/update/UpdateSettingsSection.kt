// app/src/main/java/com/dailyscore/app/update/UpdateSettingsSection.kt
// 设置页的「关于与更新」分区 + 今日页顶部的更新横幅 + 更新状态持有者（W5）。
//
// 本文件只依赖 compose/material3 与 update/ 里的检查、安装逻辑；ui/ 只需把 UpdateSettingsSection
// 放进设置页、把 UpdateBanner 放进今日页顶部即可（见函数注释）。
package com.dailyscore.app.update

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dailyscore.app.BuildConfig
import com.dailyscore.app.ui.DsCard
import com.dailyscore.app.ui.DsSectionTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 设置页「关于与更新」分区的展示状态。
 *
 * 通常由宿主持有：check() 的返回值放进 [result]；下载进度放进 [downloadProgress]；
 * [lastCheckText] 用 UpdateController.lastCheckText() 刷新。
 */
data class UpdateUiState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    /** 0f～1f；null 表示没有在下载或进度未知。 */
    val downloadProgress: Float? = null,
    /** 最近一次检查结果；Success 表示有新版本。 */
    val result: DSUpdateResult? = null,
    /** 「上次检查」的显示文本，例如 "12/3 14:30"；null 显示「从未检查」。 */
    val lastCheckText: String? = null,
    /** 下载 / 校验 / 安装失败的提示（中文）。 */
    val downloadError: String? = null,
    /** 一般提示（例如「已调起安装程序」）。 */
    val notice: String? = null,
) {
    /** 有新版本时的 Release 信息，否则 null。 */
    val newInfo: DSUpdateInfo? get() = (result as? DSUpdateResult.Success)?.info
}

/**
 * 设置页的「关于与更新」分区（自带小节标题和卡片，作为设置页 LazyColumn 的一个 item 放进去）。
 *
 * @param state 展示状态，宿主持有。
 * @param onCheck 点「检查更新」；宿主用 UpdateController.check(currentVersion) 并更新 state。
 * @param onDownload 点「下载并安装」；宿主用 UpdateInstaller.download + verifyInstallable + install。
 * @param onOpenBrowser 用浏览器打开 URL（华为卓易通 / 小米安装失败时的兜底）；
 *        宿主用 UpdateInstaller.resolveBrowserDownload(context, url) 再 startActivity。
 * @param autoCheck 「自动检查更新」开关当前值（默认 true，存在 SharedPreferences）。
 * @param onAutoCheckChange 开关变化；宿主写 UpdateController.setAutoCheck。
 */
@Composable
fun UpdateSettingsSection(
    state: UpdateUiState,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    autoCheck: Boolean,
    onAutoCheckChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        DsSectionTitle("关于与更新")
        Spacer(Modifier.height(8.dp))
        DsCard(modifier = Modifier.fillMaxWidth()) {
            InfoRow(label = "当前版本", value = state.currentVersion.ifBlank { BuildConfig.VERSION_NAME })
            InfoRow(label = "上次检查", value = state.lastCheckText ?: "从未检查")
            Spacer(Modifier.height(10.dp))
            AutoCheckRow(autoCheck = autoCheck, onAutoCheckChange = onAutoCheckChange)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onCheck,
                enabled = !state.checking && !state.downloading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.checking) "检查中…" else "检查更新")
            }

            when (val result = state.result) {
                null -> Unit
                DSUpdateResult.UpToDate -> ResultHint("已是最新版本", isError = false)
                DSUpdateResult.RateLimited -> ResultHint("GitHub 限流了（HTTP 403），请过一会儿再试", isError = true)
                is DSUpdateResult.Failure -> ResultHint(result.message, isError = true)
                is DSUpdateResult.Success -> NewVersionBlock(
                    info = result.info,
                    state = state,
                    onDownload = onDownload,
                    onOpenBrowser = onOpenBrowser,
                )
            }

            val downloadError = state.downloadError
            if (downloadError != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = downloadError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val notice = state.notice
            if (notice != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (BuildConfig.ONLINE_UPDATE) {
                "安装包来自 GitHub Release；下载后会校验包名、版本号和签名，任何一项不一致都不会安装。"
            } else {
                "个人版安装包含真实计划，不提供在线下载和安装。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * 今日页顶部的新版本横幅（可关闭）。
 *
 * @param version 新版本号，例如 "0.3.0"。
 * @param onOpen 点「查看」；宿主切到设置页（最好滚到「关于与更新」）。
 * @param onDismiss 点「关闭」；宿主调 UpdateController.dismissBanner(version) 并隐藏横幅。
 */
@Composable
fun UpdateBanner(version: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "发现新版本 $version",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = "点「查看」到设置页下载安装",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            TextButton(onClick = onOpen) { Text("查看") }
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    }
}

/**
 * 更新模块的状态持有者：SharedPreferences 里保存上次检查时间和「自动检查更新」开关，
 * 并负责 24 小时节流、横幅关闭记录。
 *
 * 用法：
 * - 检查：`val result = controller.check(BuildConfig.VERSION_NAME)`（内部切 IO 线程）
 * - 打开 App 自动检查：`val info = controller.checkIfDue(BuildConfig.VERSION_NAME)`
 * - 横幅：`if (info != null && !controller.isBannerDismissed(info.version))` 显示 UpdateBanner，
 *   关闭时调 `controller.dismissBanner(info.version)`
 */
class UpdateController(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 「自动检查更新」开关，默认 true。 */
    var autoCheck: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CHECK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_CHECK, value).apply()
        }

    /** 上次检查的时间戳（毫秒）；0 表示从未检查。 */
    fun lastCheckMillis(): Long = prefs.getLong(KEY_LAST_CHECK, 0L)

    /** 「上次检查」的显示文本，例如 "12/3 14:30"；从未检查返回 null。 */
    fun lastCheckText(): String? {
        val millis = lastCheckMillis()
        if (millis <= 0L) return null
        return runCatching {
            Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(LAST_CHECK_FORMAT)
        }.getOrNull()
    }

    /** 用户关闭了某个版本的横幅：记住它，之后同一个版本不再弹。 */
    fun dismissBanner(version: String) {
        if (version.isBlank()) return
        prefs.edit().putString(KEY_DISMISSED_VERSION, version.trim()).apply()
    }

    /** 这个版本的横幅是否已经被用户关闭过。 */
    fun isBannerDismissed(version: String): Boolean {
        if (version.isBlank()) return false
        return prefs.getString(KEY_DISMISSED_VERSION, null) == version.trim()
    }

    /**
     * 手动 / 自动检查的公共入口：内部切到 IO 线程，成功或限流时记录上次检查时间。
     * 宿主用返回值为 UpdateUiState.result 赋值即可。
     */
    suspend fun check(currentVersion: String): DSUpdateResult = withContext(Dispatchers.IO) {
        val result = UpdateChecker.check(currentVersion)
        if (result !is DSUpdateResult.Failure) {
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
        }
        result
    }

    /**
     * 打开 App 时调用：自动检查开关为开、且距上次检查超过 24 小时时才请求 GitHub。
     * 有新版本返回 Release 信息，否则（无更新 / 未到时间 / 网络失败）返回 null。
     */
    suspend fun checkIfDue(currentVersion: String): DSUpdateInfo? {
        if (!autoCheck) return null
        val last = lastCheckMillis()
        if (last > 0L && System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return null
        return (check(currentVersion) as? DSUpdateResult.Success)?.info
    }

    companion object {
        /** 自动检查最小间隔：24 小时。 */
        const val CHECK_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L

        const val KEY_AUTO_CHECK = "ds.update.autoCheck"
        const val KEY_LAST_CHECK = "ds.update.lastCheck"
        const val KEY_DISMISSED_VERSION = "ds.update.dismissedVersion"

        private const val PREFS_NAME = "ds_prefs"
    }
}

// ---------- 私有 UI ----------

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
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

@Composable
private fun AutoCheckRow(autoCheck: Boolean, onAutoCheckChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "自动检查更新", style = MaterialTheme.typography.bodyLarge)
            Text(
                text = "打开 App 时最多每 24 小时检查一次；有新版本会在今日页顶部提示。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = autoCheck, onCheckedChange = onAutoCheckChange)
    }
}

@Composable
private fun ResultHint(text: String, isError: Boolean) {
    Spacer(Modifier.height(10.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun NewVersionBlock(
    info: DSUpdateInfo,
    state: UpdateUiState,
    onDownload: () -> Unit,
    onOpenBrowser: (String) -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    Text(
        text = "发现新版本 ${info.version}",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
    )
    val published = formatPublishedDate(info.publishedAt)
    if (published.isNotBlank()) {
        Text(
            text = "发布日期：$published",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val asset = info.asset
    if (asset != null) {
        Text(
            text = "安装包大小：${formatFileSize(asset.sizeBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (info.notes.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        // Markdown 当纯文本显示。
        Text(
            text = info.notes.trim(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))

    if (!BuildConfig.ONLINE_UPDATE) {
        // 个人版：只提示连接电脑更新，不提供下载按钮。
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Text(
                text = "个人版请连接电脑更新",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    } else if (asset == null) {
        Text(
            text = "这次发布没有附带安装包，请用浏览器打开 Release 页面下载。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { onOpenBrowser(releasesPageUrl()) }) { Text("用浏览器打开") }
    } else {
        val progress = state.downloadProgress
        if (state.downloading) {
            LinearProgressIndicator(
                progress = { (progress ?: 0f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (progress != null) "下载中 ${(progress * 100).toInt()}%" else "正在下载…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                Text("下载并安装")
            }
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { onOpenBrowser(asset.downloadUrl) }) { Text("用浏览器打开下载链接") }
    }

    if (BuildConfig.ONLINE_UPDATE) {
        Text(
            text = "华为卓易通或部分小米机型可能无法直接安装：可以点「用浏览器打开下载链接」，" +
                "下载后在文件管理里点开安装（需要允许安装未知应用）。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------- 私有工具 ----------

private val LAST_CHECK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d HH:mm")
private val PUBLISHED_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** published_at（"2026-12-01T12:34:56Z"）→ "2026-12-01"；解析失败时截取前 10 个字符。 */
private fun formatPublishedDate(raw: String): String {
    if (raw.isBlank()) return ""
    return runCatching {
        Instant.parse(raw).atZone(ZoneId.systemDefault()).toLocalDate().format(PUBLISHED_DATE_FORMAT)
    }.getOrElse { raw.take(10) }
}

/** 字节 → "8.3 MB"。 */
private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    return String.format(Locale.US, "%.1f MB", bytes.toDouble() / (1024.0 * 1024.0))
}
