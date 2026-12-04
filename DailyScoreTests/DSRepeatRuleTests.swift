// DailyScoreTests/DSRepeatRuleTests.swift
// 自建项目「重复」的日期计算：每天 / 工作日 / 每周几，都按周一 = 0。
import Testing
import Foundation
@testable import DailyScore

struct DSRepeatRuleTests {
    var calendar: Calendar {
        var value = Calendar(identifier: .gregorian)
        value.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return value
    }

    private func day(_ month: Int, _ day: Int, _ year: Int = 2026) -> Date {
        calendar.date(from: DateComponents(year: year, month: month, day: day))!
    }

    @Test func dailyEveryDayIncludingStart() {
        let rule = DSRepeatRule(kind: .daily, endDay: day(12, 13))
        let dates = rule.dates(starting: day(12, 7), calendar: calendar)
        #expect(dates.count == 7)
        #expect(dates.first == day(12, 7))
        #expect(dates.last == day(12, 13))
    }

    @Test func workdaysSkipWeekend() {
        let rule = DSRepeatRule(kind: .weekdays, endDay: day(12, 13))
        let dates = rule.dates(starting: day(12, 7), calendar: calendar)
        #expect(dates == [day(12, 7), day(12, 8), day(12, 9), day(12, 10), day(12, 11)])
    }

    @Test func weeklyUsesMondayBasedWeekdays() {
        // 周一 = 0、周三 = 2、周五 = 4
        let rule = DSRepeatRule(kind: .weekly, weekdays: [0, 2, 4], endDay: day(12, 13))
        let dates = rule.dates(starting: day(12, 7), calendar: calendar)
        #expect(dates == [day(12, 7), day(12, 9), day(12, 11)])
    }

    @Test func noneOrMissingEndHasNoDates() {
        #expect(DSRepeatRule(kind: .none, endDay: day(12, 13))
            .dates(starting: day(12, 7), calendar: calendar).isEmpty)
        #expect(DSRepeatRule(kind: .daily, endDay: nil)
            .dates(starting: day(12, 7), calendar: calendar).isEmpty)
    }

    @Test func endBeforeStartHasNoDates() {
        let rule = DSRepeatRule(kind: .daily, endDay: day(12, 6))
        #expect(rule.dates(starting: day(12, 7), calendar: calendar).isEmpty)
    }

    @Test func weekdayMappingAndSummary() {
        #expect(DSRepeatRule.mondayBasedWeekday(day(12, 7), calendar: calendar) == 0)
        #expect(DSRepeatRule.mondayBasedWeekday(day(12, 13), calendar: calendar) == 6)
        #expect(DSRepeatRule(kind: .weekly, weekdays: [0, 2]).summary == "每周一、周三")
    }
}
