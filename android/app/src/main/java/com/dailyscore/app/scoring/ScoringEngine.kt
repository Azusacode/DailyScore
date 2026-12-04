// app/src/main/java/com/dailyscore/app/scoring/ScoringEngine.kt
// 与 iOS ScoringEngine.swift 逐条对应：早间分 + 作息分 + 任务分 − 屏幕惩罚，满分 100。
package com.dailyscore.app.scoring

import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemScore
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.ScoringDayInput
import com.dailyscore.app.model.ScoringItemInput
import com.dailyscore.app.model.ScoringRules
import com.dailyscore.app.model.DSSleepGoal
import com.dailyscore.app.model.DayScore
import com.dailyscore.app.model.SleepTier
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

object ScoringEngine {
    /**
     * 计算一天的得分。`breakdown` 与 `day.items` 顺序一一对应。
     * 作息数据不在 Contracts 里（Contracts.kt 不允许改），通过参数带入并计入总分。
     */
    fun score(
        day: ScoringDayInput,
        rules: ScoringRules = AppRules.default,
        sleepStart: LocalDateTime? = null,
        asleepMinutes: Int? = null,
    ): DayScore {
        val dayStart = day.date.atStartOfDay()
        val nightCutoff = LocalDateTime.of(day.date, LocalTime.of(rules.nightCutoffHour, 0))

        val scored = day.items.filter { it.kind != ItemKind.Notice && it.weight > 0.0 }
        val planned = scored.sumOf { if (it.included) it.weight else 0.0 }
        val denominator = max(planned, day.suggestedWeight * rules.minPlanRatio)

        val breakdown = ArrayList<ItemScore>(day.items.size)
        var earnedSum = 0.0
        for (item in day.items) {
            if (item.kind == ItemKind.Notice || item.weight <= 0.0 || !item.included || denominator <= 0.0) {
                breakdown += ItemScore(0.0, 0.0, 0.0, 0.0, 0.0)
                continue
            }
            val maxPoints = rules.tasksMax * item.weight / denominator
            val completion = completionRatio(item, rules)
            val time = timeFactor(item, completion, nightCutoff, rules)
            val place = placeFactor(item, completion, rules)
            val earned = maxPoints * completion * time * place
            earnedSum += earned
            breakdown += ItemScore(maxPoints, earned, completion, time, place)
        }

        // 没有任何可计分项目时，任务分直接给满。
        val taskPoints = if (denominator == 0.0) rules.tasksMax else earnedSum
        val morning = morningPoints(day, planned, dayStart, rules)
        val sleep = SleepScoring.points(dayStart, sleepStart, asleepMinutes, rules.bedtimeTiers, rules.durationTiers)
        val penalty = min(day.screenTimePenalty, rules.screenPenaltyCap)
        val raw = morning + sleep + taskPoints - penalty
        val total = min(max(round(raw).toInt(), 0), 100)

        return DayScore(
            morning = morning,
            taskPoints = taskPoints,
            penalty = penalty,
            total = total,
            grade = grade(total),
            breakdown = breakdown,
        )
    }

    // MARK: 早间分

    private fun morningPoints(
        day: ScoringDayInput,
        planned: Double,
        dayStart: LocalDateTime,
        rules: ScoringRules,
    ): Double {
        val lockedAt = day.planLockedAt ?: return 0.0
        if (planned < day.suggestedWeight * rules.minPlanRatio) return 0.0

        val fullBefore = dayStart.with(LocalTime.of(rules.morningFullBefore.first, rules.morningFullBefore.second))
        if (lockedAt.isBefore(fullBefore)) return rules.morningMax

        val partialBefore = dayStart.with(LocalTime.of(rules.morningPartialBefore.first, rules.morningPartialBefore.second))
        if (lockedAt.isBefore(partialBefore)) return rules.morningPartialPoints

        return 0.0
    }

    // MARK: 完成度

    private fun completionRatio(item: ScoringItemInput, rules: ScoringRules): Double {
        if (item.status != ItemStatus.Done) return 0.0

        return when (item.kind) {
            ItemKind.StudyTask -> {
                if (item.focusSeconds <= 0) return rules.studyNoTimerCompletion
                val estimatedMinutes = (item.estMinutes ?: 1).toDouble()
                val target = max(estimatedMinutes * 60, 1.0)
                val ratio = item.focusSeconds / target
                if (ratio >= rules.studyFullRatio) 1.0 else ratio
            }

            ItemKind.ClassSession, ItemKind.Exam, ItemKind.StudySlot -> {
                val completedAt = item.completedAt ?: return 0.0
                val start = item.plannedStart
                if (start == null) {
                    val end = item.plannedEnd ?: return 1.0
                    return if (!completedAt.isAfter(end)) rules.lateAttendanceCompletion else 0.0
                }
                val checkInDeadline = start.plusMinutes(rules.checkInMinutes.toLong())
                if (!completedAt.isAfter(checkInDeadline)) return 1.0
                val end = item.plannedEnd
                if (end != null && !completedAt.isAfter(end)) return rules.lateAttendanceCompletion
                0.0
            }

            else -> 1.0
        }
    }

    // MARK: 时间 / 地点系数

    private fun timeFactor(
        item: ScoringItemInput,
        completion: Double,
        nightCutoff: LocalDateTime,
        rules: ScoringRules,
    ): Double {
        if (completion <= 0.0) return 0.0

        when (item.kind) {
            ItemKind.ClassSession, ItemKind.Exam, ItemKind.StudySlot -> return 1.0
            else -> Unit
        }

        val completedAt = item.completedAt ?: return 1.0
        val plannedEnd = item.plannedEnd
        val end = plannedEnd ?: nightCutoff

        if (plannedEnd != null) {
            val graceDeadline = plannedEnd.plusMinutes(rules.graceMinutes.toLong())
            if (!completedAt.isAfter(graceDeadline)) return 1.0
        } else if (!completedAt.isAfter(end)) {
            // 随时类以 22:00 为界，宽限不越过这条线。
            return 1.0
        }

        val endBeforeCutoff = plannedEnd?.isBefore(nightCutoff) ?: true
        if (!completedAt.isBefore(nightCutoff) && endBeforeCutoff) return rules.afterNightFactor
        return rules.lateFactor
    }

    private fun placeFactor(item: ScoringItemInput, completion: Double, rules: ScoringRules): Double {
        if (completion <= 0.0) return 0.0
        return when (item.locationMatch) {
            LocationMatch.InPlace, LocationMatch.NotRequired, null -> 1.0
            LocationMatch.Outside -> rules.outsideFactor
            LocationMatch.Unknown -> rules.unknownLocationFactor
        }
    }

    // MARK: 工具

    private fun grade(total: Int): String = when {
        total >= 90 -> "S"
        total >= 80 -> "A"
        total >= 65 -> "B"
        total >= 50 -> "C"
        else -> "D"
    }
}

/** 作息分：入睡时间 5 分 + 睡眠时长 5 分。档位与 iOS ScoringRules 一致，默认按当前作息目标生成。 */
object SleepScoring {
    data class Tier(val threshold: Int, val points: Double)

    /** 出厂标准档位：「当天 00:00 之后多少分钟」≤ 阈值（24:00 / 00:30 / 01:00）。 */
    val bedtimeTiers = listOf(Tier(0, 5.0), Tier(30, 3.0), Tier(60, 1.0))
    /** 出厂标准档位：睡着的分钟 ≥ 阈值（7 / 6 / 5 小时）。 */
    val durationTiers = listOf(Tier(420, 5.0), Tier(360, 3.0), Tier(300, 1.0))

    const val max = 10.0

    /** 按当前作息目标算作息分（界面与总分同源；对应 iOS rules.bedtimeTiers / rules.durationTiers）。 */
    fun points(dayStart: LocalDateTime, sleepStart: LocalDateTime?, asleepMinutes: Int?): Double {
        val goal = DSSleepGoal.current
        return points(dayStart, sleepStart, asleepMinutes, goal.bedtimeTiers(), goal.durationTiers())
    }

    /** 按给定的档位算作息分（ScoringEngine 传 ScoringRules 里的档位，保证评分跟随作息目标）。 */
    fun points(
        dayStart: LocalDateTime,
        sleepStart: LocalDateTime?,
        asleepMinutes: Int?,
        bedtimeTiers: List<SleepTier>,
        durationTiers: List<SleepTier>,
    ): Double {
        var points = 0.0
        if (sleepStart != null) {
            val after = Duration.between(dayStart, sleepStart).toMinutes().toInt()
            points += bedtimeTiers.firstOrNull { after <= it.threshold }?.points ?: 0.0
        }
        if (asleepMinutes != null) {
            points += durationTiers.firstOrNull { asleepMinutes >= it.threshold }?.points ?: 0.0
        }
        return points
    }
}

/** 应用层用的评分规则（任务满分 80，与 Contracts 默认值一致）。 */
object AppRules {
    val default: ScoringRules = ScoringRules(tasksMax = 80.0)
}
