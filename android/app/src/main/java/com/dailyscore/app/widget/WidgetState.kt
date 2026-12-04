// app/src/main/java/com/dailyscore/app/widget/WidgetState.kt
// 小组件数据快照：字段与 iOS 版 Shared/WidgetSnapshot.swift 对应。
// App 内数据变化时由 WidgetUpdater 写入 Glance state；小组件只读（不做任何网络/定位副作用）。
package com.dailyscore.app.widget

import java.io.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 小组件里显示的单个计划项（对应 iOS WidgetSnapshot.Item）。时间用 epochMillis 存，避免序列化时区问题。 */
data class WidgetItem(
    val id: String,
    val title: String,
    val kind: String,          // ItemKind.raw（"classSession" 等）
    val track: String? = null, // "jt" "dk" "ip" "iw" "my"
    val startMillis: Long? = null,
    val endMillis: Long? = null,
    val done: Boolean = false,
    val skipped: Boolean = false,
) : Serializable

/**
 * 小组件完整快照（对应 iOS WidgetSnapshot）。
 * 同时作为 [WidgetStateDefinition] 持久化的数据类型（Java Serializable，只在本机 App 进程内读写）。
 */
data class WidgetState(
    val dayKey: String = "",       // yyyy-MM-dd；空串表示还没有当天计划
    val total: Int = 0,            // 当前得分
    val grade: String = "—",       // S/A/B/C/D
    val locked: Boolean = false,   // 是否已早间锁定
    val items: List<WidgetItem> = emptyList(), // 已计入、非提示类，按时间排序，随时类在最后
    val updatedAtMillis: Long = 0L,
) : Serializable {

    /** 是否有当天计划快照；没有时小组件显示「打开 App 生成今天的计划」。 */
    val hasPlan: Boolean get() = dayKey.isNotEmpty()

    /**
     * 从快照里挑出某一时刻的「现在」和「下一项」，规则与 iOS DSNowNext 完全一致：
     * 正在进行时优先显示具体任务（自习时段让位于其中的学习任务），下一项优先非自习时段。
     */
    fun nowNext(atMillis: Long): NowNext {
        val timed = items.filter { it.startMillis != null && it.endMillis != null }

        // 正在进行：start <= now < end，且未被放弃
        val running = timed.filter {
            !it.skipped && it.startMillis!! <= atMillis && atMillis < it.endMillis!!
        }
        val now = running.firstOrNull { it.kind != KIND_STUDY_SLOT && !it.done }
            ?: running.firstOrNull { !it.done }
            ?: running.firstOrNull { it.kind != KIND_STUDY_SLOT }
            ?: running.firstOrNull()

        // 下一项：开始时间晚于现在、未完成、未放弃；同一时刻自习时段排后
        val next = timed
            .filter { it.startMillis!! > atMillis && !it.done && !it.skipped }
            .sortedWith(
                compareBy<WidgetItem>(
                    { it.startMillis },
                    { if (it.kind == KIND_STUDY_SLOT) 1 else 0 },
                )
            )
            .firstOrNull()

        val anytimeLeft = items.count {
            it.startMillis == null && !it.done && !it.skipped
        }
        return NowNext(now, next, anytimeLeft)
    }

    companion object {
        const val KIND_STUDY_SLOT: String = "studySlot"

        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        /** 无时区歧义地格式化为本地 HH:mm（对应 iOS `.dateTime.hour().minute()`）。 */
        fun formatTime(millis: Long?): String {
            val value = millis ?: return ""
            return Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault())
                .toLocalTime().format(TIME_FORMAT)
        }

        /** 「还剩 N 分」；向上取整，剩 1 秒也显示 1 分，避免 00:59 显示成 0。 */
        fun remainingMinutes(endMillis: Long?, atMillis: Long): Int {
            val end = endMillis ?: return 0
            val remain = end - atMillis
            if (remain <= 0L) return 0
            return ((remain + 59_999L) / 60_000L).toInt()
        }

        /** 当前项目进度 0f..1f；时间不合法（随时任务/数据缺失）时按 0 处理。 */
        fun progress(startMillis: Long?, endMillis: Long?, atMillis: Long): Float {
            val start = startMillis ?: return 0f
            val end = endMillis ?: return 0f
            if (end <= start) return 0f
            val ratio = (atMillis - start).toFloat() / (end - start).toFloat()
            return ratio.coerceIn(0f, 1f)
        }

        /**
         * 与 iOS shortTitle 一致：网页任务标题常带「考试A｜…」等前缀和很长的说明，
         * 小组件里只留第一个中/英文冒号前的关键部分（前缀不超过 24 字符时才截断）。
         */
        fun shortTitle(title: String): String {
            val trimmed = title.replace('\n', ' ')
            val fullWidth = trimmed.indexOf('：')
            val halfWidth = trimmed.indexOf(':')
            val cut = when {
                fullWidth >= 0 -> fullWidth
                halfWidth >= 0 -> halfWidth
                else -> -1
            }
            return if (cut in 0..24) trimmed.substring(0, cut) else trimmed
        }
    }
}

/** 「现在 / 下一项 / 随时任务数」挑选结果（对应 iOS DSNowNext）。 */
data class NowNext(
    val now: WidgetItem?,
    val next: WidgetItem?,
    val anytimeLeft: Int,
)
