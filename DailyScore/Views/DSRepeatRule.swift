// DailyScore/Views/DSRepeatRule.swift
// 自建项目的「重复」：把这一项复制到之后几天的规则。
// 日期的计算是纯函数，方便测试；真正复制仍由 DayLifecycle.copyItem 完成（它会跳过过去和超过 21 天的天）。
import Foundation

/// 重复方式。
enum DSRepeatKind: String, CaseIterable, Identifiable, Sendable {
    case none
    case daily
    case weekdays
    case weekly

    var id: String { rawValue }

    var title: String {
        switch self {
        case .none: return "不重复"
        case .daily: return "每天"
        case .weekdays: return "工作日"
        case .weekly: return "每周"
        }
    }
}

/// 重复规则：从某天起、到某天为止，要复制到哪些天。
struct DSRepeatRule: Equatable, Sendable {
    var kind: DSRepeatKind = .none
    /// 周一 = 0 … 周日 = 6（和 DSMonthMarks 的 weekday、网页快照里 rule.days 一致）
    var weekdays: Set<Int> = []
    /// 到哪天为止（当天 00:00）；nil 表示没有设置结束日
    var endDay: Date?

    /// 周一到周日的中文简称
    static let weekdayTitles = ["一", "二", "三", "四", "五", "六", "日"]

    /// 默认重复 4 周
    static let defaultWeeks = 4

    /// 周一 = 0 … 周日 = 6
    static func mondayBasedWeekday(_ date: Date, calendar: Calendar) -> Int {
        (calendar.component(.weekday, from: date) + 5) % 7
    }

    static func isWorkday(_ index: Int) -> Bool {
        (0...4).contains(index)
    }

    /// 规则对应的「周几」显示文字。
    static func weekdayTitle(_ index: Int) -> String {
        "周" + weekdayTitles[min(max(index, 0), 6)]
    }

    /// 需要复制到的日期（含起始当天；起始当天由 copyItem 自己跳过）。
    /// 超过 endDay 的天不返回；最多按 366 天封顶，避免异常输入导致死循环。
    func dates(starting start: Date, calendar: Calendar) -> [Date] {
        guard kind != .none, let endDay else { return [] }
        let startDay = calendar.startOfDay(for: start)
        let end = calendar.startOfDay(for: endDay)
        guard end >= startDay else { return [] }

        var result: [Date] = []
        var day = startDay
        var count = 0
        while day <= end, count < 366 {
            let index = Self.mondayBasedWeekday(day, calendar: calendar)
            let matches: Bool
            switch kind {
            case .none: matches = false
            case .daily: matches = true
            case .weekdays: matches = Self.isWorkday(index)
            case .weekly: matches = weekdays.contains(index)
            }
            if matches { result.append(day) }
            guard let next = calendar.date(byAdding: .day, value: 1, to: day) else { break }
            day = next
            count += 1
        }
        return result
    }

    /// 「每天 / 工作日 / 每周一、三、五」的显示文字。
    var summary: String {
        switch kind {
        case .none: return "不重复"
        case .daily: return "每天"
        case .weekdays: return "工作日"
        case .weekly:
            let titles = (0...6).filter { weekdays.contains($0) }.map { Self.weekdayTitle($0) }
            return titles.isEmpty ? "每周（未选星期）" : "每" + titles.joined(separator: "、")
        }
    }
}
