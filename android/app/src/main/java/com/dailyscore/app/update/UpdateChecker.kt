// app/src/main/java/com/dailyscore/app/update/UpdateChecker.kt
// 检查更新（W5）：读取 GitHub 公开仓库的最新 Release，只用 HttpURLConnection，不引入任何网络库。
// 不依赖 Google Play 服务。
//
// 注意：check() 是阻塞调用，调用方必须自己切到 IO 线程（UpdateController.check 已经用
// Dispatchers.IO 包好）；版本比较 isNewer() 是纯函数，有 JVM 单元测试。
package com.dailyscore.app.update

import com.dailyscore.app.BuildConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Release 里的一个安装包：assets 中名字以 .apk 结尾的那个。 */
data class DSUpdateAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    /** GitHub 的 digest 字段，形如 "sha256:..."；旧版接口可能没有这一项，为 null。 */
    val digest: String? = null,
)

/** 最新 Release 的信息（字段来自 GitHub API releases/latest）。 */
data class DSUpdateInfo(
    /** tag_name，例如 "v0.3.0"。 */
    val tagName: String,
    /** Release 标题（name）；没填标题时用 tagName。 */
    val name: String,
    /** 更新说明（body），按纯文本显示。 */
    val notes: String,
    /** published_at，ISO-8601，例如 "2026-12-01T12:34:56Z"。 */
    val publishedAt: String,
    /** 安装包；这次 Release 没传 .apk 时为 null。 */
    val asset: DSUpdateAsset?,
) {
    /** 去掉前缀 v 的版本号：tag_name "v0.3.0" -> "0.3.0"。 */
    val version: String get() = stripLeadingV(tagName)
}

/** 检查更新的结果。 */
sealed class DSUpdateResult {
    /** 找到比当前版本新的 Release。 */
    data class Success(val info: DSUpdateInfo) : DSUpdateResult()

    /** 已经是最新版本。 */
    data object UpToDate : DSUpdateResult()

    /** GitHub API 限流（HTTP 403 / 429）。 */
    data object RateLimited : DSUpdateResult()

    /** 网络错误或其他失败；message 可以直接显示给用户（中文）。 */
    data class Failure(val message: String) : DSUpdateResult()
}

/**
 * 版本比较的纯函数：remote 是否比 local 新。
 *
 * 规则（与 W5 一致）：
 * - 去掉开头的 v（大小写都行），忽略 -beta / +build 之类的后缀（只看数字部分）
 * - 按 . 分段，逐段按数字比较："0.10.0" > "0.9.1"
 * - 缺失的段按 0 处理："0.2.0" 与 "0.2" 相等
 *
 * 例：isNewer("v0.3.0", "0.2.0") == true；isNewer("0.2.0", "0.2") == false。
 */
fun isNewer(remote: String, local: String): Boolean {
    val remoteParts = versionParts(remote)
    val localParts = versionParts(local)
    val size = maxOf(remoteParts.size, localParts.size)
    for (index in 0 until size) {
        val remoteValue = remoteParts.getOrElse(index) { 0L }
        val localValue = localParts.getOrElse(index) { 0L }
        if (remoteValue != localValue) return remoteValue > localValue
    }
    return false
}

/** 浏览器 fallback / 华为卓易通 用：GitHub 的 Release 页面地址。 */
fun releasesPageUrl(repo: String = BuildConfig.UPDATE_REPO): String = "https://github.com/$repo/releases"

/** 检查更新：GET /repos/{repo}/releases/latest。阻塞调用，必须在 IO 线程执行。 */
object UpdateChecker {
    private const val API_BASE = "https://api.github.com"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val USER_AGENT = "DailyScore-Android"

    /**
     * 检查是否有比 [currentVersion] 新的版本。
     *
     * @param currentVersion 当前安装的 versionName，例如 BuildConfig.VERSION_NAME。
     * @param repo GitHub 仓库，"owner/name"，默认 BuildConfig.UPDATE_REPO。
     */
    fun check(
        currentVersion: String,
        repo: String = BuildConfig.UPDATE_REPO,
    ): DSUpdateResult {
        return try {
            val connection = URL(latestReleaseApiUrl(repo)).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                connection.setRequestProperty("User-Agent", USER_AGENT)

                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        val body = connection.inputStream
                            .bufferedReader(Charsets.UTF_8)
                            .use { it.readText() }
                        val info = parseLatestRelease(body)
                        when {
                            info == null -> DSUpdateResult.Failure("最新版本信息不完整，请稍后再试")
                            isNewer(info.version, currentVersion) -> DSUpdateResult.Success(info)
                            else -> DSUpdateResult.UpToDate
                        }
                    }

                    HttpURLConnection.HTTP_FORBIDDEN, 429 -> DSUpdateResult.RateLimited
                    HttpURLConnection.HTTP_NOT_FOUND -> DSUpdateResult.Failure("仓库里还没有发布版本")
                    else -> DSUpdateResult.Failure("检查更新失败（HTTP $code），请稍后再试")
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: IOException) {
            DSUpdateResult.Failure("网络错误，请检查网络后重试")
        } catch (e: JSONException) {
            DSUpdateResult.Failure("更新信息解析失败，请稍后再试")
        } catch (e: SecurityException) {
            DSUpdateResult.Failure("没有联网权限，请检查系统设置")
        } catch (e: Exception) {
            DSUpdateResult.Failure("检查更新失败，请稍后再试")
        }
    }

    private fun latestReleaseApiUrl(repo: String): String {
        val trimmed = repo.trim().trim('/')
        return "$API_BASE/repos/$trimmed/releases/latest"
    }

    /** 解析 releases/latest 的 JSON；缺 tag_name 时返回 null。 */
    private fun parseLatestRelease(json: String): DSUpdateInfo? {
        val root = JSONObject(json)
        val tagName = root.optText("tag_name").trim()
        if (tagName.isEmpty()) return null
        return DSUpdateInfo(
            tagName = tagName,
            name = root.optText("name").trim().ifEmpty { tagName },
            notes = root.optText("body"),
            publishedAt = root.optText("published_at").trim(),
            asset = parseApkAsset(root.optJSONArray("assets")),
        )
    }

    /** assets 里找第一个名字以 .apk 结尾的。 */
    private fun parseApkAsset(assets: JSONArray?): DSUpdateAsset? {
        if (assets == null) return null
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optText("name").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optText("browser_download_url").trim()
            if (url.isEmpty()) continue
            val size = asset.optLong("size", 0L)
            return DSUpdateAsset(
                name = name,
                downloadUrl = url,
                sizeBytes = if (size > 0L) size else 0L,
                digest = asset.optText("digest").trim().ifEmpty { null },
            )
        }
        return null
    }
}

// ---------- 私有工具 ----------

/** "v1.2.3" -> "1.2.3"；"V1.2.3" 也处理。 */
private fun stripLeadingV(version: String): String {
    val trimmed = version.trim()
    return if (trimmed.startsWith("v") || trimmed.startsWith("V")) trimmed.substring(1) else trimmed
}

/**
 * 取数字部分并分段："v0.10.0-beta" -> [0, 10, 0]。
 * 第一段不是数字（比如乱写的版本号）时该段按 0 处理。
 */
private fun versionParts(version: String): List<Long> {
    val text = stripLeadingV(version)
    val numericEnd = text.indexOfFirst { !it.isDigit() && it != '.' }
    val core = if (numericEnd >= 0) text.substring(0, numericEnd) else text
    return core.split('.').map { part -> part.toLongOrNull() ?: 0L }
}

/** 取字符串字段，避免 org.json 把 JSON 的 null 变成字符串 "null"。 */
private fun JSONObject.optText(key: String): String {
    val value = opt(key) ?: return ""
    if (value == JSONObject.NULL) return ""
    return value.toString()
}
