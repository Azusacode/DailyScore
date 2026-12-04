// app/src/main/java/com/dailyscore/app/data/DSMonthMarks.kt
// 月视图的底色标记：某一天是假日、有课、有考试、要打工。只读网页快照（不跑排程脚本）。
// 对应 iOS Services/DSMonthMarks.swift。
package com.dailyscore.app.data

import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

data class DSDayMark(
    val holiday: Boolean = false,
    val classes: Boolean = false,
    val exam: Boolean = false,
    val work: Boolean = false,
    val titles: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = !holiday && !classes && !exam && !work
}

object DSMonthMarks {
    /** 一个月里每一天的标记；只返回有标记的天。 */
    fun marks(month: YearMonth, snapshotJson: String): Map<LocalDate, DSDayMark> {
        val root = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return emptyMap()
        val parsed = parseSnapshot(root)
        val result = LinkedHashMap<LocalDate, DSDayMark>()
        for (dayOfMonth in 1..month.lengthOfMonth()) {
            val date = month.atDay(dayOfMonth)
            val mark = mark(date, parsed)
            if (!mark.isEmpty) result[date] = mark
        }
        return result
    }

    /** 某一天的标记（纯函数，可用于单天或测试）。 */
    fun mark(date: LocalDate, snapshotJson: String): DSDayMark {
        val root = runCatching { JSONObject(snapshotJson) }.getOrNull() ?: return DSDayMark()
        return mark(date, parseSnapshot(root))
    }

    internal data class EventEntry(
        val date: String,
        val end: String,
        val kind: String,
        val title: String,
    )

    internal data class RowEntry(
        val cells: List<String>,
        val tags: List<String>,
    )

    internal data class RuleEntry(
        val kind: String,
        val freq: String,
        val days: Set<Int>,
        val from: String,
        val until: String,
        val skip: Set<String>,
    )

    internal data class SnapshotData(
        val events: List<EventEntry>,
        val weeks: Map<String, List<RowEntry>>,
        val rules: List<RuleEntry>,
    )

    internal fun parseSnapshot(root: JSONObject): SnapshotData {
        val eventsArr = root.optJSONArray("events")
        val events = buildList {
            if (eventsArr != null) {
                for (i in 0 until eventsArr.length()) {
                    val e = eventsArr.optJSONObject(i) ?: continue
                    add(
                        EventEntry(
                            date = e.optString("date"),
                            end = e.optString("end"),
                            kind = e.optString("kind"),
                            title = e.optString("title"),
                        ),
                    )
                }
            }
        }

        val weeksObj = root.optJSONObject("weeks")
        val weeks = LinkedHashMap<String, List<RowEntry>>()
        if (weeksObj != null) {
            val keys = weeksObj.keys()
            while (keys.hasNext()) {
                val weekKey = keys.next()
                val weekObj = weeksObj.optJSONObject(weekKey) ?: continue
                val rowsArr = weekObj.optJSONArray("rows") ?: continue
                val rows = buildList {
                    for (i in 0 until rowsArr.length()) {
                        val r = rowsArr.optJSONObject(i) ?: continue
                        val cellsArr = r.optJSONArray("cells")
                        val tagsArr = r.optJSONArray("tags")
                        val cells = buildList {
                            if (cellsArr != null) {
                                for (j in 0 until cellsArr.length()) {
                                    add(cellsArr.optString(j))
                                }
                            }
                        }
                        val tags = buildList {
                            if (tagsArr != null) {
                                for (j in 0 until tagsArr.length()) {
                                    add(tagsArr.optString(j))
                                }
                            }
                        }
                        add(RowEntry(cells = cells, tags = tags))
                    }
                }
                weeks[weekKey] = rows
            }
        }

        val rulesArr = root.optJSONArray("rules")
        val rules = buildList {
            if (rulesArr != null) {
                for (i in 0 until rulesArr.length()) {
                    val r = rulesArr.optJSONObject(i) ?: continue
                    val daysArr = r.optJSONArray("days")
                    val days = buildSet {
                        if (daysArr != null) {
                            for (j in 0 until daysArr.length()) {
                                add(daysArr.optInt(j))
                            }
                        }
                    }
                    val skipArr = r.optJSONArray("skip")
                    val skip = buildSet {
                        if (skipArr != null) {
                            for (j in 0 until skipArr.length()) {
                                add(skipArr.optString(j))
                            }
                        }
                    }
                    add(
                        RuleEntry(
                            kind = r.optString("kind"),
                            freq = r.optString("freq"),
                            days = days,
                            from = r.optString("from"),
                            until = r.optString("until"),
                            skip = skip,
                        ),
                    )
                }
            }
        }
        return SnapshotData(events = events, weeks = weeks, rules = rules)
    }

    internal fun mark(date: LocalDate, data: SnapshotData): DSDayMark {
        val key = DSTime.dateKey(date)
        var holiday = false
        var classes = false
        var exam = false
        var work = false
        val titles = mutableListOf<String>()

        // 事件：假日、考试（含 end 区间）
        for (event in data.events) {
            val end = event.end.ifEmpty { event.date }
            if (event.date.isEmpty() || key < event.date || key > end) continue
            if (event.kind == "holiday") {
                holiday = true
                if (event.title.isNotEmpty()) titles += event.title
            }
            if (event.kind == "exam" && !event.title.contains("準備")) {
                exam = true
                if (event.title.isNotEmpty()) titles += event.title
            }
        }

        // 课表：周一 = 0 … 周日 = 6
        val weekday = date.dayOfWeek.value - 1
        val mondayKey = DSTime.dateKey(date.minusDays(weekday.toLong()))
        val weekRows = data.weeks[mondayKey]
        if (weekRows != null) {
            for (row in weekRows) {
                if (weekday >= row.cells.size) continue
                val text = row.cells[weekday].trim()
                if (text.isEmpty()) continue
                val tag = if (weekday < row.tags.size) row.tags[weekday] else ""
                if (tag == "red" && text.contains("考试")) {
                    exam = true
                } else {
                    classes = true
                }
            }
        }

        // 打工：kind == work
        for (rule in data.rules) {
            if (rule.kind != "work") continue
            if (rule.from.isNotEmpty() && key < rule.from) continue
            if (rule.until.isNotEmpty() && key > rule.until) continue
            if (rule.skip.contains(key)) continue
            if (rule.freq == "weekly" && rule.days.contains(weekday)) work = true
            if (rule.freq == "daily") work = true
        }

        return DSDayMark(
            holiday = holiday,
            classes = classes,
            exam = exam,
            work = work,
            titles = titles,
        )
    }
}
