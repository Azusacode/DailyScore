// DailyScore/Services/DSPlanDraft.swift
// AI「一句话规划」的结果：某一天的一个项目草稿。解析是纯函数，方便测试；添加由 DayLifecycle 完成。
import Foundation

struct DSPlanDraft: Sendable, Equatable, Identifiable {
    var id = UUID()
    var date: Date
    var draft: DSItemDraft
    var selected = true

    static let maxItems = 60
    static let maxDaysAhead = 60

    /// 解析 AI 返回的 JSON。过去的日期、超过 60 天的、标题为空的都丢掉；字段不合法时用安全的默认值。
    static func parse(_ raw: String, today: Date, calendar: Calendar) -> [DSPlanDraft] {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = obj["items"] as? [[String: Any]] else { return [] }
        let start = calendar.startOfDay(for: today)
        guard let last = calendar.date(byAdding: .day, value: maxDaysAhead, to: start) else { return [] }
        var result: [DSPlanDraft] = []
        for item in items.prefix(maxItems) {
            guard let title = (item["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !title.isEmpty else { continue }
            let day = (item["date"] as? String).flatMap { dayFrom($0, calendar: calendar) } ?? start
            guard day >= start, day <= last else { continue }
            func at(_ value: Any?) -> Date? {
                guard let s = value as? String else { return nil }
                let p = s.split(separator: ":").compactMap { Int($0) }
                guard p.count == 2, (0...23).contains(p[0]), (0...59).contains(p[1]) else { return nil }
                return calendar.date(bySettingHour: p[0], minute: p[1], second: 0, of: day)
            }
            var kind = ItemKind(rawValue: item["kind"] as? String ?? "") ?? .weekly
            if !DSItemDraft.allowedKinds.contains(kind) { kind = .weekly }
            var begin = at(item["start"]), end = at(item["end"])
            if kind == .wordsTask { begin = nil; end = nil }
            if let b = begin, end == nil || end! <= b { end = b.addingTimeInterval(3600) }
            if begin == nil { end = nil }
            let weight = (item["weight"] as? NSNumber)?.doubleValue ?? 2
            let draft = DSItemDraft(
                title: String(title.prefix(40)), kind: kind, start: begin, end: end,
                place: PlaceKind(rawValue: item["place"] as? String ?? "") ?? .any,
                weight: min(max(weight.rounded(), DSItemDraft.weightRange.lowerBound), DSItemDraft.weightRange.upperBound),
                estMinutes: nil)
            result.append(DSPlanDraft(date: day, draft: draft))
        }
        return result.sorted { ($0.date, $0.draft.start ?? .distantFuture) < ($1.date, $1.draft.start ?? .distantFuture) }
    }

    private static func dayFrom(_ key: String, calendar: Calendar) -> Date? {
        let p = key.split(separator: "-").compactMap { Int($0) }
        guard p.count == 3 else { return nil }
        return calendar.date(from: DateComponents(year: p[0], month: p[1], day: p[2])).map { calendar.startOfDay(for: $0) }
    }
}
