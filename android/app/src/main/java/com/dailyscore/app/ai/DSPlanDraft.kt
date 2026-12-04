// app/src/main/java/com/dailyscore/app/ai/DSPlanDraft.kt
// AI「一句话规划」的结果：某一天的一个项目草稿。解析是纯函数，方便 JVM 测试。
// 对应 iOS Services/DSPlanDraft.swift。
package com.dailyscore.app.ai

import com.dailyscore.app.data.DSItemDraft
import com.dailyscore.app.data.EditingRules
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

data class DSPlanDraft(
    val id: String = UUID.randomUUID().toString(),
    val date: LocalDate,
    val draft: DSItemDraft,
    val selected: Boolean = true,
) {
    companion object {
        const val MAX_ITEMS = 60
        const val MAX_DAYS_AHEAD = 60

        /**
         * 解析 AI 返回的 JSON。过去的日期、超过 60 天的、标题为空的都丢掉；
         * 字段不合法时用安全的默认值。
         */
        fun parse(raw: String, today: LocalDate): List<DSPlanDraft> {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
            val items = root.optJSONArray("items") ?: return emptyList()
            val last = today.plusDays(MAX_DAYS_AHEAD.toLong())
            val result = ArrayList<DSPlanDraft>()
            val limit = minOf(items.length(), MAX_ITEMS)

            for (i in 0 until limit) {
                val obj = items.optJSONObject(i) ?: continue
                val title = obj.optString("title", "").trim()
                if (title.isEmpty()) continue

                val dateStr = if (obj.isNull("date")) "" else obj.optString("date", "")
                val day = parseDate(dateStr) ?: today
                if (day.isBefore(today) || day.isAfter(last)) continue

                var kind = ItemKind.of(if (obj.isNull("kind")) null else obj.optString("kind", ""))
                if (!DSItemDraft.allowedKinds.contains(kind)) {
                    kind = ItemKind.Weekly
                }

                var begin = parseTime(day, if (obj.isNull("start")) null else obj.optString("start", ""))
                var end = parseTime(day, if (obj.isNull("end")) null else obj.optString("end", ""))
                if (kind == ItemKind.WordsTask) {
                    begin = null
                    end = null
                }
                if (begin != null && (end == null || !end.isAfter(begin))) {
                    end = begin.plusHours(1)
                }
                if (begin == null) {
                    end = null
                }

                val rawWeight = if (obj.isNull("weight")) Double.NaN else obj.optDouble("weight", 2.0)
                val weight = if (rawWeight.isNaN()) 2.0 else EditingRules.clampWeight(rawWeight)
                val place = PlaceKind.of(if (obj.isNull("place")) null else obj.optString("place", ""))

                result += DSPlanDraft(
                    date = day,
                    draft = DSItemDraft(
                        title = title.take(40),
                        kind = kind,
                        start = begin,
                        end = end,
                        place = place,
                        weight = weight,
                        estMinutes = null,
                    ),
                )
            }

            return result.sortedWith(
                compareBy<DSPlanDraft> { it.date }
                    .thenBy { it.draft.start ?: LocalDateTime.MAX },
            )
        }

        private fun parseDate(text: String): LocalDate? {
            if (text.isBlank()) return null
            val parts = text.trim().split("-")
            if (parts.size != 3) return null
            val y = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val d = parts[2].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(y, m, d) }.getOrNull()
        }

        private fun parseTime(day: LocalDate, text: String?): LocalDateTime? {
            if (text.isNullOrBlank()) return null
            val parts = text.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return LocalDateTime.of(day, LocalTime.of(h, m))
        }
    }
}
