// app/src/main/java/com/dailyscore/app/planner/PlannerBridge.kt
// 用 Rhino 运行与网页、iOS 相同的 planner-core.js，并按与 iOS PlannerBridge.swift 相同的规则转换成 PlanItem。
package com.dailyscore.app.planner

import com.dailyscore.app.model.DayPlan
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.PlaceKind
import com.dailyscore.app.model.PlanItem
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import org.mozilla.javascript.ScriptableObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class PlannerBridge(
    private val script: String,
    private val snapshot: String,
    private val tracks: String,
    private val reviewDays: Int = 3,
    private val appTaskDone: Map<String, String> = emptyMap(),
) {
    fun dayPlan(target: LocalDate, today: LocalDate = target): DayPlan {
        val raw = run(today.toString(), target.toString())
        return convert(JSONObject(raw), target)
    }

    private fun run(todayKey: String, targetKey: String): String {
        val cx = Context.enter()
        try {
            @Suppress("DEPRECATION")
            cx.optimizationLevel = -1          // Android 上只能解释执行
            cx.languageVersion = Context.VERSION_ES6
            val scope = cx.initStandardObjects()
            cx.evaluateString(scope, script, "planner-core.js", 1, null)
            val planner = scope.get("DSPlanner", scope) as ScriptableObject
            val fn = planner.get("dayPlan", planner) as Function
            val mergedSnapshot = merging(appTaskDone, snapshot)
            val result = fn.call(cx, scope, planner,
                arrayOf(mergedSnapshot, tracks, todayKey, targetKey, """{"reviewDays":$reviewDays}"""))
            return Context.toString(result)
        } finally {
            Context.exit()
        }
    }

    companion object {
        /** 把 App 里打过勾的网页任务（taskId → 完成日期）合并进快照的 taskDone；快照里已有的不覆盖。 */
        fun merging(done: Map<String, String>, intoSnapshot: String): String {
            if (done.isEmpty()) return intoSnapshot
            val root = runCatching { JSONObject(intoSnapshot) }.getOrNull() ?: return intoSnapshot
            val taskDone = root.optJSONObject("taskDone") ?: JSONObject()
            for ((id, date) in done) {
                if (!taskDone.has(id) || taskDone.isNull(id)) {
                    taskDone.put(id, date)
                }
            }
            root.put("taskDone", taskDone)
            return root.toString()
        }
        /** 与 iOS PlannerBridge.convert 完全一致的转换规则（企划书 §4.2） */
        fun convert(out: JSONObject, day: LocalDate): DayPlan {
            fun at(hm: String?): LocalDateTime? {
                if (hm == null || hm.length != 5) return null
                return runCatching { LocalDateTime.of(day, LocalTime.parse(hm)) }.getOrNull()
            }
            val items = mutableListOf<PlanItem>()
            val done = mutableSetOf<String>()

            val classes = out.optJSONArray("classes") ?: JSONArray()
            val firstClass = (0 until classes.length()).map { classes.getJSONObject(it).optString("time") }.minOrNull()
            for (i in 0 until classes.length()) {
                val c = classes.getJSONObject(i)
                val title = c.optString("title")
                val isExam = c.optString("tag") == "red" && title.contains("考试")
                val start = at(c.optString("time"))
                items += PlanItem(
                    id = c.optString("key"), title = title,
                    kind = if (isExam) ItemKind.Exam else ItemKind.ClassSession,
                    start = start, end = at(c.optString("endTime")) ?: start?.plusMinutes(90),
                    place = PlaceKind.School, weight = if (isExam) 4.0 else 2.0,
                    estMinutes = null, track = null,
                    strongAlert = isExam || c.optString("time") == firstClass,
                )
            }

            val events = out.optJSONArray("events") ?: JSONArray()
            for (i in 0 until events.length()) {
                val e = events.getJSONObject(i)
                val title = e.optString("title")
                val base = if (e.has("original")) e.optString("original") else title
                val kind = e.optString("kind")
                val start = at(e.optString("time"))
                val end = at(e.optString("endTime"))
                val key = e.optString("key")
                fun notice() = PlanItem(key, title, ItemKind.Notice, null, null, PlaceKind.Any, 0.0, null, null, false)
                if (e.has("ruleId")) {
                    when {
                        e.optBoolean("study") && start != null && end != null ->
                            items += PlanItem(key, title, ItemKind.StudySlot, start, end,
                                if (base.contains("图书馆")) PlaceKind.School else PlaceKind.Any, 2.0, null, null, true)
                        // 每天要做、时间不固定的学习（例如「微分方程」）：随时完成的计分学习任务（与 iOS 一致）
                        e.optBoolean("study") && start == null ->
                            items += PlanItem(key, title, ItemKind.StudyTask, null, null, PlaceKind.Any, 3.0, 30, null, false)
                        base.contains("健身") ->
                            items += PlanItem(key, title, ItemKind.Gym, start, end ?: start?.plusMinutes(90),
                                PlaceKind.School, 3.0, null, null, true)
                        kind != "work" && kind != "garbage" && start != null ->
                            items += PlanItem(key, title, ItemKind.Weekly, start, end ?: start.plusMinutes(60),
                                PlaceKind.Any, 3.0, null, null, false)
                        else -> items += notice()
                    }
                } else if (title.startsWith("【检查】") || title.startsWith("【复盘】")) {
                    items += PlanItem(key, title, ItemKind.Weekly, null, null, PlaceKind.Any, 3.0, null, null, false)
                } else {
                    items += notice()
                }
            }

            val tasks = out.optJSONArray("tasks") ?: JSONArray()
            for (i in 0 until tasks.length()) {
                val t = tasks.getJSONObject(i)
                val key = t.optString("key")
                if (t.optBoolean("done")) done += key
                val est = t.optInt("est", 30)
                val start = if (t.optBoolean("anytime")) null else at(t.optString("time"))
                val slot = t.optString("slotTitle", "")
                items += PlanItem(
                    id = key, title = t.optString("title"),
                    kind = if (t.optString("track") == "iw") ItemKind.WordsTask else ItemKind.StudyTask,
                    start = start, end = if (start == null) null else (at(t.optString("endTime")) ?: start.plusMinutes(est.toLong())),
                    place = if (start != null && slot.contains("图书馆")) PlaceKind.School else PlaceKind.Any,
                    weight = t.optDouble("weight", 3.0), estMinutes = est,
                    track = t.optString("track"), strongAlert = false,
                )
            }
            items.sortWith(compareBy<PlanItem>({ it.start ?: LocalDateTime.MAX }, { it.id }))
            return DayPlan(items, done)
        }
    }
}
