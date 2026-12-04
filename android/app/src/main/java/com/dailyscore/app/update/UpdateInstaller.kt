// app/src/main/java/com/dailyscore/app/update/UpdateInstaller.kt
// 下载并安装新版本（W5）：只用 HttpURLConnection + PackageManager + FileProvider，不依赖网络库。
//
// 只在 BuildConfig.ONLINE_UPDATE 为 true 的公开版可用：
// - 个人版（ONLINE_UPDATE = false）里 download()/install() 会直接抛异常，UI 也不显示下载按钮；
// - 公开版（应用市场版）导出时把 build.gradle.kts 里的 ONLINE_UPDATE 改成 true。
//
// 安装前的三道检查（verifyInstallable）：包名相同、versionCode 更大、签名证书与当前安装的 App 一致。
// 依赖 AndroidManifest.xml 里的 FileProvider 声明与 res/xml/file_paths.xml（见 manifest 的 provider 配置）。
package com.dailyscore.app.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dailyscore.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** 安装前检查的结果。 */
sealed class InstallCheck {
    data object Ok : InstallCheck()

    /** 不能安装；reason 是可以直接显示给用户的中文原因。 */
    data class Rejected(val reason: String) : InstallCheck()
}

/** 调起安装的结果。 */
sealed class InstallStart {
    /** 已调起系统安装器。 */
    data object Started : InstallStart()

    /**
     * 还没拿到「安装未知应用」权限：调用方 startActivity(intent) 引导用户授权，
     * 回到 App 后再调一次 install()。
     */
    data class NeedPermission(val intent: Intent) : InstallStart()
}

/** 下载/安装失败。message 是可以直接显示给用户的中文。 */
private class DownloadException(message: String, cause: Throwable? = null) : IOException(message, cause)

object UpdateInstaller {
    /** FileProvider authority 后缀：完整 authority = "${context.packageName}.fileprovider"。 */
    const val AUTHORITY_SUFFIX = ".fileprovider"

    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val UPDATES_DIR = "updates"
    private const val USER_AGENT = "DailyScore-Android"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val BUFFER_SIZE = 8 * 1024
    private const val PROGRESS_STEP_BYTES = 128 * 1024L

    /**
     * 下载安装包到 cacheDir/updates/<name>.apk，带进度回调（0f～1f，在 IO 线程回调）。
     * 有 digest 时边下边算 SHA-256，不一致就删除文件并抛异常。
     *
     * 个人版（ONLINE_UPDATE = false）会抛 IllegalStateException。
     */
    suspend fun download(
        context: Context,
        asset: DSUpdateAsset,
        onProgress: (Float) -> Unit = {},
    ): File {
        if (!BuildConfig.ONLINE_UPDATE) {
            throw IllegalStateException("个人版不支持在线下载，请连接电脑更新")
        }
        return withContext(Dispatchers.IO) {
            val scope = this
            val dir = File(context.applicationContext.cacheDir, UPDATES_DIR)
            if (!dir.exists() && !dir.mkdirs()) {
                throw DownloadException("无法创建下载目录，请检查存储空间")
            }
            // 只保留正在下载的这一个，避免缓存里堆着好几个安装包。
            dir.listFiles()?.forEach { it.delete() }

            val target = File(dir, safeApkName(asset.name))
            val temp = File(dir, target.name + ".part")
            temp.delete()

            var connection: HttpURLConnection? = null
            var completed = false
            try {
                val conn = URL(asset.downloadUrl).openConnection() as? HttpURLConnection
                    ?: throw DownloadException("下载地址无效")
                connection = conn
                conn.requestMethod = "GET"
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("Accept", "application/octet-stream")
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.setRequestProperty("Accept-Encoding", "identity")

                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    throw DownloadException("下载失败（HTTP $code），请稍后再试")
                }
                // GitHub API 给了 size 就用它当分母，比 contentLength 可靠。
                val totalBytes = if (asset.sizeBytes > 0L) asset.sizeBytes else conn.contentLengthLong
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(BUFFER_SIZE)
                var written = 0L
                var lastEmitted = 0L
                onProgress(0f)

                FileOutputStream(temp).use { output ->
                    conn.inputStream.use { input ->
                        while (true) {
                            scope.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            written += read
                            if (totalBytes > 0L &&
                                (written - lastEmitted >= PROGRESS_STEP_BYTES || written >= totalBytes)
                            ) {
                                lastEmitted = written
                                val fraction = (written.toDouble() / totalBytes).coerceIn(0.0, 1.0)
                                onProgress(fraction.toFloat())
                            }
                        }
                    }
                }

                if (totalBytes > 0L && written != totalBytes) {
                    throw DownloadException("下载不完整（$written/$totalBytes 字节），请重试")
                }
                val expectedSha256 = expectedSha256(asset.digest)
                if (expectedSha256 != null) {
                    val actualSha256 = digest.digest().toHex()
                    if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                        throw DownloadException("安装包校验失败（SHA-256 不一致），请重新下载")
                    }
                }
                onProgress(1f)

                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                completed = true
                target
            } catch (e: IOException) {
                if (e is DownloadException) throw e
                throw DownloadException("网络错误，请检查网络后重试", e)
            } catch (e: SecurityException) {
                throw DownloadException("没有联网权限，请检查系统设置")
            } finally {
                if (!completed) temp.delete()
                connection?.disconnect()
            }
        }
    }

    /**
     * 安装前检查：包名与当前 App 相同、versionCode 更大、签名证书一致。
     * 个人版（ONLINE_UPDATE = false）直接 Rejected。
     */
    fun verifyInstallable(context: Context, file: File): InstallCheck {
        if (!BuildConfig.ONLINE_UPDATE) {
            return InstallCheck.Rejected("个人版不支持在线安装")
        }
        if (!file.isFile || file.length() <= 0L) {
            return InstallCheck.Rejected("安装包不存在，请重新下载")
        }
        val packageManager = context.packageManager
        val archive = archivePackageInfo(packageManager, file)
            ?: return InstallCheck.Rejected("无法读取安装包信息，文件可能已损坏")

        if (archive.packageName != context.packageName) {
            return InstallCheck.Rejected("安装包的应用标识与当前应用不一致")
        }
        val currentInfo = runCatching {
            packageManager.getPackageInfo(context.packageName, signingFlags())
        }.getOrNull() ?: return InstallCheck.Rejected("无法读取当前应用的信息")

        val currentVersionCode = versionCode(currentInfo)
        val archiveVersionCode = versionCode(archive)
        if (archiveVersionCode <= currentVersionCode) {
            return InstallCheck.Rejected(
                "安装包版本（$archiveVersionCode）不比当前版本（$currentVersionCode）新",
            )
        }

        val currentSigners = signerSha256(currentInfo)
        val archiveSigners = signerSha256(archive)
        if (currentSigners.isEmpty()) {
            return InstallCheck.Rejected("无法读取当前应用的签名信息")
        }
        if (archiveSigners.isEmpty()) {
            return InstallCheck.Rejected("安装包没有签名信息")
        }
        if (archiveSigners != currentSigners) {
            return InstallCheck.Rejected("安装包签名与当前应用不一致，不能覆盖安装（请从官方 Release 下载）")
        }
        return InstallCheck.Ok
    }

    /**
     * 调起系统安装器（ACTION_VIEW + application/vnd.android.package-archive）。
     *
     * 没有「安装未知应用」权限时返回 InstallStart.NeedPermission（带 Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
     * 的 Intent），调用方启动它；用户授权返回后再调一次 install()。
     *
     * 个人版（ONLINE_UPDATE = false）会抛 IllegalStateException。
     */
    fun install(context: Context, file: File): InstallStart {
        if (!BuildConfig.ONLINE_UPDATE) {
            throw IllegalStateException("个人版不支持在线安装，请连接电脑更新")
        }
        if (!file.isFile || file.length() <= 0L) {
            throw IllegalStateException("安装包不存在，请重新下载")
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            return InstallStart.NeedPermission(unknownSourcesIntent(context))
        }
        val authority = context.packageName + AUTHORITY_SUFFIX
        val uri = try {
            FileProvider.getUriForFile(context, authority, file)
        } catch (e: IllegalArgumentException) {
            // AndroidManifest.xml 里没有声明 FileProvider（或 file_paths.xml 没开放 cache/updates/）。
            throw IllegalStateException("没有配置文件共享（FileProvider authority：$authority）", e)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            InstallStart.Started
        } catch (e: ActivityNotFoundException) {
            throw IllegalStateException("系统里找不到安装程序，请用浏览器打开下载链接", e)
        }
    }

    /**
     * 华为卓易通等装不了的情况：用浏览器打开下载链接的 Intent。
     * 返回 null 只表示 URL 无效；宿主 startActivity 时用 try/catch 处理「没有浏览器」。
     *
     * 注意：Android 11 起包可见性会过滤 resolveActivity() 的结果，隐式 Intent 仍然能启动浏览器，
     * 所以 API 30+ 不拿 resolveActivity 的结果当「没有浏览器」。
     *
     * 用法：resolveBrowserDownload(context, url)?.let { context.startActivity(it) }
     */
    fun resolveBrowserDownload(context: Context, url: String): Intent? {
        if (url.isBlank()) return null
        val uri = Uri.parse(url.trim())
        if (uri.scheme.isNullOrBlank()) return null
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (resolved == null) return null
        }
        return intent
    }

    // ---------- 私有工具 ----------

    /**
     * 「安装未知应用」设置页。少数机型（部分 MIUI / 卓易通）没有这个页面，
     * 退回到应用详情页，用户在详情页里也能找到「安装未知应用」。
     */
    private fun unknownSourcesIntent(context: Context): Intent {
        val packageUri = Uri.parse("package:" + context.packageName)
        val direct = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // API 30+ 包可见性会过滤 resolveActivity 的结果，所以只在旧系统上做兜底判断。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (context.packageManager.resolveActivity(direct, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                return direct
            }
        } else {
            return direct
        }
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Suppress("DEPRECATION")
    private fun archivePackageInfo(packageManager: PackageManager, file: File): PackageInfo? {
        return packageManager.getPackageArchiveInfo(file.absolutePath, signingFlags())
    }

    /** API 28 起用 GET_SIGNING_CERTIFICATES，Android 8/9 用旧的 GET_SIGNATURES。 */
    @Suppress("DEPRECATION")
    private fun signingFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    /** 安装包的签名证书 → SHA-256 十六进制集合。 */
    @Suppress("DEPRECATION")
    private fun signerSha256(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners.orEmpty()
        } else {
            info.signatures.orEmpty()
        }
        return signatures.mapTo(LinkedHashSet()) { sha256Hex(it.toByteArray()) }
    }

    /** 安装包文件名只保留安全字符，防止路径穿越。 */
    private fun safeApkName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = buildString {
            for (char in base) {
                append(if (char.isLetterOrDigit() || char == '.' || char == '-' || char == '_') char else '_')
            }
        }
        return if (cleaned.length > 4 && cleaned.endsWith(".apk", ignoreCase = true)) cleaned else "update.apk"
    }

    /** digest 形如 "sha256:abcd..."；只有 sha256 才校验，其他算法忽略。 */
    private fun expectedSha256(digest: String?): String? {
        if (digest.isNullOrBlank()) return null
        val value = digest.trim()
        if (!value.startsWith("sha256:", ignoreCase = true)) return null
        return value.substring("sha256:".length).trim().ifEmpty { null }
    }
}

/** SHA-256（十六进制小写）。 */
private fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

/** 字节数组 → 十六进制小写字符串。 */
private fun ByteArray.toHex(): String {
    val hexChars = "0123456789abcdef"
    val out = CharArray(size * 2)
    for (index in indices) {
        val value = this[index].toInt() and 0xFF
        out[index * 2] = hexChars[value ushr 4]
        out[index * 2 + 1] = hexChars[value and 0x0F]
    }
    return String(out)
}
