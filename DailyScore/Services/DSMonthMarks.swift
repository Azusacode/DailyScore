// DailyScore/Services/DSMonthMarks.swift
// 月视图的底色：某一天是假日、有课、有考试、要打工。只读网页快照（不跑排程脚本），一个月 30 多天也很快。
// 颜色规则（界面用）：假日 = 绿，课程日 = 蓝，考试 = 红；同一天还要打工就和打工色（橙）拼色。
import Foundation

struct DSDayMark: Sendable, Equatable {
    var holiday = false
    var classes = false
    var exam = false
    var work = false
    var titles: [String] = []      // 假日 / 考试名，月视图里点开那天时显示

    var isEmpty: Bool { !holiday && !classes && !exam && !work }
}

enum DSMonthMarks {
    /// 一个月里每一天（startOfDay）的标记；只返回有标记的天
    static func marks(month: Date, snapshot: PlannerSnapshot, calendar: Calendar) -> [Date: DSDayMark] {
        guard let interval = calendar.dateInterval(of: .month, for: month) else { return [:] }
        var result: [Date: DSDayMark] = [:]
        var day = calendar.startOfDay(for: interval.start)
        while day < interval.end {
            let mark = mark(for: day, snapshot: snapshot, calendar: calendar)
            if !mark.isEmpty { result[day] = mark }
            guard let next = calendar.date(byAdding: .day, value: 1, to: day) else { break }
            day = next
        }
        return result
    }

    static func mark(for date: Date, snapshot: PlannerSnapshot, calendar: Calendar) -> DSDayMark {
        let day = calendar.startOfDay(for: date)
        let key = key(day, calendar: calendar)
        var mark = DSDayMark()

        // 事件：假日、考试（有结束日期的按区间）
        for event in snapshot.events {
            let end = event.end.isEmpty ? event.date : event.end
            guard event.date <= key, key <= end else { continue }
            if event.kind == "holiday" { mark.holiday = true; mark.titles.append(event.title) }
            if event.kind == "exam", !event.title.contains("準備") { mark.exam = true; mark.titles.append(event.title) }
        }

        // 课表：这一周这一天有非空格子就是课程日；红色且写了「考试」算考试
        let weekday = (calendar.component(.weekday, from: day) + 5) % 7      // 周一 = 0
        if let monday = calendar.date(byAdding: .day, value: -weekday, to: day),
           let week = snapshot.weeks[self.key(monday, calendar: calendar)] {
            for row in week.rows where weekday < row.cells.count {
                let text = row.cells[weekday].trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                let tag = weekday < row.tags.count ? row.tags[weekday] : ""
                if tag == "red" && text.contains("考试") {
                    mark.exam = true
                } else {
                    mark.classes = true
                }
            }
        }

        // 打工：kind == work 的规则
        for rule in snapshot.rules where rule.kind == "work" {
            guard rule.from.isEmpty || rule.from <= key,
                  rule.until.isEmpty || key <= rule.until,
                  !rule.skip.contains(key) else { continue }
            if rule.freq == "weekly", rule.days.contains(weekday) { mark.work = true }
            if rule.freq == "daily" { mark.work = true }
        }
        return mark
    }

    static func key(_ date: Date, calendar: Calendar) -> String {
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }

    /// 应用当前用的快照（导入的优先，没有就用自带的）
    static func currentSnapshot() -> PlannerSnapshot? {
        guard let bridge = try? PlannerBridge.load() else { return nil }
        return try? PlannerSnapshot.load(from: bridge.snapshot)
    }
}
