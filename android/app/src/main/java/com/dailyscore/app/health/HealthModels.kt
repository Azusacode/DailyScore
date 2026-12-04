// app/src/main/java/com/dailyscore/app/health/HealthModels.kt
// 健康数据模型：与 iOS HealthService.swift 的 DSHealthDay / DSHealthDay.Workout 一一对应。
// 纯数据，不依赖 Android / Health Connect SDK，便于 JVM 单元测试。
package com.dailyscore.app.health

import com.dailyscore.app.scoring.SleepScoring
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 一天的健康概览。缺失的项为 null（与 iOS `DSHealthDay` 相同）。 */
data class DSHealthDay(
    val date: LocalDate,                 // 当天 00:00
    val sleepStart: LocalDateTime? = null,   // 入睡
    val sleepEnd: LocalDateTime? = null,     // 醒来
    val asleepMinutes: Int? = null,      // 实际睡着的分钟（不含清醒）
    val deepMinutes: Int? = null,
    val remMinutes: Int? = null,
    val awakeMinutes: Int? = null,
    val steps: Int? = null,
    val activeKcal: Int? = null,
    val exerciseMinutes: Int? = null,
    val restingHeartRate: Int? = null,
    val hrvMs: Int? = null,              // 心率变异性（Health Connect 为 RMSSD，iOS 为 SDNN，语义相近但算法不同）
    val workouts: List<DSWorkout> = emptyList(),
) {
    /** 有睡眠数据（能算出实际睡着的时长）。 */
    val hasSleep: Boolean get() = asleepMinutes != null

    /** 除日期外一个字段都没有（权限被拒 / 当天没有任何健康数据）。 */
    val isEmpty: Boolean
        get() = sleepStart == null && steps == null && activeKcal == null &&
            exerciseMinutes == null && restingHeartRate == null && hrvMs == null && workouts.isEmpty()
}

/** 一条体能训练记录（用于「健身」自动核验）。 */
data class DSWorkout(
    val type: String,                    // 中文名，如「力量训练」
    val start: LocalDateTime,
    val end: LocalDateTime,
    val kcal: Double? = null,
) {
    val durationMinutes: Int get() = maxOf(0, Duration.between(start, end).toMinutes().toInt())
}

/**
 * Health Connect 的睡眠阶段片段。
 * `stage` 取 `SleepSessionRecord.STAGE_TYPE_*`；没有阶段数据的会话由仓库层整段按 SLEEPING 处理。
 */
data class DSSleepStageSlice(
    val start: Instant,
    val end: Instant,
    val stage: Int,
) {
    val minutes: Int get() = maxOf(0L, Duration.between(start, end).toMinutes()).toInt()
}

/** 「某一天的主睡眠」：前一天晚上到当天早上的那一觉。 */
data class DSSleepSummary(
    val start: LocalDateTime? = null,
    val end: LocalDateTime? = null,
    val asleepMinutes: Int? = null,
    val deepMinutes: Int? = null,
    val remMinutes: Int? = null,
    val awakeMinutes: Int? = null,
) {
    companion object {
        val EMPTY = DSSleepSummary()
    }
}

/**
 * 作息评分（满分 10）：入睡时间 5 分 + 睡眠时长 5 分。
 * 阈值与 iOS `ScoringRules` 完全一致；直接复用 [SleepScoring]（总分里的作息分同源，保证卡片与总分一致）。
 */
object HealthScoring {
    /** 「当天 00:00 之后多少分钟」≤ 阈值，对应 iOS 的 bedtimeTiers。 */
    val bedtimeTiers: List<SleepScoring.Tier> = SleepScoring.bedtimeTiers

    /** 睡着的分钟 ≥ 阈值，对应 iOS 的 durationTiers。 */
    val durationTiers: List<SleepScoring.Tier> = SleepScoring.durationTiers

    const val MAX = 10.0

    /** 作息分：`dayStart` 为当天 00:00；`minutes` 为实际睡着的分钟。 */
    fun points(dayStart: LocalDateTime, sleepStart: LocalDateTime?, minutes: Int?): Double =
        SleepScoring.points(dayStart, sleepStart, minutes)
}

/** 卡片与弹窗共用的中文格式化工具（时间一律 24 小时制）。 */
internal object HealthFormat {
    private val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun time(value: LocalDateTime): String = value.format(HHMM)

    /** 「7 小时 29 分」/「7 小时」。 */
    fun duration(minutes: Int): String {
        val safe = maxOf(0, minutes)
        val hours = safe / 60
        val rest = safe % 60
        return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分"
    }

    /** 作息分显示：整数不带小数点，否则保留 1 位。 */
    fun points(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else String.format(Locale.US, "%.1f", value)
}
