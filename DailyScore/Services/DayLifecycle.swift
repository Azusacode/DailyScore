// DailyScore/Services/DayLifecycle.swift
// 一天的生命周期：生成计划 → 早间锁定 → 签到/计时/完成（带定位）→ 评分 → 结算。
// 视图只调用这里的方法，不直接碰排程、定位、通知。
import Foundation
import CoreLocation
import SwiftData

@MainActor
enum DayLifecycle {

    // MARK: - 生成

    /// 取某天的记录；没有就用网页排程生成一份（网页上已打钩的任务直接记为完成）。
    @discardableResult
    /// today：排程时的「今天」。生成未来的天要传真实的今天（网页预览未来也是这样排的）；不传就当作那一天本身。
    static func ensureDay(_ date: Date, today: Date? = nil, context: ModelContext, calendar: Calendar,
                          bridge: () throws -> PlannerBridge = { try PlannerBridge.load() }) throws -> DayRecord {
        let day = calendar.startOfDay(for: date)
        if let existing = try fetchDay(day, context: context) { return existing }
        let planToday = min(calendar.startOfDay(for: today ?? day), day)
        var planner = try bridge()
        planner.appTaskDone = appTaskDone(context: context, calendar: calendar)
        let plan = try planner.dayPlan(for: day, today: planToday, calendar: calendar)
        let record = DayRecord.make(date: day, plan: plan.items, calendar: calendar)
        for item in record.items where plan.doneIds.contains(item.itemId) {
            item.status = .done
        }
        context.insert(record)
        try context.save()
        didChange(record, calendar: calendar)
        return record
    }

    /// App 里已完成的网页任务（itemId "t:<taskId>"）→ 完成日期，用来告诉排程哪些已经做完
    static func appTaskDone(context: ModelContext, calendar: Calendar) -> [String: String] {
        let items = (try? context.fetch(FetchDescriptor<PlannedItem>())) ?? []
        var result: [String: String] = [:]
        for item in items where item.status == .done && item.itemId.hasPrefix("t:") {
            let taskId = String(item.itemId.dropFirst(2))
            let date = item.completedAt ?? item.day?.date ?? .now
            let key = dayKey(date, calendar: calendar)
            if let old = result[taskId], old <= key { continue }
            result[taskId] = key
        }
        // 设置里手动指定的英语单词进度（例如「还剩 134 天」）
        for (taskId, key) in DSIeltsWords.manualTaskDone(calendar: calendar) where result[taskId] == nil {
            result[taskId] = key
        }
        return result
    }

    static func fetchDay(_ day: Date, context: ModelContext) throws -> DayRecord? {
        var descriptor = FetchDescriptor<DayRecord>(predicate: #Predicate { $0.date == day })
        descriptor.fetchLimit = 1
        return try context.fetch(descriptor).first
    }

    /// 未锁定时可以按最新的网页数据重新生成（导入新快照后调用）。已锁定的不动；自建 / 复制来的项目保留。
    static func regenerateIfUnlocked(_ record: DayRecord, context: ModelContext, calendar: Calendar) throws -> DayRecord {
        try regenerateKeepingCustom(record, context: context, calendar: calendar)
    }

    // MARK: - 排序与评分（breakdown 与 orderedItems 一一对应）

    static func orderedItems(_ record: DayRecord) -> [PlannedItem] {
        record.items.sorted {
            ($0.start ?? .distantFuture, $0.itemId) < ($1.start ?? .distantFuture, $1.itemId)
        }
    }

    static func score(_ record: DayRecord, calendar: Calendar) -> (score: DayScore, items: [PlannedItem]) {
        let items = orderedItems(record)
        let input = ScoringDayInput(
            date: record.date,
            planLockedAt: record.planLockedAt,
            suggestedWeight: record.suggestedWeight,
            items: items.map(\.scoringInput),
            screenTimePenalty: record.screenTimePenalty,
            sleepStart: record.sleepStart,
            asleepMinutes: record.asleepMinutes
        )
        return (ScoringEngine.score(input, calendar: calendar), items)
    }

    // MARK: - 早间锁定

    static func lock(_ record: DayRecord, now: Date = .now, context: ModelContext, calendar: Calendar) async {
        guard record.planLockedAt == nil else { return }
        record.planLockedAt = now
        try? context.save()
        didChange(record, calendar: calendar)
        await ReminderService.reschedule(items: reminderItems(record), day: record.date, calendar: calendar)
    }

    // MARK: - 打卡

    /// 课程 / 自习时段 / 健身的签到，以及普通项目的完成。
    /// reportedLocation：别的设备（手表）打卡时测到的位置；有就直接用它判断地点，没有就由手机自己定位。
    static func complete(_ item: PlannedItem, now: Date = .now, reportedLocation: CLLocation? = nil,
                         context: ModelContext) async {
        guard item.status != .done else { return }
        if item.focusStartedAt != nil { stopFocus(item, now: now) }
        item.status = .done
        item.completedAt = now
        try? context.save()
        let match: LocationMatch
        if let reportedLocation {
            match = LocationService.match(reportedLocation, planned: item.place, places: places(context))
        } else {
            match = await LocationService.checkPlace(planned: item.place, places: places(context))
        }
        item.locationMatch = match
        try? context.save()
        didChange(item.day)
        let isPlannerTask = item.itemId.hasPrefix("t:")
        await ReminderService.cancel(itemId: item.itemId)
        // 做完了网页任务：已提前生成的以后几天要往后排（不然明天还是同一项）
        if isPlannerTask {
            _ = try? regenerateFuture(after: now, context: context, calendar: .current)
        }
    }

    static func startFocus(_ item: PlannedItem, now: Date = .now, context: ModelContext) {
        guard item.focusStartedAt == nil, item.status != .done else { return }
        item.focusStartedAt = now
        item.status = .inProgress
        try? context.save()
        didChange(item.day)
        let id = item.itemId
        Task { await ReminderService.cancel(itemId: id, stage: "nag") }
    }

    static func stopFocus(_ item: PlannedItem, now: Date = .now, context: ModelContext? = nil) {
        guard let started = item.focusStartedAt else { return }
        item.focusSeconds += max(0, Int(now.timeIntervalSince(started)))
        item.focusStartedAt = nil
        try? context?.save()
        if context != nil { didChange(item.day) }
    }

    // MARK: - 结算（23:59 或第二天打开时）

    static func settleIfNeeded(before today: Date, context: ModelContext, calendar: Calendar) {
        let start = calendar.startOfDay(for: today)
        let descriptor = FetchDescriptor<DayRecord>(predicate: #Predicate { $0.date < start && $0.finalScore == nil })
        guard let open = try? context.fetch(descriptor) else { return }
        for record in open {
            let end = calendar.date(bySettingHour: 23, minute: 59, second: 59, of: record.date) ?? record.date
            for item in record.items where item.focusStartedAt != nil { stopFocus(item, now: end) }
            record.finalScore = score(record, calendar: calendar).score.total
        }
        try? context.save()
    }

    // MARK: - 辅助

    static func reminderItems(_ record: DayRecord) -> [DSReminderItem] {
        orderedItems(record).filter { $0.included && !isTutorial($0) }.map {
            DSReminderItem(id: $0.itemId, title: $0.title, kind: $0.kind, start: $0.start, end: $0.end,
                           place: $0.place, strongAlert: $0.strongAlert, done: $0.status == .done)
        }
    }

    static func places(_ context: ModelContext) -> [DSPlaceValue] {
        let saved = (try? context.fetch(FetchDescriptor<SavedPlace>())) ?? []
        return saved.map { DSPlaceValue(kind: $0.kind, latitude: $0.latitude, longitude: $0.longitude, radius: $0.radius) }
    }
}
