// DailyScore/Services/CalendarSync.swift
// 把当天计划写进系统日历里单独的「DailyScore」日历（单向：App → 日历）。
// 只读写这一个日历；在系统日历里改动不会回到 App。项目用事件的 URL 识别（dailyscore://item/<日期>/<itemId>）。
import Foundation
import EventKit

@MainActor
enum CalendarSync {
    static let enabledKey = "ds.calendar.enabled"
    private static let calendarIdKey = "ds.calendar.id"
    private static let store = EKEventStore()

    static var isEnabled: Bool {
        get { UserDefaults.standard.bool(forKey: enabledKey) }
        set { UserDefaults.standard.set(newValue, forKey: enabledKey) }
    }

    static var isAuthorized: Bool { EKEventStore.authorizationStatus(for: .event) == .fullAccess }

    /// 打开同步：请求权限并建好日历。返回是否成功。
    static func enable() async -> Bool {
        let granted = (try? await store.requestFullAccessToEvents()) ?? false
        guard granted, (try? ensureCalendar()) != nil else {
            isEnabled = false
            return false
        }
        isEnabled = true
        return true
    }

    /// 关闭同步：可选删除整个 DailyScore 日历。
    static func disable(removeCalendar: Bool) {
        isEnabled = false
        if removeCalendar, let id = UserDefaults.standard.string(forKey: calendarIdKey),
           let calendar = store.calendar(withIdentifier: id) {
            try? store.removeCalendar(calendar, commit: true)
            UserDefaults.standard.removeObject(forKey: calendarIdKey)
        }
    }

    /// 让日历里当天的事件与记录一致（新增 / 更新 / 删除多余的）。
    static func sync(_ record: DayRecord, calendar cal: Calendar) {
        guard isEnabled, isAuthorized, let target = try? ensureCalendar() else { return }
        let dayKey = PlannerBridge.key(record.date, cal)
        let dayEnd = cal.date(byAdding: .day, value: 1, to: record.date) ?? record.date
        let predicate = store.predicateForEvents(withStart: record.date, end: dayEnd, calendars: [target])
        var existing: [String: EKEvent] = [:]
        for event in store.events(matching: predicate) {
            if let url = event.url?.absoluteString { existing[url] = event }
        }

        var keep: Set<String> = []
        for item in DayLifecycle.orderedItems(record) where item.included && item.kind != .notice {
            let url = "dailyscore://item/\(dayKey)/\(item.itemId.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? item.itemId)"
            keep.insert(url)
            let event = existing[url] ?? EKEvent(eventStore: store)
            event.calendar = target
            event.url = URL(string: url)
            let mark = item.status == .done ? "✅ " : item.status == .skipped ? "✕ " : ""
            event.title = mark + item.title
            if let start = item.start {
                event.isAllDay = false
                event.startDate = start
                event.endDate = item.end ?? start.addingTimeInterval(3600)
            } else {
                event.isAllDay = true
                event.startDate = record.date
                event.endDate = record.date
            }
            event.notes = "权重 \(Int(item.weight))" + (item.place == .any ? "" : " · " + item.place.title)
            event.alarms = nil   // 提醒由 App 负责，避免重复响
            try? store.save(event, span: .thisEvent, commit: false)
        }
        for (url, event) in existing where !keep.contains(url) {
            try? store.remove(event, span: .thisEvent, commit: false)
        }
        try? store.commit()
    }

    private static func ensureCalendar() throws -> EKCalendar {
        if let id = UserDefaults.standard.string(forKey: calendarIdKey),
           let calendar = store.calendar(withIdentifier: id) {
            return calendar
        }
        let calendar = EKCalendar(for: .event, eventStore: store)
        calendar.title = "DailyScore"
        calendar.cgColor = CGColor(srgbRed: 0.24, green: 0.31, blue: 0.77, alpha: 1)
        let sources = store.sources
        calendar.source = sources.first { $0.sourceType == .calDAV && $0.title.lowercased().contains("icloud") }
            ?? store.defaultCalendarForNewEvents?.source
            ?? sources.first { $0.sourceType == .local }
        try store.saveCalendar(calendar, commit: true)
        UserDefaults.standard.set(calendar.calendarIdentifier, forKey: calendarIdKey)
        return calendar
    }
}
