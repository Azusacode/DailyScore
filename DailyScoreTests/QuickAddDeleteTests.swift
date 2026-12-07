// DailyScoreTests/QuickAddDeleteTests.swift
// 随手记、真正删除、锁定后自己加的事项还能改能删。
import Testing
import Foundation
import SwiftData
@testable import DailyScore

@MainActor
struct QuickAddDeleteTests {
    let base = DayEditingTests()
    var calendar: Calendar { base.calendar }

    @Test func quickDraftParsesLeadingTime() throws {
        let day = calendar.date(from: DateComponents(year: 2026, month: 12, day: 7))!
        let timed = try #require(DayLifecycle.quickDraft("15:30 去邮局", on: day, calendar: calendar))
        #expect(timed.title == "去邮局")
        #expect(calendar.component(.hour, from: timed.start!) == 15 && calendar.component(.minute, from: timed.start!) == 30)
        #expect(timed.end == timed.start!.addingTimeInterval(1800))
        let anytime = try #require(DayLifecycle.quickDraft("  买牛奶 ", on: day, calendar: calendar))
        #expect(anytime.title == "买牛奶" && anytime.start == nil)
        #expect(DayLifecycle.quickDraft("8：05 晨跑", on: day, calendar: calendar)?.title == "晨跑")   // 全角冒号
        #expect(DayLifecycle.quickDraft("   ", on: day, calendar: calendar) == nil)
        #expect(DayLifecycle.quickDraft("25:00 不是时间", on: day, calendar: calendar)?.start == nil)
    }

    @Test func deleteRemovesPlannerItemForGood() throws {
        let (ctx, record) = try base.makeDay(locked: false)
        let planned = try #require(record.items.first { !DayLifecycle.isCustom($0) })
        let id = planned.itemId
        try DayLifecycle.deleteItem(planned, from: record, context: ctx, calendar: calendar)
        #expect(!record.items.contains { $0.itemId == id })          // 不是「不计入」，卡片直接没了
        #expect(record.deletedItemIds.contains(id))
    }

    @Test func customItemsStayEditableAfterLock() throws {
        let (ctx, record) = try base.makeDay(locked: true)
        let custom = try #require(try DayLifecycle.quickAdd("09:00 打电话", to: record, context: ctx, calendar: calendar))
        // 锁定后、已经过了开始时间：自己加的仍然能改能删
        let late = calendar.date(bySettingHour: 23, minute: 0, second: 0, of: record.date)!
        #expect(DayLifecycle.canEdit(custom, in: record, now: late))
        #expect(DayLifecycle.canDelete(custom, in: record))
        let planned = try #require(record.items.first { !DayLifecycle.isCustom($0) })
        #expect(!DayLifecycle.canDelete(planned, in: record))          // 网页排的项目锁定后只能放弃
        try DayLifecycle.deleteItem(custom, from: record, context: ctx, calendar: calendar)
        #expect(!record.items.contains { $0.title == "打电话" })
    }
}
