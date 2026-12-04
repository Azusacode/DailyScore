// DailyScore/Services/DayHealth.swift
// 健康数据接入每日流程：读取作息写入当天记录（手动填写优先）、健身自动核验候选。
import Foundation
import SwiftData

@MainActor
extension DayLifecycle {

    /// 从「健康」刷新当天作息。手动填写过的不覆盖。返回当天健康概览供界面显示。
    @discardableResult
    static func refreshHealth(_ record: DayRecord, context: ModelContext, calendar: Calendar) async -> DSHealthDay {
        let health = await HealthService.day(record.date, calendar: calendar)
        if record.sleepSource != "manual", health.hasSleep,
           record.sleepStart != health.sleepStart || record.asleepMinutes != health.asleepMinutes {
            record.sleepStart = health.sleepStart
            record.sleepEnd = health.sleepEnd
            record.asleepMinutes = health.asleepMinutes
            record.sleepSource = "health"
            try? context.save()
            didChange(record, calendar: calendar)
        }
        return health
    }

    /// 手动填写入睡和起床时间（没戴手表时用）。end 早于 start 时视为跨过了午夜。
    static func setManualSleep(_ record: DayRecord, start: Date, end: Date, context: ModelContext, calendar: Calendar) {
        var end = end
        if end <= start { end = calendar.date(byAdding: .day, value: 1, to: end) ?? end }
        record.sleepStart = start
        record.sleepEnd = end
        record.asleepMinutes = Int(end.timeIntervalSince(start) / 60)
        record.sleepSource = "manual"
        try? context.save()
        didChange(record, calendar: calendar)
    }

    /// 清除手动填写，下次刷新时改用「健康」数据
    static func clearManualSleep(_ record: DayRecord, context: ModelContext) {
        record.sleepStart = nil; record.sleepEnd = nil; record.asleepMinutes = nil; record.sleepSource = nil
        try? context.save()
        didChange(record)
    }

    /// 健身项目与体能训练记录重叠 ≥20 分钟时，返回可一键完成的候选（界面显示「检测到 xx 训练，一键打卡」）
    static func gymCandidates(_ record: DayRecord, health: DSHealthDay) -> [(item: PlannedItem, workout: DSHealthDay.Workout)] {
        orderedItems(record).compactMap { item in
            guard item.kind == .gym, item.included, item.status != .done, item.status != .skipped,
                  let start = item.start, let end = item.end,
                  let workout = HealthService.workout(overlapping: start, end, in: health) else { return nil }
            return (item, workout)
        }
    }

    /// 按体能训练记录完成健身：完成时间 = 训练结束时间（不晚于现在），地点照常定位判定
    static func completeGym(_ item: PlannedItem, with workout: DSHealthDay.Workout, context: ModelContext) async {
        await complete(item, now: min(workout.end, .now), context: context)
    }
}
