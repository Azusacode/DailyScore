// DailyScore/Services/DayObservers.swift
// 当天记录有任何变化（生成、锁定、打卡、计时、增删改、放弃、结算）后调用：刷新小组件 + 同步日历。
import Foundation
import WidgetKit

@MainActor
extension DayLifecycle {
    static func didChange(_ record: DayRecord?, calendar: Calendar = .current) {
        guard let record else { return }
        // 小组件（和手表）只显示今天；提前规划改动的是未来的天，不能把它推上去
        if calendar.isDateInToday(record.date) {
            publishWidget(record, calendar: calendar)
            WatchSync.shared.publish(record)
        }
        CalendarSync.sync(record, calendar: calendar)
    }

    static func publishWidget(_ record: DayRecord, calendar: Calendar) {
        let result = score(record, calendar: calendar)
        let items = result.items.filter { $0.included && $0.kind != .notice }
        let scored = items.filter(\.isScored)
        let snapshot = WidgetSnapshot(
            day: record.date,
            total: result.score.total,
            grade: result.score.grade,
            locked: record.planLockedAt != nil,
            doneCount: scored.filter { $0.status == .done }.count,
            scoredCount: scored.count,
            items: items.map {
                WidgetSnapshot.Item(id: $0.itemId, title: $0.title, kind: $0.kindRaw, start: $0.start, end: $0.end,
                                    done: $0.status == .done, skipped: $0.status == .skipped, track: $0.track)
            },
            updatedAt: .now)
        try? snapshot.save()
        WidgetCenter.shared.reloadAllTimelines()
    }
}
