// DailyScoreTests/WatchPayloadTests.swift
// 手表数据：按钮规则与手机一致、编解码、手机端从 DayRecord 生成的摘要。
import Testing
import Foundation
@testable import DailyScore

@MainActor
struct WatchPayloadTests {
    let base = DayEditingTests()
    var calendar: Calendar { base.calendar }

    func item(start: Date?, end: Date?, attendance: Bool, done: Bool = false) -> WatchPayload.Item {
        WatchPayload.Item(id: "x", title: "x", kind: "classSession", start: start, end: end, done: done,
                          skipped: false, attendance: attendance, weight: 2, completedAt: nil)
    }

    @Test func actionStateMatchesPhoneRules() {
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        let end = start.addingTimeInterval(5400)
        let checkIn = item(start: start, end: end, attendance: true)
        #expect(checkIn.actionState(now: start.addingTimeInterval(-20 * 60)) == .notYet(start.addingTimeInterval(-15 * 60)))
        #expect(checkIn.actionState(now: start.addingTimeInterval(-10 * 60)) == .available)   // 开始前 15 分钟起
        #expect(checkIn.actionState(now: end.addingTimeInterval(60)) == .closed)              // 签到过了结束时间就截止
        let task = item(start: start, end: end, attendance: false)
        #expect(task.actionState(now: end.addingTimeInterval(3600)) == .available)            // 完成类过了时间也能完成（扣分）
        #expect(item(start: nil, end: nil, attendance: false).actionState(now: start) == .available)
        #expect(item(start: start, end: end, attendance: true, done: true).actionState(now: start) == .done)
        #expect(checkIn.actionTitle == "签到" && task.actionTitle == "完成")
    }

    @Test func payloadRoundTripAndCurrentNext() throws {
        let (_, record) = try base.makeDay(locked: true)
        let p = WatchSync.payload(for: record, calendar: calendar, now: record.date)
        #expect(p.items.count == 2 && p.locked && p.scoredCount == 2)
        #expect(p.items.first?.attendance == true)            // c:1 课程 → 签到
        #expect(p.items.last?.attendance == false)            // 学习任务 → 完成
        let back = try WatchPayload.decode(p.encoded())
        #expect(back == p)
        let at = { (h: Int, m: Int) in self.calendar.date(bySettingHour: h, minute: m, second: 0, of: record.date)! }
        #expect(p.current(now: at(13, 30))?.id == "c:1")
        #expect(p.next(now: at(13, 30))?.id == "t:jt:1")
        #expect(p.isToday(now: at(23, 0), calendar: calendar))
    }

    @Test func tutorialItemsNotSentToWatch() throws {
        let (ctx, record) = try base.makeDay(locked: false)
        try DayLifecycle.addTutorialItem(DSTutorial.suggestedDraft, to: record, context: ctx, calendar: calendar)
        let p = WatchSync.payload(for: record, calendar: calendar)
        #expect(!p.items.contains { $0.id.hasPrefix("guide:") })
    }

    @Test func watchLocationParsing() {
        #expect(WatchSync.location(from: ["lat": 35.0, "lon": 139.0, "acc": 25.0]) != nil)
        #expect(WatchSync.location(from: ["lat": 35.0, "lon": 139.0, "acc": 500.0]) == nil)   // 精度太差不用
        #expect(WatchSync.location(from: ["lat": 35.0]) == nil)
    }
}
