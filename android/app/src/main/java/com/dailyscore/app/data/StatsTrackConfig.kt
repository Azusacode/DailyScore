// app/src/main/java/com/dailyscore/app/data/StatsTrackConfig.kt
// 统计页「学习任务完成率」的自定义分类与过滤配置（纯函数 + SharedPreferences JSON 持久化）。
package com.dailyscore.app.data

import android.content.Context
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class CustomTrackRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val keywords: List<String>,
    val colorHex: Long,
)

data class TrackDisplayConfig(
    val enabledBuiltIn: Set<String>,
    val customRules: List<CustomTrackRule> = emptyList(),
)

data class TrackStatEntry(
    val id: String,
    val title: String,
    val colorHex: Long?,
    val done: Int,
    val total: Int,
) {
    val rate: Double get() = if (total <= 0) 0.0 else done.toDouble() / total
}

object StatsTrackConfig {
    private const val PREFS_NAME = "ds_prefs"
    private const val KEY_CONFIG = "ds.stats.tracks"

    val colorPresets: List<Pair<String, Long>> = listOf(
        "蓝" to 0xFF3B82F6L,
        "绿" to 0xFF30A46CL,
        "橙" to 0xFFF59E0BL,
        "紫" to 0xFF8B5CF6L,
        "红" to 0xFFE5484DL,
    )

    /** 从 tracks.json 解析存在的学习线，再加上「my（自建学习）」。 */
    fun availableBuiltInTracks(tracksJson: String): List<Pair<String, String>> {
        val result = ArrayList<Pair<String, String>>()
        val root = runCatching { JSONObject(tracksJson) }.getOrNull()
        val arr = root?.optJSONArray("tracks")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val name = obj.optString("name").trim()
                if (id.isNotEmpty()) {
                    result += id to shortBuiltInTitle(id, name)
                }
            }
        }
        if (result.none { it.first == "my" }) {
            result += "my" to "自建学习"
        }
        return result
    }

    private fun shortBuiltInTitle(id: String, rawName: String): String = when (id) {
        "jt" -> "基础/通识"
        "dk" -> "电验三"
        "ip" -> "英语练习"
        "iw" -> "英语单词"
        "my" -> "自建学习"
        else -> rawName.ifEmpty { id }
    }

    fun serialize(config: TrackDisplayConfig): String {
        val root = JSONObject()
        root.put("enabled", JSONArray(config.enabledBuiltIn.toList()))
        val customArr = JSONArray()
        for (rule in config.customRules) {
            customArr.put(
                JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("keywords", JSONArray(rule.keywords))
                    put("colorHex", rule.colorHex)
                },
            )
        }
        root.put("custom", customArr)
        return root.toString()
    }

    fun parse(raw: String?, defaultBuiltIn: Set<String>): TrackDisplayConfig {
        if (raw.isNullOrBlank()) return TrackDisplayConfig(enabledBuiltIn = defaultBuiltIn)
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return TrackDisplayConfig(enabledBuiltIn = defaultBuiltIn)
        val enabledArr = root.optJSONArray("enabled")
        val enabled = if (enabledArr != null) {
            buildSet {
                for (i in 0 until enabledArr.length()) {
                    val s = enabledArr.optString(i)
                    if (s.isNotEmpty()) add(s)
                }
            }
        } else {
            defaultBuiltIn
        }
        val customArr = root.optJSONArray("custom")
        val custom = buildList {
            if (customArr != null) {
                for (i in 0 until customArr.length()) {
                    val obj = customArr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    if (name.isEmpty()) continue
                    val kwArr = obj.optJSONArray("keywords")
                    val keywords = buildList {
                        if (kwArr != null) {
                            for (j in 0 until kwArr.length()) {
                                val kw = kwArr.optString(j).trim()
                                if (kw.isNotEmpty()) add(kw)
                            }
                        }
                    }
                    if (keywords.isEmpty()) continue
                    add(
                        CustomTrackRule(
                            id = obj.optString("id").ifEmpty { UUID.randomUUID().toString() },
                            name = name,
                            keywords = keywords,
                            colorHex = obj.optLong("colorHex", colorPresets.first().second),
                        ),
                    )
                }
            }
        }
        return TrackDisplayConfig(enabledBuiltIn = enabled, customRules = custom)
    }

    fun load(context: Context, defaultBuiltIn: Set<String>): TrackDisplayConfig {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CONFIG, null)
        return parse(raw, defaultBuiltIn)
    }

    fun save(context: Context, config: TrackDisplayConfig) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CONFIG, serialize(config))
            .apply()
    }

    /**
     * 计算学习任务完成率：只统计范围内（已由调用方按今天为止过滤）的计分且计入项目。
     * 没有项目时 total = 0（界面显示「—」）。
     */
    fun computeStats(
        items: List<PlannedItemEntity>,
        availableBuiltIn: List<Pair<String, String>>,
        config: TrackDisplayConfig,
    ): List<TrackStatEntry> {
        val scored = items.filter { it.isScored && it.included }
        val result = ArrayList<TrackStatEntry>()

        for ((id, title) in availableBuiltIn) {
            if (id !in config.enabledBuiltIn) continue
            val matched = scored.filter { item ->
                val isTrackItem = item.kind == ItemKind.StudyTask ||
                    (item.kind == ItemKind.WordsTask && item.track != null)
                isTrackItem && (item.track ?: "my") == id
            }
            val done = matched.count { it.status == ItemStatus.Done }
            result += TrackStatEntry(
                id = id,
                title = title,
                colorHex = null,
                done = done,
                total = matched.size,
            )
        }

        for (rule in config.customRules) {
            val matched = scored.filter { item ->
                rule.keywords.any { kw -> item.title.contains(kw, ignoreCase = true) }
            }
            val done = matched.count { it.status == ItemStatus.Done }
            result += TrackStatEntry(
                id = rule.id,
                title = rule.name,
                colorHex = rule.colorHex,
                done = done,
                total = matched.size,
            )
        }
        return result
    }
}
