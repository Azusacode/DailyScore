// app/src/main/java/com/dailyscore/app/ai/DeepSeekService.kt
// DeepSeek API（OpenAI 兼容）：一句话规划。
// 隐私：只发送这句话和今天的日期，不发送已有计划和位置。
// 只有用户自己打开 AI 开关并填写 API Key 后才会联网；关着不发任何请求。
package com.dailyscore.app.ai

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class DSAIException(message: String) : Exception(message) {
    companion object {
        fun noKey() = DSAIException("还没有填写 DeepSeek API Key 或未开启 AI（设置 → AI）")
        fun http(code: Int, message: String) = DSAIException("DeepSeek 返回错误 $code：$message")
        fun badResponse() = DSAIException("DeepSeek 的回复无法解析")
        fun network(message: String) = DSAIException("网络错误：$message")
    }
}

object DeepSeekService {
    private const val ENDPOINT = "https://api.deepseek.com/chat/completions"
    private const val PREFS_NAME = "ds_ai_prefs"
    private const val KEY_ENABLED = "ds.ai.enabled"
    private const val KEY_MODEL = "ds.ai.model"
    private const val KEY_API_CIPHER = "ds.ai.key.cipher"
    private const val KEY_API_IV = "ds.ai.key.iv"
    private const val KEY_API_PLAIN = "ds.ai.key.plain"
    private const val KEYSTORE_ALIAS = "ds_deepseek_api_key"
    const val DEFAULT_MODEL = "deepseek-flash"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun model(context: Context): String =
        prefs(context).getString(KEY_MODEL, null)?.trim()?.ifEmpty { null } ?: DEFAULT_MODEL

    fun setModel(context: Context, model: String) {
        val clean = model.trim().ifEmpty { DEFAULT_MODEL }
        prefs(context).edit().putString(KEY_MODEL, clean).apply()
    }

    fun hasKey(context: Context): Boolean = !readKey(context).isNullOrBlank()

    fun saveKey(context: Context, rawKey: String) {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            deleteKey(context)
            return
        }
        val p = prefs(context)
        val encrypted = runCatching { encryptWithKeystore(clean) }.getOrNull()
        if (encrypted != null) {
            p.edit()
                .putString(KEY_API_CIPHER, encrypted.first)
                .putString(KEY_API_IV, encrypted.second)
                .remove(KEY_API_PLAIN)
                .apply()
        } else {
            // KeyStore 不可用时退回应用私有 SharedPreferences（MODE_PRIVATE）
            p.edit()
                .putString(KEY_API_PLAIN, clean)
                .remove(KEY_API_CIPHER)
                .remove(KEY_API_IV)
                .apply()
        }
    }

    fun deleteKey(context: Context) {
        prefs(context).edit()
            .remove(KEY_API_CIPHER)
            .remove(KEY_API_IV)
            .remove(KEY_API_PLAIN)
            .apply()
    }

    private fun readKey(context: Context): String? {
        val p = prefs(context)
        val cipher = p.getString(KEY_API_CIPHER, null)
        val iv = p.getString(KEY_API_IV, null)
        if (!cipher.isNullOrEmpty() && !iv.isNullOrEmpty()) {
            val plain = runCatching { decryptWithKeystore(cipher, iv) }.getOrNull()
            if (!plain.isNullOrBlank()) return plain
        }
        return p.getString(KEY_API_PLAIN, null)?.takeIf { it.isNotBlank() }
    }

    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encryptWithKeystore(plain: String): Pair<String, String> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey())
        val bytes = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val encodedCipher = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val encodedIv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        return encodedCipher to encodedIv
    }

    private fun decryptWithKeystore(encodedCipher: String, encodedIv: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = Base64.decode(encodedIv, Base64.NO_WRAP)
        val bytes = Base64.decode(encodedCipher, Base64.NO_WRAP)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(bytes), StandardCharsets.UTF_8)
    }

    // MARK: 功能

    suspend fun testConnection(context: Context): String =
        chat(
            context = context,
            system = "你是连接测试助手。",
            user = "只回复：连接成功",
            json = false,
            maxTokens = 20,
        )

    /**
     * 一句话变成多天、多项的规划。
     * 只发送这句话和今天的日期、星期，不发送已有计划和位置。
     */
    suspend fun parsePlan(context: Context, text: String, today: LocalDate = LocalDate.now()): List<DSPlanDraft> {
        val todayKey = today.toString()
        val weekday = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[today.dayOfWeek.value - 1]
        val system = """
你把用户的一句话整理成日程。今天是 $todayKey（$weekday），一周从周一开始。
只输出 JSON 对象：{"items": [ {"date": "yyyy-MM-dd", "title": 简短标题,
  "kind": "studyTask"|"weekly"|"gym"|"wordsTask", "start": "HH:mm" 或 null, "end": "HH:mm" 或 null,
  "place": "school"|"home"|"office"|"library"|"cafe"|"gym"|"outdoor"|"any", "weight": 1到5的整数} ]}
规则：重复的安排（每天、每周一三、下周一到周五）展开成每一天一条，最多 60 条，只排今天到 60 天以内；
没说日期就是今天；学习、复习、做题 → studyTask；运动 → gym；背单词 → wordsTask 且 start/end 为 null；其他 → weekly。
学校、教室 → school；在家 → home；办公室、公司、打工 → office；校外图书馆 → library；咖啡馆 → cafe；健身房 → gym；
跑步、散步、户外 → outdoor；否则 any。只有开始时间没有时长时默认 60 分钟。用户说重要、考试相关 → weight 4～5，默认 2。
不要输出 JSON 以外的任何文字。
        """.trimIndent()
        val raw = chat(
            context = context,
            system = system,
            user = text,
            json = true,
            maxTokens = 3000,
        )
        val drafts = DSPlanDraft.parse(raw, today)
        if (drafts.isEmpty()) throw DSAIException.badResponse()
        return drafts
    }

    /**
     * 会发送：这句话、今天日期、14 天内已有项目的编号 / 日期 / 时间 / 标题（不发地点、坐标、完成情况）。
     * 结果只是预览，用户确认后由 DSAICommand.apply 执行。
     */
    suspend fun parseCommands(
        context: Context,
        text: String,
        refs: List<DSAIItemRef>,
        today: LocalDate = LocalDate.now(),
    ): List<DSAICommand> {
        val todayKey = today.toString()
        val weekday = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[today.dayOfWeek.value - 1]
        fun hm(dt: java.time.LocalDateTime?): String =
            if (dt == null) "随时" else String.format(java.util.Locale.US, "%02d:%02d", dt.hour, dt.minute)
        val list = refs.joinToString("\n") { r ->
            val endPart = if (r.end == null) "" else hm(r.end)
            "${r.ref} | ${r.date} | ${hm(r.start)}-$endPart | ${r.title}"
        }
        val system = """
你根据用户的一句话修改日程。今天是 $todayKey（$weekday），一周从周一开始。
已有项目（编号 | 日期 | 时间 | 标题）：
${if (list.isEmpty()) "（没有）" else list}
只输出 JSON 对象：{"actions": [ ... ]}，每个动作是下面之一：
{"op":"add","date":"yyyy-MM-dd","title":"…","kind":"studyTask"|"weekly"|"gym"|"wordsTask","start":"HH:mm"或null,"end":"HH:mm"或null,"place":"school"|"home"|"office"|"library"|"cafe"|"gym"|"outdoor"|"any","weight":1到5}
{"op":"delete","ref":"编号"}
{"op":"move","ref":"编号","date":"yyyy-MM-dd"}
{"op":"update","ref":"编号","title":可选,"start":"HH:mm"可选,"end":"HH:mm"可选,"place":可选,"weight":可选}
规则：删除、移动、修改只能引用上面列出的编号，找不到对应项目就不要输出；重复的安排展开成每天一条；最多 60 条；
不确定的不要猜。不要输出 JSON 以外的任何文字。
        """.trimIndent()
        val raw = chat(
            context = context,
            system = system,
            user = text,
            json = true,
            maxTokens = 3000,
        )
        val commands = DSAICommand.parse(raw, refs, today)
        if (commands.isEmpty()) throw DSAIException.badResponse()
        return commands
    }

    // MARK: 底层请求

    private suspend fun chat(
        context: Context,
        system: String,
        user: String,
        json: Boolean,
        maxTokens: Int,
    ): String = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) throw DSAIException.noKey()
        val key = readKey(context) ?: throw DSAIException.noKey()
        val modelName = model(context)

        val payload = JSONObject().apply {
            put("model", modelName)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", system))
                    put(JSONObject().put("role", "user").put("content", user))
                },
            )
            put("temperature", if (json) 0 else 0.7)
            put("max_tokens", maxTokens)
            put("stream", false)
            if (json) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $key")
        }

        try {
            conn.outputStream.use { out ->
                out.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code != 200) {
                val message = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "未知错误"
                throw DSAIException.http(code, message)
            }
            val root = runCatching { JSONObject(body) }.getOrNull() ?: throw DSAIException.badResponse()
            val content = root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
            if (content.isNullOrEmpty()) throw DSAIException.badResponse()
            content
        } catch (e: DSAIException) {
            throw e
        } catch (e: Exception) {
            throw DSAIException.network(e.localizedMessage ?: "请求失败")
        } finally {
            conn.disconnect()
        }
    }
}
