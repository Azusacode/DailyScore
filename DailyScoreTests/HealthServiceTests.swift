// DailyScoreTests/HealthServiceTests.swift
import Testing
import Foundation
import HealthKit
@testable import DailyScore

struct HealthServiceTests {
    let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return c
    }()
    func at(_ d: Int, _ h: Int, _ m: Int) -> Date {
        calendar.date(from: DateComponents(year: 2026, month: 12, day: d, hour: h, minute: m))!
    }
    typealias S = HealthService.SleepSlice
    let core = HKCategoryValueSleepAnalysis.asleepCore.rawValue
    let deep = HKCategoryValueSleepAnalysis.asleepDeep.rawValue
    let rem = HKCategoryValueSleepAnalysis.asleepREM.rawValue
    let awake = HKCategoryValueSleepAnalysis.awake.rawValue

    @Test func mainSleepAndStages() {
        var day = DSHealthDay(date: at(3, 0, 0))
        let slices = [
            S(start: at(2, 23, 30), end: at(3, 1, 0), stage: core),
            S(start: at(3, 1, 0), end: at(3, 2, 0), stage: deep),
            S(start: at(3, 2, 0), end: at(3, 2, 10), stage: awake),
            S(start: at(3, 2, 10), end: at(3, 6, 0), stage: core),
            S(start: at(3, 6, 0), end: at(3, 7, 0), stage: rem),
            // 午睡，不属于主睡眠
            S(start: at(3, 12, 30), end: at(3, 13, 0), stage: core),
        ]
        HealthService.apply(sleep: slices, to: &day)
        #expect(day.sleepStart == at(2, 23, 30))
        #expect(day.sleepEnd == at(3, 7, 0))
        #expect(day.asleepMinutes == 90 + 60 + 230 + 60)
        #expect(day.deepMinutes == 60)
        #expect(day.remMinutes == 60)
        #expect(day.awakeMinutes == 10)
    }

    @Test func overlappingSourcesAreMerged() {
        var day = DSHealthDay(date: at(3, 0, 0))
        // iPhone 和 Watch 同时记录，重叠部分不能重复计时
        HealthService.apply(sleep: [S(start: at(3, 0, 0), end: at(3, 6, 0), stage: core),
                                    S(start: at(3, 1, 0), end: at(3, 7, 0), stage: core)], to: &day)
        #expect(day.asleepMinutes == 420)
    }

    @Test func noSleepLeavesNil() {
        var day = DSHealthDay(date: at(3, 0, 0))
        HealthService.apply(sleep: [S(start: at(3, 1, 0), end: at(3, 2, 0), stage: awake)], to: &day)
        #expect(day.asleepMinutes == nil && day.sleepStart == nil)
    }

    @Test func gymWorkoutMatch() {
        var day = DSHealthDay(date: at(3, 0, 0))
        day.workouts = [.init(type: "力量训练", start: at(3, 16, 40), end: at(3, 17, 30), kcal: 300)]
        #expect(HealthService.workout(overlapping: at(3, 16, 30), at(3, 18, 0), in: day) != nil)
        #expect(HealthService.workout(overlapping: at(3, 17, 20), at(3, 18, 0), in: day) == nil)   // 只重叠 10 分钟
    }
}
