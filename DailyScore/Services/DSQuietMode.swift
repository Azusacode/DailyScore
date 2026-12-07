// DailyScore/Services/DSQuietMode.swift
// 应用内免打扰：面试、考试时手动打开，这段时间 DailyScore 不发出声音、不震动。
// - 提醒照常进通知中心，但不响、不震、不亮屏（passive）；强提醒（系统闹钟）这段时间也改成静默通知
// - 每天早上的重复闹钟如果落在免打扰里，暂时换成单次闹钟、跳过被挡住的那天
// - 到时间自动结束（一次最多 24 小时），忘了关也不会错过之后的提醒
// - 也可以长按某一项「这段时间免打扰」，提前安排好
// iOS 的本地通知送达时不能再跑代码，所以响不响在预约时就决定：每次开关都按新的时段重排今天的提醒。
import Foundation
import SwiftData

struct DSQuietWindow: Codable, Hashable, Identifiable, Sendable {
    var id: String
    var start: Date
    var end: Date
    var title: String

    func contains(_ date: Date) -> Bool { date >= start && date < end }
    var isItem: Bool { id.hasPrefix(DSQuietMode.itemPrefix) }
}

struct DSQuietPreset: Hashable, Sendable {
    var title: String
    var end: Date
}

enum DSQuietMode {
    static let storageKey = "ds.quietWindows"
    static let manualId = "manual"
    static let itemPrefix = "item:"
    /// 手动开启一次最多 24 小时，防止忘了关、之后的提醒全没声音
    static let maxLength: TimeInterval = 24 * 3600

    // MARK: - 纯函数

    static func isQuiet(at date: Date, in windows: [DSQuietWindow]) -> Bool {
        windows.contains { $0.contains(date) }
    }

    /// 从 now 起连续免打扰到什么时候（几段首尾相接时算到最后一段结束）；现在不在免打扰里返回 nil
    static func quietUntil(_ now: Date, in windows: [DSQuietWindow]) -> Date? {
        guard isQuiet(at: now, in: windows) else { return nil }
        var end = now
        while let next = windows.filter({ $0.contains(end) }).map(\.end).max(), next > end {
            end = next
        }
        return end
    }

    /// 去掉已经结束的，按开始时间排
    static func pruned(_ windows: [DSQuietWindow], now: Date) -> [DSQuietWindow] {
        windows.filter { $0.end > now && $0.end > $0.start }.sorted { ($0.start, $0.id) < ($1.start, $1.id) }
    }

    /// 现在开始免打扰到 end（替换掉之前手动开的那段）
    static func startingNow(_ windows: [DSQuietWindow], until end: Date, now: Date) -> [DSQuietWindow] {
        let capped = min(end, now.addingTimeInterval(maxLength))
        var list = windows.filter { $0.id != manualId }
        if capped > now {
            list.append(DSQuietWindow(id: manualId, start: now, end: capped, title: "手动开启"))
        }
        return pruned(list, now: now)
    }

    /// 结束现在的免打扰：正在生效的时段都去掉（包括按项目安排的）；以后的时段保留
    static func stopping(_ windows: [DSQuietWindow], now: Date) -> [DSQuietWindow] {
        pruned(windows.filter { !$0.contains(now) }, now: now)
    }

    /// 某一项的时段（开始到结束）；没有时间、已经结束的返回 nil
    static func itemWindow(itemId: String, title: String, start: Date?, end: Date?, now: Date) -> DSQuietWindow? {
        guard let start, let end, end > start, end > now else { return nil }
        return DSQuietWindow(id: itemPrefix + itemId, start: start, end: end, title: title)
    }

    /// 有就去掉，没有就加上
    static func toggling(_ windows: [DSQuietWindow], _ window: DSQuietWindow, now: Date) -> [DSQuietWindow] {
        if windows.contains(where: { $0.id == window.id }) {
            return pruned(windows.filter { $0.id != window.id }, now: now)
        }
        return pruned(windows + [window], now: now)
    }

    /// 快捷选项：1 / 2 / 3 小时、到今天结束（离午夜不到 3 小时就不重复给）
    static func presets(now: Date, calendar: Calendar) -> [DSQuietPreset] {
        var list = [1, 2, 3].map { DSQuietPreset(title: "\($0) 小时", end: now.addingTimeInterval(TimeInterval($0 * 3600))) }
        if let midnight = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: now)),
           midnight.timeIntervalSince(now) > 3 * 3600 {
            list.append(DSQuietPreset(title: "到今天结束", end: midnight))
        }
        return list
    }

    // MARK: - 存取

    static func decode(_ data: Data) -> [DSQuietWindow] {
        guard !data.isEmpty else { return [] }
        return (try? JSONDecoder().decode([DSQuietWindow].self, from: data)) ?? []
    }

    static func load(now: Date = .now, defaults: UserDefaults = .standard) -> [DSQuietWindow] {
        pruned(decode(defaults.data(forKey: storageKey) ?? Data()), now: now)
    }

    static func save(_ windows: [DSQuietWindow], defaults: UserDefaults = .standard) {
        let data = (try? JSONEncoder().encode(windows)) ?? Data()
        defaults.set(data, forKey: storageKey)
    }

    static func isQuietNow(defaults: UserDefaults = .standard) -> Bool {
        let now = Date.now
        return isQuiet(at: now, in: load(now: now, defaults: defaults))
    }

    // MARK: - 生效

    /// 改时段 → 保存 → 按新时段重排今天的提醒和早上的闹钟
    @MainActor
    static func update(context: ModelContext, calendar: Calendar, now: Date = .now,
                       _ change: ([DSQuietWindow]) -> [DSQuietWindow]) {
        save(change(load(now: now)))
        Task { await applyToReminders(context: context, calendar: calendar) }
    }

    @MainActor
    static func applyToReminders(context: ModelContext, calendar: Calendar) async {
        if let today = try? DayLifecycle.fetchDay(calendar.startOfDay(for: .now), context: context) {
            await ReminderService.reschedule(items: DayLifecycle.reminderItems(today), day: today.date, calendar: calendar)
        }
        await ReminderService.ensureMorningAlarm()
    }
}
