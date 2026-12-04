// DailyScoreTests/NotificationActionsTests.swift
// 提醒通知上的「签到 / 完成」按钮：项目的提醒带按钮，固定提醒（夜间、日报、早间）不带。
import Testing
import Foundation
@testable import DailyScore

@MainActor
struct NotificationActionsTests {
    let calendar = Calendar(identifier: .gregorian)

    @Test func itemRemindersCarryActions() {
        let day = calendar.date(from: DateComponents(year: 2030, month: 1, day: 7))!
        let at = { (h: Int) in self.calendar.date(bySettingHour: h, minute: 0, second: 0, of: day)! }
        let items = [
            DSReminderItem(id: "c:1", title: "课", kind: .classSession, start: at(9), end: at(10),
                           place: .school, strongAlert: false, done: false),
            DSReminderItem(id: "t:1", title: "任务", kind: .studyTask, start: at(14), end: at(15),
                           place: .any, strongAlert: false, done: false),
        ]
        let list = ReminderService.plan(items: items, day: day, now: at(0), calendar: calendar,
                                        nextMorning: at(8).addingTimeInterval(86_400))
        let classNotes = list.filter { $0.itemId == "c:1" }
        #expect(!classNotes.isEmpty)
        #expect(classNotes.allSatisfy { $0.category == DSNotificationActions.checkInCategory })
        let taskNotes = list.filter { $0.itemId == "t:1" }
        #expect(!taskNotes.isEmpty)
        #expect(taskNotes.allSatisfy { $0.category == DSNotificationActions.completeCategory })
        // 夜间提醒、日报、早间确认不对应项目，不带按钮
        for id in ["ds.night", "ds.report", "ds.morning"] {
            let note = list.first { $0.id == id }
            #expect(note != nil && note?.itemId == nil && note?.category == nil)
        }
    }

    @Test func gymIsCompleteNotCheckIn() {
        #expect(DSNotificationActions.category(for: .gym) == DSNotificationActions.completeCategory)
        #expect(DSNotificationActions.category(for: .exam) == DSNotificationActions.checkInCategory)
        #expect(DSNotificationActions.categories.count == 2)
    }
}
