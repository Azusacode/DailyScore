// DailyScore/Services/DayPlanning.swift
// 提前规划：周视图里查看、编辑未来几天的计划，把项目复制到别的天。
// 规则：
// - 未来的天用网页排程生成（today 传真实的今天，和网页的「预览未来」一致），生成后就和今天一样可以增删改、调权重。
// - 只有「今天」能锁定、签到、计时、完成；未来的天只能编辑。过去的天只读。
// - 复制出来的项目都是自建项目（u:），不能复制的类型（课程、考试、自习时段）复制后变成「固定事项」。
// - 导入新的网页数据时，未锁定的天按新数据重排，但自建 / 复制来的项目保留。
import Foundation
import CryptoKit
import SwiftData

enum DSDayRole: Sendable, Equatable {
    case past, today, future
}

@MainActor
extension DayLifecycle {

    /// 周视图可以看的范围：今天往前 7 天、往后 21 天
    static let planningPastDays = 7
    static let planningFutureDays = 21

    static func role(of date: Date, now: Date = .now, calendar: Calendar) -> DSDayRole {
        let day = calendar.startOfDay(for: date), today = calendar.startOfDay(for: now)
        if day < today { return .past }
        return day == today ? .today : .future
    }

    /// 能不能编辑这一天（今天和未来可以，过去只读）
    static func canPlan(_ record: DayRecord, now: Date = .now, calendar: Calendar) -> Bool {
        role(of: record.date, now: now, calendar: calendar) != .past
    }

    /// 能不能对这一天打卡（签到 / 计时 / 完成）：只有今天
    static func canCheckIn(_ record: DayRecord, now: Date = .now, calendar: Calendar) -> Bool {
        role(of: record.date, now: now, calendar: calendar) == .today
    }

    /// 某一周（含 date 的那一周，周一开始）的 7 个日期
    static func weekDays(containing date: Date, calendar: Calendar) -> [Date] {
        var cal = calendar
        cal.firstWeekday = 2
        let start = cal.dateInterval(of: .weekOfYear, for: date)?.start ?? cal.startOfDay(for: date)
        return (0..<7).compactMap { cal.date(byAdding: .day, value: $0, to: start) }
    }

    /// 周视图用：取某天；过去的天没有记录就返回 nil（不补生成），今天和未来没有就生成。
    static func dayForPlanning(_ date: Date, now: Date = .now, context: ModelContext,
                               calendar: Calendar) throws -> DayRecord? {
        let day = calendar.startOfDay(for: date)
        if let existing = try fetchDay(day, context: context) { return existing }
        guard role(of: day, now: now, calendar: calendar) != .past else { return nil }
        let limit = calendar.date(byAdding: .day, value: planningFutureDays, to: calendar.startOfDay(for: now))!
        guard day <= limit else { return nil }
        return try ensureDay(day, today: now, context: context, calendar: calendar)
    }

    // MARK: 复制

    /// 把一个项目复制到其他天（自动生成那些天的计划）。时间保持同一钟点；同一天已有同名同时间的项目就跳过。
    /// 返回实际复制的天数。过去的天、导引项目、提示不复制。
    @discardableResult
    static func copyItem(_ item: PlannedItem, to dates: [Date], now: Date = .now,
                         context: ModelContext, calendar: Calendar) throws -> Int {
        guard item.kind != .notice, !isTutorial(item) else { return 0 }
        let kind = DSItemDraft.allowedKinds.contains(item.kind) ? item.kind : .weekly
        var copied = 0
        for date in Set(dates.map { calendar.startOfDay(for: $0) }).sorted() {
            guard role(of: date, now: now, calendar: calendar) != .past,
                  let record = try dayForPlanning(date, now: now, context: context, calendar: calendar) else { continue }
            if record.date == item.day?.date { continue }
            let start = shift(item.start, to: date, calendar: calendar)
            let end = shift(item.end, to: date, calendar: calendar)
            if record.items.contains(where: { $0.title == item.title && $0.start == start }) { continue }
            let plan = PlanItem(
                id: customPrefix + UUID().uuidString,
                title: item.title, kind: kind,
                start: kind == .wordsTask ? nil : start, end: kind == .wordsTask ? nil : end,
                place: item.place,
                weight: clampWeight(item.weight),
                estMinutes: kind == .studyTask ? (item.estMinutes ?? minutesBetween(start, end) ?? 30) : nil,
                track: kind == .studyTask ? (item.track ?? "my") : nil,
                strongAlert: false
            )
            record.items.append(PlannedItem(from: plan))
            try context.save()
            didChange(record, calendar: calendar)
            if role(of: date, now: now, calendar: calendar) == .today {
                let items = reminderItems(record), day = record.date
                Task { await ReminderService.reschedule(items: items, day: day, calendar: calendar) }
            }
            copied += 1
        }
        return copied
    }

    // MARK: 导入新数据后重排（保留自建项目）

    /// 未锁定的天按最新网页数据重新生成，自建 / 复制来的项目原样保留。已锁定的不动。
    /// 原地替换网页排的项目，不删 DayRecord 本身（今日页手里还拿着这条记录，删掉会访问到已删除的对象）。
    static func regenerateKeepingCustom(_ record: DayRecord, now: Date = .now,
                                        context: ModelContext, calendar: Calendar,
                                        bridge: () throws -> PlannerBridge = { try PlannerBridge.load() }) throws -> DayRecord {
        guard record.planLockedAt == nil else { return record }
        let day = record.date
        let planToday = min(calendar.startOfDay(for: now), day)
        var planner = try bridge()
        planner.appTaskDone = appTaskDone(context: context, calendar: calendar)
        let plan = try planner.dayPlan(for: day, today: planToday, calendar: calendar)
        let old = record.items.filter { !isCustom($0) && !isTutorial($0) }
        // 早间确认里取消勾选的（不计入）重排后保持不计入
        let excluded = Set(old.filter { !$0.included }.map(\.itemId))
        record.items.removeAll { !isCustom($0) && !isTutorial($0) }
        old.forEach(context.delete)
        // 用户删掉的项目不再加回来
        let deleted = Set(record.deletedItemIds)
        let fresh = plan.items.filter { !deleted.contains($0.id) }.map { PlannedItem(from: $0) }
        for item in fresh where plan.doneIds.contains(item.itemId) { item.status = .done }
        for item in fresh where excluded.contains(item.itemId) { item.included = false }
        record.items.append(contentsOf: fresh)
        record.suggestedWeight = plan.items.filter { $0.kind != .notice && !deleted.contains($0.id) }.reduce(0) { $0 + $1.weight }
        try context.save()
        didChange(record, calendar: calendar)
        return record
    }

    /// 导入后：今天和所有已生成的未来的天都重排。返回重排的天数。
    @discardableResult
    static func regenerateUpcoming(now: Date = .now, context: ModelContext, calendar: Calendar) throws -> Int {
        let today = calendar.startOfDay(for: now)
        let records = try context.fetch(FetchDescriptor<DayRecord>(predicate: #Predicate { $0.date >= today }))
        var count = 0
        for record in records where record.planLockedAt == nil {
            _ = try regenerateKeepingCustom(record, now: now, context: context, calendar: calendar)
            count += 1
        }
        return count
    }

    /// 只重排今天以后（不含今天）已生成、没锁定的天。完成网页任务后调用。
    static func regenerateFuture(after now: Date, context: ModelContext, calendar: Calendar) throws -> Int {
        let tomorrow = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: now)) ?? now
        let records = try context.fetch(FetchDescriptor<DayRecord>(predicate: #Predicate { $0.date >= tomorrow }))
        var count = 0
        for record in records where record.planLockedAt == nil {
            _ = try regenerateKeepingCustom(record, now: now, context: context, calendar: calendar)
            count += 1
        }
        return count
    }

    // MARK: 内置计划更新

    static let bundledPlanKey = "ds.bundledPlanHash"

    /// 应用自带的 planner_snapshot.json 变了（且用户没有导入自己的快照）时，重新生成没锁定的今天和以后。
    /// 返回重新生成的天数；没变化返回 0。
    static func refreshIfBundledPlanChanged(now: Date = .now, context: ModelContext, calendar: Calendar,
                                            bundle: Bundle = .main, defaults: UserDefaults = .standard) throws -> Int {
        guard !FileManager.default.fileExists(atPath: PlannerBridge.importedSnapshotURL.path),
              let url = bundle.url(forResource: "planner_snapshot", withExtension: "json"),
              let data = try? Data(contentsOf: url) else { return 0 }
        let hash = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        let old = defaults.string(forKey: bundledPlanKey)
        defaults.set(hash, forKey: bundledPlanKey)
        guard let old, old != hash else { return 0 }   // 第一次只记下来
        return try regenerateUpcoming(now: now, context: context, calendar: calendar)
    }

    // MARK: 提醒：提前生成的天到了当天也要排提醒

    static let remindersDayKey = "ds.reminders.scheduledDay"

    /// 当天第一次打开（或日期变了）时调用：今天的提醒还没排就排一次。
    /// 以前只在「生成当天计划」时排提醒；提前规划后，当天的计划早就存在，必须另外判断。
    static func scheduleRemindersIfNeeded(_ record: DayRecord, calendar: Calendar,
                                          defaults: UserDefaults = .standard) -> Bool {
        let key = dayKey(record.date, calendar: calendar)
        guard defaults.string(forKey: remindersDayKey) != key else { return false }
        defaults.set(key, forKey: remindersDayKey)
        let items = reminderItems(record), day = record.date
        Task { await ReminderService.reschedule(items: items, day: day, calendar: calendar) }
        return true
    }

    static func dayKey(_ date: Date, calendar: Calendar) -> String {
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    // MARK: 内部

    private static func shift(_ time: Date?, to day: Date, calendar: Calendar) -> Date? {
        guard let time else { return nil }
        let c = calendar.dateComponents([.hour, .minute], from: time)
        return calendar.date(bySettingHour: c.hour ?? 0, minute: c.minute ?? 0, second: 0, of: day)
    }

    private static func minutesBetween(_ start: Date?, _ end: Date?) -> Int? {
        guard let start, let end else { return nil }
        return Int(end.timeIntervalSince(start) / 60)
    }
}
