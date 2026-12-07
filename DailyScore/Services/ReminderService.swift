// DailyScore/Services/ReminderService.swift
// 按企划书 §5.3 预约当天的提醒。强提醒分三层：AlarmKit 闹钟 / 时效性通知 / 普通通知（加连环提醒）。
// iOS 单个 App 最多 64 条待发通知，所以只预约当天，按时间顺序排到 60 条为止。
import Foundation
import UserNotifications
import AlarmKit
import SwiftUI

/// 强提醒走哪一层；第 0 天真机验证后在设置里确定。
enum DSAlertTier: String, CaseIterable, Sendable {
    case alarmKit       // ① 系统闹钟
    case timeSensitive  // ② 时效性通知
    case standard       // ③ 普通通知（需把 App 加入勿扰允许名单）

    static let storageKey = "ds.alertTier"
    static var current: DSAlertTier {
        // 免费账号下 AlarmKit 可用，普通通知在勿扰下被折叠 → 默认走闹钟
        get { DSAlertTier(rawValue: UserDefaults.standard.string(forKey: storageKey) ?? "") ?? .alarmKit }
        set { UserDefaults.standard.set(newValue.rawValue, forKey: storageKey) }
    }
}

/// 预约提醒所需的最少信息（与 SwiftData 解耦）。
struct DSReminderItem: Sendable, Hashable {
    var id: String
    var title: String
    var kind: ItemKind
    var start: Date?
    var end: Date?
    var place: PlaceKind
    var strongAlert: Bool
    var done: Bool
}

struct DSAlarmMetadata: AlarmMetadata {}

/// 一条待预约的通知（纯数据，方便测试排程策略）。
struct DSPlannedNotification: Sendable, Hashable {
    var id: String
    var fireDate: Date
    var title: String
    var body: String
    var strong: Bool        // 强提醒（按层级决定闹钟或时效性）
    /// 对应的项目；有值时通知带「签到 / 完成」按钮（手表上也能直接点）
    var itemId: String? = nil
    var category: String? = nil
}

@MainActor
enum ReminderService {
    static let prefix = "ds."
    static let limit = 60
    private static let alarmMapKey = "ds.alarmIds"

    // MARK: - 排程策略（纯函数）

    static func plan(items: [DSReminderItem], day: Date, now: Date, calendar: Calendar,
                     nextMorning: Date?) -> [DSPlannedNotification] {
        var list: [DSPlannedNotification] = []
        var current: DSReminderItem?   // 正在排的项目：它的提醒都带操作按钮
        func add(_ id: String, _ date: Date?, _ copy: (title: String, body: String), strong: Bool = false) {
            guard let date, date > now else { return }
            list.append(DSPlannedNotification(id: prefix + id, fireDate: date, title: copy.title, body: copy.body,
                                              strong: strong, itemId: current?.id,
                                              category: current.map { DSNotificationActions.category(for: $0.kind) }))
        }
        func minutes(_ m: Int, from date: Date?) -> Date? { date.map { $0.addingTimeInterval(TimeInterval(m * 60)) } }
        let placeName: (PlaceKind) -> String = { $0.title }

        for item in items where !item.done {
            current = item
            let key = item.id
            switch item.kind {
            case .classSession, .exam, .studySlot, .gym:
                add("\(key).pre", minutes(-10, from: item.start), DSCopy.preStart(item: item.title, minutes: 10))
                add("\(key).start", item.start, DSCopy.start(item: item.title, place: placeName(item.place)), strong: item.strongAlert)
                // 5、10 分钟：还在准时窗口内；16 分钟：刚过 15 分钟准时线（文案与 checkInMinutes 对应）
                for (n, offset) in [(1, 5), (2, 10), (3, 16)] {
                    add("\(key).nag\(n)", minutes(offset, from: item.start), DSCopy.checkInNag(item: item.title, times: n))
                }
            case .studyTask:
                add("\(key).start", item.start, DSCopy.start(item: item.title, place: placeName(item.place)))
                add("\(key).nag1", minutes(5, from: item.start), DSCopy.focusNag(item: item.title, times: 1))
                add("\(key).deadline", minutes(20, from: item.end), DSCopy.deadline(item: item.title, minutesLeft: 10))
            case .weekly:
                if item.start != nil {
                    add("\(key).start", item.start, DSCopy.start(item: item.title, place: placeName(item.place)))
                    add("\(key).deadline", minutes(20, from: item.end), DSCopy.deadline(item: item.title, minutesLeft: 10))
                }
            case .wordsTask, .notice:
                break
            }
        }

        current = nil
        // 时间顺序取前 N 条，给固定的三条留位置
        list.sort { $0.fireDate < $1.fireDate }
        list = Array(list.prefix(limit - 3))

        let pending = items.filter { !$0.done && $0.kind != .notice }.map(\.title)
        if !pending.isEmpty {
            add("night", calendar.date(bySettingHour: 21, minute: 30, second: 0, of: day),
                DSCopy.nightWarning(pending: pending))
        }
        add("report", calendar.date(bySettingHour: 23, minute: 0, second: 0, of: day),
            (title: "今日日报", body: "打开 DailyScore 查看今天的得分。"))
        // 闹钟档位下早间提醒由每日重复闹钟负责（ensureMorningAlarm），这里只发一条通知作补充
        add("morning", nextMorning, DSCopy.morningConfirm())
        return list.sorted { $0.fireDate < $1.fireDate }
    }

    // MARK: - 预约 / 取消

    /// 清掉旧的再全部重排；早间锁定计划、导入新数据、打卡后都调用。
    static func reschedule(items: [DSReminderItem], day: Date, calendar: Calendar,
                           morningHour: Int = 8) async {
        let nextMorning = calendar.date(byAdding: .day, value: 1, to: day)
            .flatMap { calendar.date(bySettingHour: morningHour, minute: 0, second: 0, of: $0) }
        let planned = plan(items: items, day: day, now: .now, calendar: calendar, nextMorning: nextMorning)
        await cancelAll()
        let tier = DSAlertTier.current
        let quiet = DSQuietMode.load()
        for note in planned {
            switch delivery(for: note, tier: tier, quiet: quiet) {
            case .alarm:
                if await scheduleAlarm(note) { continue }
                await scheduleNotification(note, level: .timeSensitive)
            case .timeSensitive: await scheduleNotification(note, level: .timeSensitive)
            case .normal: await scheduleNotification(note, level: .active)
            case .silent: await scheduleNotification(note, level: .passive)
            }
        }
    }

    /// 一条提醒怎么送达。落在免打扰时段里的一律静默（不响、不震、不亮屏，只进通知中心）。
    enum Delivery: Equatable { case alarm, timeSensitive, normal, silent }

    static func delivery(for note: DSPlannedNotification, tier: DSAlertTier, quiet: [DSQuietWindow]) -> Delivery {
        if DSQuietMode.isQuiet(at: note.fireDate, in: quiet) { return .silent }
        guard note.strong else { return .normal }
        switch tier {
        case .alarmKit: return .alarm
        case .timeSensitive: return .timeSensitive
        case .standard: return .normal
        }
    }

    /// 某项完成后取消它剩下的提醒（不影响其他项）。stage 传 "nag" 时只取消催促类。
    static func cancel(itemId: String, stage: String = "") async {
        let match = prefix + itemId + "." + stage
        let center = UNUserNotificationCenter.current()
        let ids = await center.pendingNotificationRequests().map(\.identifier)
            .filter { $0.hasPrefix(match) }
        center.removePendingNotificationRequests(withIdentifiers: ids)
        var map = alarmMap
        for (key, uuid) in map where key.hasPrefix(match) {
            try? AlarmManager.shared.cancel(id: uuid)
            map[key] = nil
        }
        alarmMap = map
    }

    static func cancelAll() async {
        let center = UNUserNotificationCenter.current()
        let ids = await center.pendingNotificationRequests().map(\.identifier).filter { $0.hasPrefix(prefix) }
        center.removePendingNotificationRequests(withIdentifiers: ids)
        for uuid in alarmMap.values { try? AlarmManager.shared.cancel(id: uuid) }
        alarmMap = [:]
    }

    // MARK: - 每天早上的重复闹钟

    private static let morningAlarmKey = "ds.morningAlarm"
    private static let morningOnceKey = "ds.morningAlarmOnce"

    /// 早上的闹钟怎么排：接下来 days 天的早上都不在免打扰里 → nil（用每天重复的闹钟）；
    /// 有被挡住的 → 返回没被挡住的那几天，各排一次单次闹钟（被挡住的那天不响）。
    static func morningOnceDates(now: Date, hour: Int, minute: Int, quiet: [DSQuietWindow],
                                 calendar: Calendar, days: Int = 7) -> [Date]? {
        let start = calendar.startOfDay(for: now)
        let times = (0...days).compactMap { offset -> Date? in
            calendar.date(byAdding: .day, value: offset, to: start)
                .flatMap { calendar.date(bySettingHour: hour, minute: minute, second: 0, of: $0) }
        }
        .filter { $0 > now }
        .prefix(days)
        guard times.contains(where: { DSQuietMode.isQuiet(at: $0, in: quiet) }) else { return nil }
        return times.filter { !DSQuietMode.isQuiet(at: $0, in: quiet) }
    }

    /// 每天固定时间响一次的系统闹钟（不依赖当天是否打开过 App）。重复调用只保留一个。
    /// 免打扰挡住某天早上时，换成接下来几天的单次闹钟；免打扰过去后再打开 App 就换回重复闹钟。
    @discardableResult
    static func ensureMorningAlarm(hour: Int = 8, minute: Int = 0) async -> Bool {
        guard DSAlertTier.current == .alarmKit,
              AlarmManager.shared.authorizationState == .authorized else { return false }
        if let once = morningOnceDates(now: .now, hour: hour, minute: minute, quiet: DSQuietMode.load(),
                                       calendar: .current) {
            return await scheduleMorningOnce(once)
        }
        cancelMorningOnce()
        let tag = "\(hour):\(minute)"
        if let saved = UserDefaults.standard.string(forKey: morningAlarmKey),
           saved.hasPrefix(tag + "|"),
           let uuid = UUID(uuidString: String(saved.dropFirst(tag.count + 1))),
           (try? AlarmManager.shared.alarms.contains { $0.id == uuid }) == true {
            return true
        }
        if let saved = UserDefaults.standard.string(forKey: morningAlarmKey),
           let old = saved.split(separator: "|").last.flatMap({ UUID(uuidString: String($0)) }) {
            try? AlarmManager.shared.cancel(id: old)
        }
        let attributes = morningAttributes
        let schedule = Alarm.Schedule.relative(.init(
            time: .init(hour: hour, minute: minute),
            repeats: .weekly([.monday, .tuesday, .wednesday, .thursday, .friday, .saturday, .sunday])
        ))
        let uuid = UUID()
        do {
            _ = try await AlarmManager.shared.schedule(
                id: uuid,
                configuration: .init(schedule: schedule, attributes: attributes)
            )
            UserDefaults.standard.set(tag + "|" + uuid.uuidString, forKey: morningAlarmKey)
            return true
        } catch {
            return false
        }
    }

    private static var morningAttributes: AlarmAttributes<DSAlarmMetadata> {
        let alert = AlarmPresentation.Alert(
            title: "确认今日计划",
            stopButton: AlarmButton(text: "去确认", textColor: .white, systemImageName: "sunrise.fill")
        )
        return AlarmAttributes<DSAlarmMetadata>(presentation: AlarmPresentation(alert: alert), tintColor: .orange)
    }

    /// 免打扰挡住了某天早上：停掉重复闹钟，改排单次闹钟（同样的几天已经排好就不动）
    private static func scheduleMorningOnce(_ dates: [Date]) async -> Bool {
        let wanted = dates.map { String(Int($0.timeIntervalSince1970)) }
        let saved = UserDefaults.standard.stringArray(forKey: morningOnceKey) ?? []
        let existing = Set((try? AlarmManager.shared.alarms.map(\.id)) ?? [])
        if saved.map({ $0.split(separator: "|").first.map(String.init) ?? "" }) == wanted,
           saved.allSatisfy({ entry in
               entry.split(separator: "|").last.flatMap { UUID(uuidString: String($0)) }.map(existing.contains) ?? false
           }) {
            return true
        }
        if let saved = UserDefaults.standard.string(forKey: morningAlarmKey),
           let old = saved.split(separator: "|").last.flatMap({ UUID(uuidString: String($0)) }) {
            try? AlarmManager.shared.cancel(id: old)
        }
        UserDefaults.standard.removeObject(forKey: morningAlarmKey)
        cancelMorningOnce()
        var entries: [String] = []
        for (date, key) in zip(dates, wanted) {
            let uuid = UUID()
            let config = AlarmManager.AlarmConfiguration<DSAlarmMetadata>(schedule: .fixed(date), attributes: morningAttributes)
            if (try? await AlarmManager.shared.schedule(id: uuid, configuration: config)) != nil {
                entries.append(key + "|" + uuid.uuidString)
            }
        }
        UserDefaults.standard.set(entries, forKey: morningOnceKey)
        return !entries.isEmpty
    }

    private static func cancelMorningOnce() {
        for entry in UserDefaults.standard.stringArray(forKey: morningOnceKey) ?? [] {
            if let uuid = entry.split(separator: "|").last.flatMap({ UUID(uuidString: String($0)) }) {
                try? AlarmManager.shared.cancel(id: uuid)
            }
        }
        UserDefaults.standard.removeObject(forKey: morningOnceKey)
    }

    // MARK: - 底层

    /// level 为 .passive 时是免打扰里的静默通知：没有声音、不震动、不亮屏，只进通知中心
    private static func scheduleNotification(_ note: DSPlannedNotification,
                                             level: UNNotificationInterruptionLevel) async {
        let content = UNMutableNotificationContent()
        content.title = note.title
        content.body = note.body
        content.sound = level == .passive ? nil : .default
        content.interruptionLevel = level
        if let itemId = note.itemId, let category = note.category {
            content.categoryIdentifier = category
            content.userInfo = [DSNotificationActions.itemKey: itemId]
        }
        let comps = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute, .second], from: note.fireDate)
        let trigger = UNCalendarNotificationTrigger(dateMatching: comps, repeats: false)
        try? await UNUserNotificationCenter.current()
            .add(UNNotificationRequest(identifier: note.id, content: content, trigger: trigger))
    }

    /// 成功返回 true；失败（未授权、免费账号不可用等）时由调用方退回通知。
    private static func scheduleAlarm(_ note: DSPlannedNotification) async -> Bool {
        guard AlarmManager.shared.authorizationState == .authorized else { return false }
        let alert = AlarmPresentation.Alert(
            title: LocalizedStringResource(stringLiteral: note.title),
            stopButton: AlarmButton(text: "知道了", textColor: .white, systemImageName: "checkmark")
        )
        let attributes = AlarmAttributes<DSAlarmMetadata>(presentation: AlarmPresentation(alert: alert), tintColor: .red)
        let config = AlarmManager.AlarmConfiguration<DSAlarmMetadata>(schedule: .fixed(note.fireDate), attributes: attributes)
        let uuid = UUID()
        do {
            _ = try await AlarmManager.shared.schedule(id: uuid, configuration: config)
            alarmMap[note.id] = uuid
            return true
        } catch {
            return false
        }
    }

    private static var alarmMap: [String: UUID] {
        get {
            let raw = UserDefaults.standard.dictionary(forKey: alarmMapKey) as? [String: String] ?? [:]
            return raw.compactMapValues(UUID.init(uuidString:))
        }
        set {
            UserDefaults.standard.set(newValue.mapValues(\.uuidString), forKey: alarmMapKey)
        }
    }
}
