// app/src/test/java/com/dailyscore/app/scoring/ScoringEngineTest.kt
// 与 iOS ScoringEngineTests.swift 一一对应的 JUnit 测试，期望值完全相同。
package com.dailyscore.app.scoring

import com.dailyscore.app.model.DayScore
import com.dailyscore.app.model.ItemKind
import com.dailyscore.app.model.ItemStatus
import com.dailyscore.app.model.LocationMatch
import com.dailyscore.app.model.ScoringDayInput
import com.dailyscore.app.model.ScoringItemInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ScoringEngineTest {
    private fun date(y: Int, m: Int, d: Int): LocalDate = LocalDate.of(y, m, d)
    private fun at(day: LocalDate, h: Int, mi: Int): LocalDateTime = LocalDateTime.of(day, LocalTime.of(h, mi))

    private fun item(
        kind: ItemKind,
        weight: Double,
        start: LocalDateTime? = null,
        end: LocalDateTime? = null,
        est: Int? = null,
        included: Boolean = true,
        status: ItemStatus = ItemStatus.Pending,
        completedAt: LocalDateTime? = null,
        location: LocationMatch? = null,
        focus: Int = 0,
    ) = ScoringItemInput(kind, weight, start, end, est, included, status, completedAt, location, focus)

    private fun makeDay(
        day: LocalDate,
        locked: LocalDateTime?,
        suggested: Double,
        items: List<ScoringItemInput>,
        penalty: Int = 0,
    ) = ScoringDayInput(
        date = day,
        planLockedAt = locked,
        suggestedWeight = suggested,
        items = items,
        screenTimePenalty = penalty,
    )

    /** 与 iOS 测试一致：默认给一晚满分作息（23:00 入睡、睡 8 小时）。 */
    private fun score(day: ScoringDayInput, goodSleep: Boolean = true): DayScore =
        ScoringEngine.score(
            day,
            AppRules.default,
            sleepStart = if (goodSleep) day.date.minusDays(1).atTime(23, 0) else null,
            asleepMinutes = if (goodSleep) 480 else null,
        )

    // MARK: 整体

    @Test
    fun perfectDayScoresHundred() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.ClassSession, 5.0, at(day, 9, 0), at(day, 10, 30),
                status = ItemStatus.Done, completedAt = at(day, 8, 55), location = LocationMatch.InPlace),
            item(ItemKind.StudyTask, 3.0, at(day, 11, 0), at(day, 12, 0), est = 60,
                status = ItemStatus.Done, completedAt = at(day, 11, 40),
                location = LocationMatch.InPlace, focus = 3600),
            item(ItemKind.Gym, 2.0, at(day, 13, 0), at(day, 14, 0),
                status = ItemStatus.Done, completedAt = at(day, 13, 30), location = LocationMatch.InPlace),
        )
        val result = score(makeDay(day, at(day, 8, 0), 10.0, items))
        assertEquals(10.0, result.morning, 0.0001)
        assertEquals(80.0, result.taskPoints, 0.0001)
        assertEquals(100, result.total)
        assertEquals("S", result.grade)
    }

    @Test
    fun doingNothingScoresZero() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.ClassSession, 2.0, at(day, 9, 0), at(day, 10, 30)),
            item(ItemKind.StudyTask, 5.0, at(day, 11, 0), at(day, 12, 0), est = 60),
            item(ItemKind.Gym, 3.0, at(day, 13, 0), at(day, 14, 0)),
        )
        val result = score(makeDay(day, null, 10.0, items), goodSleep = false)
        assertEquals(0.0, result.morning, 0.0001)
        assertEquals(0.0, result.taskPoints, 0.0001)
        assertEquals(0, result.total)
        assertEquals("D", result.grade)
    }

    @Test
    fun onlyNoticeItemsStillScoresHundred() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.Notice, 0.0),
            item(ItemKind.Notice, 0.0, status = ItemStatus.Done, completedAt = at(day, 9, 0)),
        )
        val result = score(makeDay(day, at(day, 8, 0), 0.0, items))
        assertEquals(10.0, result.morning, 0.0001)
        assertEquals(80.0, result.taskPoints, 0.0001)
        assertEquals(100, result.total)
        assertTrue(result.breakdown.all { it.maxPoints == 0.0 && it.earned == 0.0 })
    }

    @Test
    fun screenTimePenaltyIsCapped() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.ClassSession, 10.0, at(day, 9, 0), at(day, 10, 30),
                status = ItemStatus.Done, completedAt = at(day, 8, 55), location = LocationMatch.InPlace),
        )
        val result = score(makeDay(day, at(day, 8, 0), 10.0, items, penalty = 30))
        assertEquals(20, result.penalty)
        assertEquals(80, result.total)
    }

    @Test
    fun breakdownKeepsInputOrder() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.Gym, 1.0),
            item(ItemKind.StudySlot, 2.0, at(day, 9, 0), at(day, 10, 0)),
            item(ItemKind.StudyTask, 4.0, at(day, 10, 0), at(day, 11, 0), est = 60),
        )
        val result = score(makeDay(day, at(day, 8, 0), 7.0, items))
        assertEquals(3, result.breakdown.size)
        val maxPoints = result.breakdown.map { it.maxPoints }
        assertEquals(80.0 / 7.0, maxPoints[0], 0.0001)
        assertEquals(160.0 / 7.0, maxPoints[1], 0.0001)
        assertEquals(320.0 / 7.0, maxPoints[2], 0.0001)
        assertTrue(maxPoints[0] < maxPoints[1] && maxPoints[1] < maxPoints[2])
    }

    // MARK: 早间分

    @Test
    fun lockingAtEightFortyFiveGivesPartialMorning() {
        val day = date(2026, 12, 3)
        val items = listOf(item(ItemKind.Gym, 10.0, at(day, 9, 0), at(day, 10, 0)))
        val result = score(makeDay(day, at(day, 8, 45), 10.0, items))
        assertEquals(6.0, result.morning, 0.0001)
    }

    @Test
    fun droppingThirtyPercentKillsMorningAndLowersDenominator() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.Gym, 5.0, at(day, 9, 0), at(day, 10, 0), included = true),
            item(ItemKind.StudyTask, 2.0, at(day, 11, 0), at(day, 12, 0), est = 60, included = true),
            item(ItemKind.Gym, 3.0, at(day, 13, 0), at(day, 14, 0), included = false),
        )
        val result = score(makeDay(day, at(day, 8, 45), 10.0, items))
        assertEquals(0.0, result.morning, 0.0001)
        // 分母 = 建议 10 × 0.8 = 8，而不是实际计划 7。
        assertEquals(80.0 * 5 / 8, result.breakdown[0].maxPoints, 0.0001)
        assertEquals(0.0, result.breakdown[2].maxPoints, 0.0001)
        assertEquals(0.0, result.breakdown[2].earned, 0.0001)
    }

    // MARK: 出席签到

    @Test
    fun attendanceCompletionDependsOnCheckInTime() {
        val day = date(2026, 12, 3)
        fun completion(checkIn: LocalDateTime): Double {
            val items = listOf(
                item(ItemKind.ClassSession, 2.0, at(day, 9, 0), at(day, 10, 30),
                    status = ItemStatus.Done, completedAt = checkIn, location = LocationMatch.InPlace),
            )
            return score(makeDay(day, at(day, 8, 0), 2.0, items)).breakdown[0].completion
        }
        assertEquals(1.0, completion(at(day, 9, 10)), 0.0001)
        assertEquals(0.5, completion(at(day, 10, 0)), 0.0001)
        assertEquals(0.0, completion(at(day, 10, 40)), 0.0001)
    }

    // MARK: 时间系数

    @Test
    fun lateStudyTaskOutsideAtNight() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.StudyTask, 5.0, at(day, 14, 40), at(day, 15, 40), est = 60,
                status = ItemStatus.Done, completedAt = at(day, 22, 30),
                location = LocationMatch.Outside, focus = 3600),
        )
        val result = score(makeDay(day, at(day, 8, 0), 5.0, items))
        val entry = result.breakdown[0]
        assertEquals(80.0, entry.maxPoints, 0.0001)
        assertEquals(1.0, entry.completion, 0.0001)
        assertEquals(0.6, entry.timeFactor, 0.0001)
        assertEquals(0.7, entry.placeFactor, 0.0001)
        assertEquals(80.0 * 0.6 * 0.7, entry.earned, 0.0001)
    }

    @Test
    fun weeklyFinishedInsideGraceKeepsFullTimeFactor() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.Weekly, 3.0, at(day, 21, 30), at(day, 22, 30),
                status = ItemStatus.Done, completedAt = at(day, 22, 20), location = LocationMatch.InPlace),
        )
        val result = score(makeDay(day, at(day, 8, 0), 3.0, items))
        assertEquals(1.0, result.breakdown[0].timeFactor, 0.0001)
    }

    @Test
    fun anytimeItemUsesNightCutoff() {
        val day = date(2026, 12, 3)
        fun timeFactor(doneAt: LocalDateTime): Double {
            val items = listOf(
                item(ItemKind.WordsTask, 3.0, status = ItemStatus.Done,
                    completedAt = doneAt, location = LocationMatch.InPlace),
            )
            return score(makeDay(day, at(day, 8, 0), 3.0, items)).breakdown[0].timeFactor
        }
        assertEquals(1.0, timeFactor(at(day, 21, 50)), 0.0001)
        assertEquals(0.6, timeFactor(at(day, 22, 10)), 0.0001)
    }

    // MARK: 学习任务计时

    @Test
    fun studyCompletionFollowsFocusRatio() {
        val day = date(2026, 12, 3)
        fun completion(focus: Int): Double {
            val items = listOf(
                item(ItemKind.StudyTask, 1.0, at(day, 9, 0), at(day, 10, 0), est = 60,
                    status = ItemStatus.Done, completedAt = at(day, 9, 50),
                    location = LocationMatch.InPlace, focus = focus),
            )
            return score(makeDay(day, at(day, 8, 0), 1.0, items)).breakdown[0].completion
        }
        assertEquals(0.5, completion(1800), 0.0001)
        assertEquals(1.0, completion(3060), 0.0001)
        assertEquals(0.5, completion(0), 0.0001)
    }

    // MARK: 分母与欠计划

    @Test
    fun denominatorUsesSuggestedWhenPlanIsTooSmall() {
        val day = date(2026, 12, 3)
        val items = listOf(
            item(ItemKind.Gym, 5.0, at(day, 9, 0), at(day, 10, 0),
                status = ItemStatus.Done, completedAt = at(day, 9, 30), location = LocationMatch.InPlace),
        )
        val result = score(makeDay(day, at(day, 8, 0), 10.0, items))
        assertEquals(0.0, result.morning, 0.0001)
        assertEquals(80.0 * 5 / 8, result.breakdown[0].maxPoints, 0.0001)
    }

    // MARK: 作息分

    @Test
    fun bedtimeTiers() {
        val day = date(2026, 12, 3)
        val dayStart = day.atStartOfDay()
        assertEquals(5.0, SleepScoring.points(dayStart, dayStart.minusMinutes(1), null), 0.0001) // 23:59
        assertEquals(5.0, SleepScoring.points(dayStart, dayStart, null), 0.0001)               // 正好 24:00
        assertEquals(3.0, SleepScoring.points(dayStart, at(day, 0, 25), null), 0.0001)
        assertEquals(1.0, SleepScoring.points(dayStart, at(day, 0, 50), null), 0.0001)
        assertEquals(0.0, SleepScoring.points(dayStart, at(day, 1, 30), null), 0.0001)
    }

    @Test
    fun durationTiers() {
        val dayStart = date(2026, 12, 3).atStartOfDay()
        assertEquals(5.0, SleepScoring.points(dayStart, null, 430), 0.0001)
        assertEquals(3.0, SleepScoring.points(dayStart, null, 380), 0.0001)
        assertEquals(1.0, SleepScoring.points(dayStart, null, 310), 0.0001)
        assertEquals(0.0, SleepScoring.points(dayStart, null, 200), 0.0001)
        assertEquals(0.0, SleepScoring.points(dayStart, null, null), 0.0001)
    }

    @Test
    fun sleepCountsTowardTotal() {
        val day = date(2026, 12, 3)
        val input = makeDay(day, at(day, 8, 0), 0.0, emptyList())
        val result = ScoringEngine.score(input, AppRules.default, at(day, 0, 40), 370)
        assertEquals(4.0, SleepScoring.points(day.atStartOfDay(), at(day, 0, 40), 370), 0.0001)
        assertEquals(10 + 4 + 80, result.total)
        assertEquals(100.0, AppRules.default.morningMax + SleepScoring.max + AppRules.default.tasksMax, 0.0001)
    }
}
