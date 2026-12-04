// DailyScore/Services/DSIelts.swift
// 英语单词进度：总共多少天、今天第几天、还剩几天。
// 数据来自 tracks.json 的 ielts（总词数、每天词数），完成情况 = 网页快照 taskDone + App 里打的勾 + 手动设定的「今天是第几天」。
// 公开版的 ielts 词数为 0：hasPlan 为 false，界面隐藏英语单词相关内容。
import Foundation
import SwiftData

struct DSIeltsProgress: Sendable, Equatable {
    var totalWords: Int
    var dailyWords: Int
    /// 已经背完的天数（第 1～doneDays 天）
    var doneDays: Int

    var totalDays: Int { dailyWords > 0 ? Int((Double(totalWords) / Double(dailyWords)).rounded(.up)) : 0 }
    /// 今天要背第几天（全部背完时等于 totalDays）
    var currentDay: Int { min(doneDays + 1, max(totalDays, 1)) }
    /// 还剩几天（含今天）
    var remainingDays: Int { max(totalDays - doneDays, 0) }
    var learnedWords: Int { min(doneDays * dailyWords, totalWords) }
    var finished: Bool { totalDays > 0 && doneDays >= totalDays }
    var fraction: Double { totalDays > 0 ? Double(doneDays) / Double(totalDays) : 0 }
}

@MainActor
enum DSIeltsWords {
    /// 手动设定「已经背完到第几天」（UserDefaults），合并进排程的完成记录
    static let doneThroughKey = "ds.ielts.doneThrough"

    /// tracks.json 里的总词数、每天词数（公开版为 0）
    static func plan(bundle: Bundle = .main) -> (words: Int, daily: Int) {
        guard let bridge = try? PlannerBridge.load(bundle: bundle),
              let root = (try? JSONSerialization.jsonObject(with: bridge.tracks)) as? [String: Any],
              let ielts = root["ielts"] as? [String: Any] else { return (0, 0) }
        return ((ielts["words"] as? NSNumber)?.intValue ?? 0, (ielts["daily"] as? NSNumber)?.intValue ?? 0)
    }

    static var hasPlan: Bool { plan().daily > 0 }

    /// 已背完的天数：iw:1…iw:n 连续完成的最大 n（网页记录、App 打勾、手动设定取最大）
    static func progress(context: ModelContext, calendar: Calendar, defaults: UserDefaults = .standard) -> DSIeltsProgress {
        let (words, daily) = plan()
        var done = Set<Int>()
        if let bridge = try? PlannerBridge.load(),
           let snapshot = try? PlannerSnapshot.load(from: bridge.snapshot) {
            for key in snapshot.taskDone.keys { if let n = dayNumber(key) { done.insert(n) } }
        }
        for key in DayLifecycle.appTaskDone(context: context, calendar: calendar).keys {
            if let n = dayNumber(key) { done.insert(n) }
        }
        let manual = defaults.integer(forKey: doneThroughKey)
        if manual > 0 { done.formUnion(1...manual) }
        var n = 0
        while done.contains(n + 1) { n += 1 }
        return DSIeltsProgress(totalWords: words, dailyWords: daily, doneDays: n)
    }

    /// 设定「今天背第几天」（例如还剩 134 天 → 第 8 天）。之后重排今天（未锁定时）和以后的天。
    static func setCurrentDay(_ day: Int, context: ModelContext, calendar: Calendar, defaults: UserDefaults = .standard) {
        defaults.set(max(day - 1, 0), forKey: doneThroughKey)
        _ = try? DayLifecycle.regenerateUpcoming(context: context, calendar: calendar)
    }

    /// 手动设定转成排程用的完成记录（iw:1…iw:n → 昨天完成）
    static func manualTaskDone(now: Date = .now, calendar: Calendar, defaults: UserDefaults = .standard) -> [String: String] {
        let n = defaults.integer(forKey: doneThroughKey)
        guard n > 0 else { return [:] }
        let yesterday = calendar.date(byAdding: .day, value: -1, to: calendar.startOfDay(for: now)) ?? now
        let key = DayLifecycle.dayKey(yesterday, calendar: calendar)
        return Dictionary(uniqueKeysWithValues: (1...n).map { ("iw:\($0)", key) })
    }

    static func dayNumber(_ taskId: String) -> Int? {
        guard taskId.hasPrefix("iw:") else { return nil }
        return Int(taskId.dropFirst(3))
    }
}
