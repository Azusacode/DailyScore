// app/src/main/java/com/dailyscore/app/ai/DSAICommand.kt
// AI 一句话操作：不只添加，还能删除、移动、修改已有项目。
// 对应 iOS Services/DSAICommand.swift。
package com.dailyscore.app.ai

import com.dailyscore.app.data.DSItemDraft
import com.dailyscore.app.data.DSTime
import com.dailyscore.app.data.DayPlanning
import com.dailyscore.app.data.DayRecordEntity
import com.dailyscore.app.data.DayRepository
import com.dailyscore.app.data.EditingRules
import com.dailyscore.app.data.PlannedItemEntity
import com.dailyscore.app.data.Tutorial
import com.dailyscore.app.data.endAt
import com.dailyscore.app.data.kind
import com.dailyscore.app.data.place
import com.dailyscore.app.data.startAt
import com.dailyscore.app.data.status
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.PlaceKind
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

data class DSAIItemRef(
    val ref: String,
    val date: LocalDate,
    val itemId: String,
    val title: String,
    val start: LocalDateTime?,
    val end: LocalDateTime?,
    val kind: ItemKind,
)

data class DSAICommand(
    val id: String = UUID.randomUUID().toString(),
    val op: Op,
    val draft: DSItemDraft? = null,
    val date: LocalDate? = null,
    val target: DSAIItemRef? = null,
    val patch: Patch = Patch(),
    val selected: Boolean = true,
) {
    enum class Op(val raw: String, val groupTitle: String) {
        Add("add", "添加"),
        Delete("delete", "删除"),
        Move("move", "移动"),
        Update("update", "修改");

        companion object {
            fun of(raw: String?): Op? = entries.firstOrNull { it.raw == raw }
        }
    }

    data class Patch(
        val title: String? = null,
        val start: LocalDateTime? = null,
        val end: LocalDateTime? = null,
        val place: PlaceKind? = null,
        val weight: Double? = null,
    )

    val summary: String
        get() {
            fun md(d: LocalDate?): String = if (d == null) "" else "${d.monthValue}/${d.dayOfMonth}"
            return when (op) {
                Op.Add -> "添加 ${md(date)} ${draft?.title.orEmpty()}"
                Op.Delete -> "删除 ${md(target?.date)} ${target?.title.orEmpty()}"
                Op.Move -> "把 ${md(target?.date)} 的「${target?.title.orEmpty()}」移到 ${md(date)}"
                Op.Update -> "修改 ${md(target?.date)} 的「${target?.title.orEmpty()}」"
            }
        }

    companion object {
        /**
         * 解析 AI 返回的 {"actions":[...]}。
         * 引用不存在的编号、过去的日期、超出 60 天的都丢掉。
         */
        fun parse(raw: String, refs: List<DSAIItemRef>, today: LocalDate): List<DSAICommand> {
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
            val actions = root.optJSONArray("actions") ?: return emptyList()
            val last = today.plusDays(DSPlanDraft.MAX_DAYS_AHEAD.toLong())
            val byRef = refs.associateBy { it.ref }

            fun parseDate(text: String?): LocalDate? {
                if (text.isNullOrBlank()) return null
                val parts = text.trim().split("-")
                if (parts.size != 3) return null
                val y = parts[0].toIntOrNull() ?: return null
                val m = parts[1].toIntOrNull() ?: return null
                val d = parts[2].toIntOrNull() ?: return null
                val parsed = runCatching { LocalDate.of(y, m, d) }.getOrNull() ?: return null
                return if (!parsed.isBefore(today) && !parsed.isAfter(last)) parsed else null
            }

            fun parseTime(text: String?, day: LocalDate): LocalDateTime? {
                if (text.isNullOrBlank()) return null
                val parts = text.trim().split(":")
                if (parts.size != 2) return null
                val h = parts[0].toIntOrNull() ?: return null
                val m = parts[1].toIntOrNull() ?: return null
                if (h !in 0..23 || m !in 0..59) return null
                return LocalDateTime.of(day, LocalTime.of(h, m))
            }

            val result = ArrayList<DSAICommand>()
            val limit = minOf(actions.length(), DSPlanDraft.MAX_ITEMS)
            for (i in 0 until limit) {
                val a = actions.optJSONObject(i) ?: continue
                val op = Op.of(if (a.isNull("op")) null else a.optString("op", "")) ?: continue
                when (op) {
                    Op.Add -> {
                        val one = JSONObject().put("items", JSONArray().put(a)).toString()
                        val draft = DSPlanDraft.parse(one, today).firstOrNull() ?: continue
                        result += DSAICommand(op = Op.Add, draft = draft.draft, date = draft.date)
                    }

                    Op.Delete -> {
                        val ref = if (a.isNull("ref")) "" else a.optString("ref", "")
                        val target = byRef[ref] ?: continue
                        result += DSAICommand(op = Op.Delete, target = target)
                    }

                    Op.Move -> {
                        val ref = if (a.isNull("ref")) "" else a.optString("ref", "")
                        val target = byRef[ref] ?: continue
                        val date = parseDate(if (a.isNull("date")) null else a.optString("date", "")) ?: continue
                        if (date == target.date) continue
                        result += DSAICommand(op = Op.Move, date = date, target = target)
                    }

                    Op.Update -> {
                        val ref = if (a.isNull("ref")) "" else a.optString("ref", "")
                        val target = byRef[ref] ?: continue
                        val rawTitle = if (a.isNull("title")) "" else a.optString("title", "").trim()
                        val patchTitle = rawTitle.takeIf { it.isNotEmpty() }?.take(40)

                        val startStr = if (a.isNull("start")) null else a.optString("start", "")
                        val endStr = if (a.isNull("end")) null else a.optString("end", "")
                        val parsedStart = parseTime(startStr, target.date)
                        val patchStart: LocalDateTime?
                        val patchEnd: LocalDateTime?
                        if (parsedStart != null) {
                            val origLength = if (target.start != null && target.end != null) {
                                Duration.between(target.start, target.end).seconds
                            } else {
                                0L
                            }
                            patchStart = parsedStart
                            patchEnd = parseTime(endStr, target.date)
                                ?: parsedStart.plusSeconds(if (origLength > 0L) origLength else 3600L)
                        } else {
                            patchStart = null
                            patchEnd = null
                        }

                        val placeStr = if (a.isNull("place")) null else a.optString("place", "")
                        val patchPlace = placeStr?.let { rawPlace ->
                            PlaceKind.entries.firstOrNull { it.raw == rawPlace }
                        }

                        val patchWeight = if (a.isNull("weight")) {
                            null
                        } else {
                            val w = a.optDouble("weight", Double.NaN)
                            if (w.isNaN()) null else EditingRules.clampWeight(w)
                        }

                        val patch = Patch(
                            title = patchTitle,
                            start = patchStart,
                            end = patchEnd,
                            place = patchPlace,
                            weight = patchWeight,
                        )
                        if (patch == Patch()) continue
                        result += DSAICommand(op = Op.Update, target = target, patch = patch)
                    }
                }
            }
            return result
        }

        /** 今天起 `days` 天内已生成、未完成、非提示、非导引的项目，编号 a1、a2…。 */
        suspend fun collectItemRefs(
            repo: DayRepository,
            today: LocalDate = LocalDate.now(),
            days: Int = 14,
        ): List<DSAIItemRef> {
            val end = today.plusDays(days.toLong() - 1)
            val records = repo.daysBetween(today, end)
            val refs = ArrayList<DSAIItemRef>()
            for (record in records) {
                val dayDate = DSTime.parseDate(record.date)
                for (item in repo.orderedItems(record)) {
                    if (item.kind == ItemKind.Notice || Tutorial.isTutorial(item) || item.status == ItemStatus.Done || !item.included) {
                        continue
                    }
                    refs += DSAIItemRef(
                        ref = "a${refs.size + 1}",
                        date = dayDate,
                        itemId = item.itemId,
                        title = item.title,
                        start = item.startAt(),
                        end = item.endAt(),
                        kind = item.kind,
                    )
                }
            }
            return refs
        }

        /** 执行选中的操作。返回成功条数和失败原因（逐条，不中断）。 */
        suspend fun apply(
            repo: DayRepository,
            commands: List<DSAICommand>,
            today: LocalDate = LocalDate.now(),
            now: LocalDateTime = LocalDateTime.now(),
        ): Pair<Int, List<String>> {
            var done = 0
            val failures = ArrayList<String>()

            suspend fun find(ref: DSAIItemRef): Pair<DayRecordEntity, PlannedItemEntity>? {
                val record = repo.fetchDay(ref.date) ?: return null
                val item = repo.orderedItems(record).firstOrNull { it.itemId == ref.itemId } ?: return null
                return record to item
            }

            for (command in commands) {
                if (!command.selected) continue
                try {
                    when (command.op) {
                        Op.Add -> {
                            val date = command.date
                            val draft = command.draft
                            val record = if (date != null && draft != null) {
                                DayPlanning.dayForPlanning(repo, date, today)
                            } else {
                                null
                            }
                            if (record == null || draft == null) {
                                failures += "${command.summary}：超出可规划的范围"
                                continue
                            }
                            repo.addItem(record, draft)
                        }

                        Op.Delete -> {
                            val target = command.target
                            val found = target?.let { find(it) }
                            if (found == null) {
                                failures += "${command.summary}：找不到这一项"
                                continue
                            }
                            repo.deleteItem(found.first, found.second)
                        }

                        Op.Move -> {
                            val target = command.target
                            val date = command.date
                            val found = target?.let { find(it) }
                            if (found == null || date == null) {
                                failures += "${command.summary}：找不到这一项"
                                continue
                            }
                            val copied = DayPlanning.copyItem(repo, found.first, found.second, listOf(date), today)
                            if (copied <= 0) {
                                failures += "${command.summary}：那天不能添加（超出范围或已有同名项目）"
                                continue
                            }
                            repo.deleteItem(found.first, found.second)
                        }

                        Op.Update -> {
                            val target = command.target
                            val found = target?.let { find(it) }
                            if (found == null) {
                                failures += "${command.summary}：找不到这一项"
                                continue
                            }
                            val (record, item) = found
                            val p = command.patch
                            val draft = DSItemDraft(
                                title = p.title ?: item.title,
                                kind = item.kind,
                                start = p.start ?: item.startAt(),
                                end = p.end ?: item.endAt(),
                                place = p.place ?: item.place,
                                weight = p.weight ?: item.weight,
                                estMinutes = item.estMinutes,
                            )
                            repo.updateItem(record, item, draft, now)
                        }
                    }
                    done += 1
                } catch (e: Exception) {
                    failures += "${command.summary}：${e.message ?: "执行失败"}"
                }
            }
            return done to failures
        }
    }
}
