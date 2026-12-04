// DailyScoreTests/ScoringEngineTests.swift
import Testing
import Foundation
@testable import DailyScore

struct ScoringEngineTests {
    let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return calendar
    }()

    func date(_ year: Int, _ month: Int, _ day: Int) -> Date {
        calendar.date(from: DateComponents(year: year, month: month, day: day))!
    }

    func at(_ day: Date, _ hour: Int, _ minute: Int) -> Date {
        calendar.date(bySettingHour: hour, minute: minute, second: 0, of: day)!
    }

    func item(
        _ kind: ItemKind,
        weight: Double,
        start: Date? = nil,
        end: Date? = nil,
        est: Int? = nil,
        included: Bool = true,
        status: ItemStatus = .pending,
        completedAt: Date? = nil,
        location: LocationMatch? = nil,
        focus: Int = 0
    ) -> ScoringItemInput {
        ScoringItemInput(
            kind: kind,
            weight: weight,
            plannedStart: start,
            plannedEnd: end,
            estMinutes: est,
            included: included,
            status: status,
            completedAt: completedAt,
            locationMatch: location,
            focusSeconds: focus
        )
    }

    func makeDay(
        _ day: Date,
        locked: Date?,
        suggested: Double,
        items: [ScoringItemInput],
        penalty: Int = 0,
        goodSleep: Bool = true
    ) -> ScoringDayInput {
        // 默认给一晚满分作息（23:00 入睡，睡 8 小时），让原有用例的总分保持不变
        ScoringDayInput(
            date: day,
            planLockedAt: locked,
            suggestedWeight: suggested,
            items: items,
            screenTimePenalty: penalty,
            sleepStart: goodSleep ? day.addingTimeInterval(-3600) : nil,
            asleepMinutes: goodSleep ? 480 : nil
        )
    }

    // MARK: - 整体

    @Test func perfectDayScoresHundred() {
        let day = date(2026, 12, 3)
        let items: [ScoringItemInput] = [
            item(.classSession, weight: 5, start: at(day, 9, 0), end: at(day, 10, 30),
                 status: .done, completedAt: at(day, 8, 55), location: .inPlace),
            item(.studyTask, weight: 3, start: at(day, 11, 0), end: at(day, 12, 0), est: 60,
                 status: .done, completedAt: at(day, 11, 40), location: .inPlace, focus: 3600),
            item(.gym, weight: 2, start: at(day, 13, 0), end: at(day, 14, 0),
                 status: .done, completedAt: at(day, 13, 30), location: .inPlace),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 10, items: items),
            calendar: calendar
        )
        #expect(score.morning == 10)
        #expect(abs(score.taskPoints - 80) < 0.0001)
        #expect(score.total == 100)
        #expect(score.grade == "S")
    }

    @Test func doingNothingScoresZero() {
        let day = date(2026, 12, 3)
        let items: [ScoringItemInput] = [
            item(.classSession, weight: 2, start: at(day, 9, 0), end: at(day, 10, 30)),
            item(.studyTask, weight: 5, start: at(day, 11, 0), end: at(day, 12, 0), est: 60),
            item(.gym, weight: 3, start: at(day, 13, 0), end: at(day, 14, 0)),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: nil, suggested: 10, items: items, goodSleep: false),
            calendar: calendar
        )
        #expect(score.morning == 0)
        #expect(abs(score.taskPoints) < 0.0001)
        #expect(score.total == 0)
        #expect(score.grade == "D")
    }

    @Test func onlyNoticeItemsStillScoresHundred() {
        let day = date(2026, 12, 3)
        let items: [ScoringItemInput] = [
            item(.notice, weight: 0),
            item(.notice, weight: 0, status: .done, completedAt: at(day, 9, 0)),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 0, items: items),
            calendar: calendar
        )
        #expect(score.morning == 10)
        #expect(score.taskPoints == 80)
        #expect(score.total == 100)
        #expect(score.breakdown.allSatisfy { $0.maxPoints == 0 && $0.earned == 0 })
    }

    @Test func screenTimePenaltyIsCapped() {
        let day = date(2026, 12, 3)
        let items: [ScoringItemInput] = [
            item(.classSession, weight: 10, start: at(day, 9, 0), end: at(day, 10, 30),
                 status: .done, completedAt: at(day, 8, 55), location: .inPlace),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 10, items: items, penalty: 30),
            calendar: calendar
        )
        #expect(score.penalty == 20)
        #expect(score.total == 80)
    }

    @Test func breakdownKeepsInputOrder() {
        let day = date(2026, 12, 3)
        let items: [ScoringItemInput] = [
            item(.gym, weight: 1),
            item(.studySlot, weight: 2, start: at(day, 9, 0), end: at(day, 10, 0)),
            item(.studyTask, weight: 4, start: at(day, 10, 0), end: at(day, 11, 0), est: 60),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 7, items: items),
            calendar: calendar
        )
        #expect(score.breakdown.count == 3)
        let maxPoints = score.breakdown.map(\.maxPoints)
        #expect(abs(maxPoints[0] - 80.0 / 7.0) < 0.0001)
        #expect(abs(maxPoints[1] - 160.0 / 7.0) < 0.0001)
        #expect(abs(maxPoints[2] - 320.0 / 7.0) < 0.0001)
        #expect(maxPoints[0] < maxPoints[1] && maxPoints[1] < maxPoints[2])
    }

    // MARK: - 早间分

    @Test func lockingAtEightFortyFiveGivesPartialMorning() {
        let day = date(2026, 12, 3)
        let items = [item(.gym, weight: 10, start: at(day, 9, 0), end: at(day, 10, 0))]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 45), suggested: 10, items: items),
            calendar: calendar
        )
        #expect(score.morning == 6)
    }

    @Test func droppingThirtyPercentKillsMorningAndLowersDenominator() {
        let day = date(2026, 12, 3)
        let items: [ScoringItemInput] = [
            item(.gym, weight: 5, start: at(day, 9, 0), end: at(day, 10, 0), included: true),
            item(.studyTask, weight: 2, start: at(day, 11, 0), end: at(day, 12, 0), est: 60, included: true),
            item(.gym, weight: 3, start: at(day, 13, 0), end: at(day, 14, 0), included: false),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 45), suggested: 10, items: items),
            calendar: calendar
        )
        #expect(score.morning == 0)
        // 分母 = 建议 10 × 0.8 = 8，而不是实际计划 7。
        #expect(abs(score.breakdown[0].maxPoints - 80 * 5 / 8) < 0.0001)
        #expect(score.breakdown[2].maxPoints == 0)
        #expect(score.breakdown[2].earned == 0)
    }

    // MARK: - 出席签到

    @Test func attendanceCompletionDependsOnCheckInTime() {
        let day = date(2026, 12, 3)
        func completion(checkIn: Date) -> Double {
            let items = [
                item(.classSession, weight: 2, start: at(day, 9, 0), end: at(day, 10, 30),
                     status: .done, completedAt: checkIn, location: .inPlace),
            ]
            return ScoringEngine.score(
                makeDay(day, locked: at(day, 8, 0), suggested: 2, items: items),
                calendar: calendar
            ).breakdown[0].completion
        }
        #expect(completion(checkIn: at(day, 9, 10)) == 1)
        #expect(completion(checkIn: at(day, 10, 0)) == 0.5)
        #expect(completion(checkIn: at(day, 10, 40)) == 0)
    }

    // MARK: - 时间系数

    @Test func lateStudyTaskOutsideAtNight() {
        let day = date(2026, 12, 3)
        let items = [
            item(.studyTask, weight: 5, start: at(day, 14, 40), end: at(day, 15, 40), est: 60,
                 status: .done, completedAt: at(day, 22, 30), location: .outside, focus: 3600),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 5, items: items),
            calendar: calendar
        )
        let entry = score.breakdown[0]
        #expect(abs(entry.maxPoints - 80) < 0.0001)
        #expect(entry.completion == 1)
        #expect(entry.timeFactor == 0.6)
        #expect(entry.placeFactor == 0.7)
        #expect(abs(entry.earned - 80 * 0.6 * 0.7) < 0.0001)
    }

    @Test func weeklyFinishedInsideGraceKeepsFullTimeFactor() {
        let day = date(2026, 12, 3)
        let items = [
            item(.weekly, weight: 3, start: at(day, 21, 30), end: at(day, 22, 30),
                 status: .done, completedAt: at(day, 22, 20), location: .inPlace),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 3, items: items),
            calendar: calendar
        )
        #expect(score.breakdown[0].timeFactor == 1)
    }

    @Test func anytimeItemUsesNightCutoff() {
        let day = date(2026, 12, 3)
        func timeFactor(doneAt: Date) -> Double {
            let items = [
                item(.wordsTask, weight: 3, status: .done, completedAt: doneAt, location: .inPlace),
            ]
            return ScoringEngine.score(
                makeDay(day, locked: at(day, 8, 0), suggested: 3, items: items),
                calendar: calendar
            ).breakdown[0].timeFactor
        }
        #expect(timeFactor(doneAt: at(day, 21, 50)) == 1)
        #expect(timeFactor(doneAt: at(day, 22, 10)) == 0.6)
    }

    // MARK: - 学习任务计时

    @Test func studyCompletionFollowsFocusRatio() {
        let day = date(2026, 12, 3)
        func completion(focus: Int) -> Double {
            let items = [
                item(.studyTask, weight: 1, start: at(day, 9, 0), end: at(day, 10, 0), est: 60,
                     status: .done, completedAt: at(day, 9, 50), location: .inPlace, focus: focus),
            ]
            return ScoringEngine.score(
                makeDay(day, locked: at(day, 8, 0), suggested: 1, items: items),
                calendar: calendar
            ).breakdown[0].completion
        }
        #expect(completion(focus: 1800) == 0.5)
        #expect(completion(focus: 3060) == 1)
        #expect(completion(focus: 0) == 0.5)
    }

    // MARK: - 分母与欠计划

    @Test func denominatorUsesSuggestedWhenPlanIsTooSmall() {
        let day = date(2026, 12, 3)
        let items = [
            item(.gym, weight: 5, start: at(day, 9, 0), end: at(day, 10, 0),
                 status: .done, completedAt: at(day, 9, 30), location: .inPlace),
        ]
        let score = ScoringEngine.score(
            makeDay(day, locked: at(day, 8, 0), suggested: 10, items: items),
            calendar: calendar
        )
        #expect(score.morning == 0)
        #expect(abs(score.breakdown[0].maxPoints - 80 * 5 / 8) < 0.0001)
    }
}

// MARK: - 作息分

extension ScoringEngineTests {
    func sleepScore(start: Date?, minutes: Int?) -> Double {
        let day = date(2026, 12, 3)
        let input = ScoringDayInput(date: day, planLockedAt: nil, suggestedWeight: 0, items: [],
                                    screenTimePenalty: 0, sleepStart: start, asleepMinutes: minutes)
        return ScoringEngine.score(input, calendar: calendar).sleep
    }

    @Test func bedtimeTiers() {
        let day = date(2026, 12, 3)
        #expect(sleepScore(start: day.addingTimeInterval(-60), minutes: nil) == 5)        // 23:59
        #expect(sleepScore(start: day, minutes: nil) == 5)                                 // 正好 24:00
        #expect(sleepScore(start: at(day, 0, 25), minutes: nil) == 3)
        #expect(sleepScore(start: at(day, 0, 50), minutes: nil) == 1)
        #expect(sleepScore(start: at(day, 1, 30), minutes: nil) == 0)
    }

    @Test func durationTiers() {
        #expect(sleepScore(start: nil, minutes: 430) == 5)
        #expect(sleepScore(start: nil, minutes: 380) == 3)
        #expect(sleepScore(start: nil, minutes: 310) == 1)
        #expect(sleepScore(start: nil, minutes: 200) == 0)
        #expect(sleepScore(start: nil, minutes: nil) == 0)
    }

    @Test func sleepCountsTowardTotal() {
        let day = date(2026, 12, 3)
        let input = ScoringDayInput(date: day, planLockedAt: at(day, 8, 0), suggestedWeight: 0, items: [],
                                    screenTimePenalty: 0, sleepStart: at(day, 0, 40), asleepMinutes: 370)
        let score = ScoringEngine.score(input, calendar: calendar)
        #expect(score.sleep == 4)
        #expect(score.total == 10 + 4 + 80)
        #expect(ScoringRules.default.morningMax + ScoringRules.default.sleepMax + ScoringRules.default.tasksMax == 100)
    }
}
