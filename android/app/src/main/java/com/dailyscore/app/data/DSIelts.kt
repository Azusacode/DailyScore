// app/src/main/java/com/dailyscore/app/data/DSIelts.kt
// 英语单词进度：总共多少天、今天第几天、还剩几天。
// 对应 iOS Services/DSIelts.swift。
package com.dailyscore.app.data

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.ceil

data class DSIeltsProgress(
    val totalWords: Int,
    val dailyWords: Int,
    /** 已经背完的天数（第 1～doneDays 天）。 */
    val doneDays: Int,
) {
    val totalDays: Int
        get() = if (dailyWords > 0) ceil(totalWords.toDouble() / dailyWords.toDouble()).toInt() else 0

    /** 今天要背第几天（全部背完时等于 totalDays）。 */
    val currentDay: Int
        get() = minOf(doneDays + 1, maxOf(totalDays, 1))

    /** 还剩几天（含今天）。 */
    val remainingDays: Int
        get() = maxOf(totalDays - doneDays, 0)

    val learnedWords: Int
        get() = minOf(doneDays * dailyWords, totalWords)

    val finished: Boolean
        get() = totalDays > 0 && doneDays >= totalDays

    val fraction: Double
        get() = if (totalDays > 0) doneDays.toDouble() / totalDays.toDouble() else 0.0
}

object DSIeltsWords {
    const val DONE_THROUGH_KEY = "ds.ielts.doneThrough"
    private const val PREFS_NAME = "ds_prefs"

    fun plan(tracksJson: String): Pair<Int, Int> {
        val root = runCatching { JSONObject(tracksJson) }.getOrNull() ?: return 0 to 0
        val ielts = root.optJSONObject("ielts") ?: return 0 to 0
        return ielts.optInt("words", 0) to ielts.optInt("daily", 0)
    }

    fun dayNumber(taskId: String): Int? {
        if (!taskId.startsWith("iw:")) return null
        return taskId.removePrefix("iw:").toIntOrNull()
    }

    fun progress(
        tracksJson: String,
        snapshotJson: String,
        appTaskDone: Map<String, String>,
        manualDoneThrough: Int,
    ): DSIeltsProgress {
        val (words, daily) = plan(tracksJson)
        val done = HashSet<Int>()

        val snapshotRoot = runCatching { JSONObject(snapshotJson) }.getOrNull()
        val taskDoneObj = snapshotRoot?.optJSONObject("taskDone")
        if (taskDoneObj != null) {
            val keys = taskDoneObj.keys()
            while (keys.hasNext()) {
                dayNumber(keys.next())?.let { done.add(it) }
            }
        }
        for (key in appTaskDone.keys) {
            dayNumber(key)?.let { done.add(it) }
        }
        if (manualDoneThrough > 0) {
            for (i in 1..manualDoneThrough) done.add(i)
        }

        var n = 0
        while (done.contains(n + 1)) n += 1
        return DSIeltsProgress(totalWords = words, dailyWords = daily, doneDays = n)
    }

    /** 手动设定转成排程用的完成记录（iw:1…iw:n → 昨天完成）。 */
    fun manualTaskDone(doneThrough: Int, today: LocalDate = LocalDate.now()): Map<String, String> {
        if (doneThrough <= 0) return emptyMap()
        val yesterdayKey = DSTime.dateKey(today.minusDays(1))
        return (1..doneThrough).associate { "iw:$it" to yesterdayKey }
    }

    fun readDoneThrough(context: Context): Int =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(DONE_THROUGH_KEY, 0)

    fun writeDoneThrough(context: Context, doneThrough: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(DONE_THROUGH_KEY, maxOf(doneThrough, 0))
            .apply()
    }

    suspend fun loadProgress(context: Context, repo: DayRepository): DSIeltsProgress? {
        val tracks = repo.currentTracksJson()
        val (_, daily) = plan(tracks)
        if (daily <= 0) return null
        val snapshot = repo.currentSnapshotJson()
        val appDone = repo.appTaskDone()
        val manual = readDoneThrough(context)
        return progress(tracks, snapshot, appDone, manual)
    }

    suspend fun setCurrentDay(
        context: Context,
        repo: DayRepository,
        day: Int,
        today: LocalDate = LocalDate.now(),
    ) {
        writeDoneThrough(context, maxOf(day - 1, 0))
        DayPlanning.regenerateUpcoming(repo, today)
    }
}
