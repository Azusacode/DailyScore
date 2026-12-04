// DailyScoreTests/ItemEditorLogicTests.swift
import Testing
import Foundation
@testable import DailyScore

/// 长按菜单显示哪些操作，完全由 DayLifecycle 的权限判断决定。
@MainActor
struct ItemEditorLogicTests {
    private func makeRecord(locked: Bool) -> (record: DayRecord, item: PlannedItem) {
        let now = Date.now
        let record = DayRecord(date: now, planLockedAt: locked ? now : nil)
        let item = PlannedItem(
            itemId: "c:2026-12-03:09:00",
            title: "示例课程",
            kindRaw: ItemKind.classSession.rawValue,
            start: now.addingTimeInterval(3600),
            end: now.addingTimeInterval(7200),
            weight: 2
        )
        record.items = [item]
        return (record, item)
    }

    @Test func unlockedShowsEditAndDelete() {
        let (record, item) = makeRecord(locked: false)
        #expect(DSItemMenu.actions(for: item, in: record, now: .now) == [.edit, .delete])
    }

    @Test func lockedNotStartedShowsEditAndGiveUp() {
        let (record, item) = makeRecord(locked: true)
        #expect(DSItemMenu.actions(for: item, in: record, now: .now) == [.edit, .giveUp])
    }

    @Test func startedItemCannotBeEdited() {
        let (record, item) = makeRecord(locked: true)
        let now = Date.now
        item.start = now.addingTimeInterval(-3600)
        item.end = now.addingTimeInterval(-1800)
        #expect(!DSItemMenu.actions(for: item, in: record, now: now).contains(.edit))
    }

    @Test func finishedItemHasNoActions() {
        let (record, item) = makeRecord(locked: false)
        item.status = .done
        #expect(DSItemMenu.actions(for: item, in: record, now: .now).isEmpty)
    }
}
