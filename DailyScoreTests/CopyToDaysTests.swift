// DailyScoreTests/CopyToDaysTests.swift
import Testing
import Foundation
@testable import DailyScore

struct CopyToDaysTests {
    let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return calendar
    }()

    /// 2026-12-03 是周四。
    var now: Date { calendar.date(from: DateComponents(year: 2026, month: 12, day: 3))! }

    func day(_ offset: Int) -> Date {
        calendar.date(byAdding: .day, value: offset, to: calendar.startOfDay(for: now))!
    }

    @Test func nextDaysStartsTomorrow() {
        let days = DSCopyDates.nextDays(from: now, calendar: calendar)
        #expect(days.count == 14)
        #expect(days.first == day(1))
        #expect(days.last == day(14))
    }

    @Test func tomorrowQuick() {
        #expect(DSCopyDates.quickDates(.tomorrow, from: now, calendar: calendar) == [day(1)])
    }

    @Test func restOfWorkdaysFromThursday() {
        // 周四之后的剩余工作日：周五。
        #expect(DSCopyDates.quickDates(.restOfWorkdays, from: now, calendar: calendar) == [day(1)])
    }

    @Test func restOfWorkdaysFromMonday() {
        let monday = calendar.date(from: DateComponents(year: 2026, month: 11, day: 30))!
        func m(_ offset: Int) -> Date { calendar.date(byAdding: .day, value: offset, to: monday)! }
        let dates = DSCopyDates.quickDates(.restOfWorkdays, from: monday, calendar: calendar)
        #expect(dates == [m(1), m(2), m(3), m(4)])
    }

    @Test func nextWeekSameDay() {
        #expect(DSCopyDates.quickDates(.nextWeekSameDay, from: now, calendar: calendar) == [day(7)])
    }

    @Test func weeklySameDayFourWeeks() {
        #expect(DSCopyDates.quickDates(.weeklySameDay, from: now, calendar: calendar) == [day(7), day(14), day(21), day(28)])
    }

    @Test func labelFormat() {
        #expect(DSCopyDates.label(day(1), calendar: calendar) == "12/4 周五")
    }
}
