// DailyScoreTests/DayEditingTests.swift
import Testing
import Foundation
import SwiftData
@testable import DailyScore

@MainActor
struct DayEditingTests {
    let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return c
    }()

    func makeDay(locked: Bool) throws -> (ModelContext, DayRecord) {
        let container = try ModelContainer(for: DayRecord.self, PlannedItem.self, SavedPlace.self,
                                           configurations: ModelConfiguration(isStoredInMemoryOnly: true))
        let context = ModelContext(container)
        let day = calendar.date(from: DateComponents(year: 2026, month: 12, day: 3))!
        let at = { (h: Int, m: Int) in self.calendar.date(bySettingHour: h, minute: m, second: 0, of: day)! }
        let plan = [
            PlanItem(id: "c:1", title: "课", kind: .classSession, start: at(13, 0), end: at(14, 30),
                     place: .school, weight: 2, estMinutes: nil, track: nil, strongAlert: true),
            PlanItem(id: "t:jt:1", title: "考试A", kind: .studyTask, start: at(14, 40), end: at(15, 5),
                     place: .school, weight: 5, estMinutes: 25, track: "jt", strongAlert: false)
        ]
        let record = DayRecord.make(date: day, plan: plan, calendar: calendar)
        if locked { record.planLockedAt = at(8, 0) }
        context.insert(record)
        try context.save()
        return (context, record)
    }

    @Test func addCapsWeightAndKind() throws {
        let (context, record) = try makeDay(locked: false)
        let item = try DayLifecycle.addItem(DSItemDraft(title: "复习电磁学", kind: .studyTask, weight: 7),
                                            to: record, context: context, calendar: calendar)
        #expect(item.weight == 5)   // 权重范围 1～5，和网页排的项目相同（原来自建上限 3）
        #expect(item.itemId.hasPrefix("u:"))
        #expect(record.items.count == 3)
        #expect(throws: DSEditError.kindNotAllowed) {
            try DayLifecycle.addItem(DSItemDraft(title: "x", kind: .exam), to: record, context: context, calendar: calendar)
        }
        #expect(throws: DSEditError.emptyTitle) {
            try DayLifecycle.addItem(DSItemDraft(title: "  "), to: record, context: context, calendar: calendar)
        }
    }

    @Test func deleteBeforeLockRemovesSystemItem() throws {
        let (context, record) = try makeDay(locked: false)
        let jt = record.items.first { $0.itemId == "t:jt:1" }!
        try DayLifecycle.deleteItem(jt, from: record, context: context, calendar: calendar)
        // 删除就是删掉（不再是「不计入」），并记下来，重排时不会再加回来
        #expect(!record.items.contains { $0.itemId == "t:jt:1" })
        #expect(record.items.count == 1)
        #expect(record.deletedItemIds == ["t:jt:1"])
    }

    @Test func lockedCannotDeleteButCanGiveUp() async throws {
        let (context, record) = try makeDay(locked: true)
        let jt = record.items.first { $0.itemId == "t:jt:1" }!
        #expect(throws: DSEditError.lockedDelete) {
            try DayLifecycle.deleteItem(jt, from: record, context: context, calendar: calendar)
        }
        await DayLifecycle.giveUp(jt, in: record, context: context)
        #expect(jt.status == .skipped)
        // 放弃的项目仍在分母里，得 0 分
        let score = DayLifecycle.score(record, calendar: calendar)
        let index = score.items.firstIndex { $0.itemId == "t:jt:1" }!
        #expect(score.score.breakdown[index].maxPoints > 0)
        #expect(score.score.breakdown[index].earned == 0)
    }

    @Test func lockedEditOnlyBeforeStart() throws {
        let (context, record) = try makeDay(locked: true)
        let jt = record.items.first { $0.itemId == "t:jt:1" }!
        let before = calendar.date(bySettingHour: 12, minute: 0, second: 0, of: record.date)!
        let after = calendar.date(bySettingHour: 14, minute: 50, second: 0, of: record.date)!
        var draft = DSItemDraft(from: jt)
        draft.title = "考试A 改"
        try DayLifecycle.updateItem(jt, with: draft, in: record, context: context, calendar: calendar, now: before)
        #expect(jt.title == "考试A 改")
        #expect(jt.weight == 5)
        #expect(throws: DSEditError.alreadyStarted) {
            try DayLifecycle.updateItem(jt, with: draft, in: record, context: context, calendar: calendar, now: after)
        }
    }
}

// MARK: - 使用导引

@MainActor
struct DayTutorialTests {
    let base = DayEditingTests()

    @Test func tutorialItemIsNotScored() throws {
        let (context, record) = try base.makeDay(locked: false)
        let before = DayLifecycle.score(record, calendar: base.calendar).score
        let item = try DayLifecycle.addTutorialItem(DSTutorial.suggestedDraft, to: record,
                                                    context: context, calendar: base.calendar)
        #expect(item.itemId.hasPrefix("guide:"))
        #expect(item.weight == 0)
        #expect(item.kind == .wordsTask && item.start == nil)
        #expect(!item.isScored)
        let after = DayLifecycle.score(record, calendar: base.calendar).score
        #expect(after.total == before.total)
        #expect(!DayLifecycle.reminderItems(record).contains { $0.id == item.itemId })
    }

    @Test func tutorialItemDeletableAfterLock() throws {
        let (context, record) = try base.makeDay(locked: true)
        let item = try DayLifecycle.addTutorialItem(DSTutorial.suggestedDraft, to: record,
                                                    context: context, calendar: base.calendar)
        #expect(DayLifecycle.canDelete(item, in: record))
        #expect(!DayLifecycle.canGiveUp(item, in: record))
        try DayLifecycle.deleteItem(item, from: record, context: context, calendar: base.calendar)
        #expect(!record.items.contains { $0.itemId.hasPrefix("guide:") })
        // 系统项目在锁定后仍然不能删
        #expect(!DayLifecycle.canDelete(record.items[0], in: record))
    }

    @Test func editingTutorialKeepsWeightZero() throws {
        let (context, record) = try base.makeDay(locked: false)
        let item = try DayLifecycle.addTutorialItem(DSTutorial.suggestedDraft, to: record,
                                                    context: context, calendar: base.calendar)
        var draft = DSItemDraft(from: item)
        draft.title = "背 30 个单词"; draft.weight = 3
        try DayLifecycle.updateItem(item, with: draft, in: record, context: context, calendar: base.calendar)
        #expect(item.title == "背 30 个单词" && item.weight == 0)
    }

    @Test func removeLeftoversClearsAllDays() throws {
        let (context, record) = try base.makeDay(locked: false)
        try DayLifecycle.addTutorialItem(DSTutorial.suggestedDraft, to: record, context: context, calendar: base.calendar)
        try DayLifecycle.addTutorialItem(DSTutorial.suggestedDraft, to: record, context: context, calendar: base.calendar)
        #expect(DayLifecycle.removeTutorialItems(context: context, calendar: base.calendar) == 2)
        #expect(record.items.count == 2)
        #expect(DayLifecycle.removeTutorialItems(context: context, calendar: base.calendar) == 0)
    }
}
