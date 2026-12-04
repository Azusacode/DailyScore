// DailyScore/Services/DSAICommand.swift
// AI 一句话操作：不只添加，还能删除、移动、修改已有项目。
// 流程：把今天起 14 天内已有项目的「编号、日期、时间、标题、类型」发给 DeepSeek（不发地点、坐标、完成情况）→
//       AI 返回操作列表 → 界面逐条预览、勾选 → 用户确认后 apply。不会自动执行。
import Foundation
import SwiftData

/// 发给 AI 的已有项目（只带必要字段）
struct DSAIItemRef: Sendable, Equatable {
    var ref: String          // 短编号，例如 "a3"
    var date: Date
    var itemId: String
    var title: String
    var start: Date?
    var end: Date?
    var kind: ItemKind
}

struct DSAICommand: Sendable, Equatable, Identifiable {
    enum Op: String, Sendable { case add, delete, move, update }

    var id = UUID()
    var op: Op
    /// add：要添加的项目；update：修改后的字段（nil 的字段不改）
    var draft: DSItemDraft?
    /// add / move：目标日期
    var date: Date?
    /// delete / move / update：已有项目
    var target: DSAIItemRef?
    /// update：只改 AI 提到的字段，其余保持原样
    var patch = Patch()
    var selected = true

    struct Patch: Sendable, Equatable {
        var title: String?
        var start: Date?
        var end: Date?
        var place: PlaceKind?
        var weight: Double?
    }

    /// 预览里显示的一句话
    var summary: String {
        let md = { (d: Date?) -> String in
            guard let d else { return "" }
            let c = Calendar.current.dateComponents([.month, .day], from: d)
            return "\(c.month ?? 0)/\(c.day ?? 0)"
        }
        switch op {
        case .add: return "添加 \(md(date)) \(draft?.title ?? "")"
        case .delete: return "删除 \(md(target?.date)) \(target?.title ?? "")"
        case .move: return "把 \(md(target?.date)) 的「\(target?.title ?? "")」移到 \(md(date))"
        case .update: return "修改 \(md(target?.date)) 的「\(target?.title ?? "")」"
        }
    }

    // MARK: 解析（纯函数）

    /// 解析 AI 返回的 {"actions":[...]}。引用不存在的编号、过去的日期、超出 60 天的都丢掉。
    static func parse(_ raw: String, refs: [DSAIItemRef], today: Date, calendar: Calendar) -> [DSAICommand] {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let actions = obj["actions"] as? [[String: Any]] else { return [] }
        let start = calendar.startOfDay(for: today)
        guard let last = calendar.date(byAdding: .day, value: DSPlanDraft.maxDaysAhead, to: start) else { return [] }
        let byRef = Dictionary(refs.map { ($0.ref, $0) }, uniquingKeysWith: { a, _ in a })

        func day(_ value: Any?) -> Date? {
            guard let s = value as? String else { return nil }
            let p = s.split(separator: "-").compactMap { Int($0) }
            guard p.count == 3, let d = calendar.date(from: DateComponents(year: p[0], month: p[1], day: p[2])) else { return nil }
            let sd = calendar.startOfDay(for: d)
            return sd >= start && sd <= last ? sd : nil
        }
        func at(_ value: Any?, on d: Date) -> Date? {
            guard let s = value as? String else { return nil }
            let p = s.split(separator: ":").compactMap { Int($0) }
            guard p.count == 2, (0...23).contains(p[0]), (0...59).contains(p[1]) else { return nil }
            return calendar.date(bySettingHour: p[0], minute: p[1], second: 0, of: d)
        }

        var result: [DSAICommand] = []
        for a in actions.prefix(DSPlanDraft.maxItems) {
            guard let op = Op(rawValue: a["op"] as? String ?? "") else { continue }
            switch op {
            case .add:
                // 复用一句话规划的解析规则
                let one = (try? JSONSerialization.data(withJSONObject: ["items": [a]])).map { String(decoding: $0, as: UTF8.self) } ?? ""
                if let draft = DSPlanDraft.parse(one, today: today, calendar: calendar).first {
                    result.append(DSAICommand(op: .add, draft: draft.draft, date: draft.date))
                }
            case .delete:
                guard let t = byRef[a["ref"] as? String ?? ""] else { continue }
                result.append(DSAICommand(op: .delete, target: t))
            case .move:
                guard let t = byRef[a["ref"] as? String ?? ""], let d = day(a["date"]),
                      !calendar.isDate(d, inSameDayAs: t.date) else { continue }
                result.append(DSAICommand(op: .move, date: d, target: t))
            case .update:
                guard let t = byRef[a["ref"] as? String ?? ""] else { continue }
                var patch = Patch()
                if let title = (a["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty {
                    patch.title = String(title.prefix(40))
                }
                if let s = at(a["start"], on: t.date) {
                    let length = (t.end ?? s).timeIntervalSince(t.start ?? s)
                    patch.start = s
                    patch.end = at(a["end"], on: t.date) ?? s.addingTimeInterval(length > 0 ? length : 3600)
                }
                if let p = PlaceKind(rawValue: a["place"] as? String ?? "") { patch.place = p }
                if let w = (a["weight"] as? NSNumber)?.doubleValue {
                    patch.weight = min(max(w.rounded(), DSItemDraft.weightRange.lowerBound), DSItemDraft.weightRange.upperBound)
                }
                guard patch != Patch() else { continue }
                result.append(DSAICommand(op: .update, target: t, patch: patch))
            }
        }
        return result
    }
}

// MARK: - 取已有项目、执行

@MainActor
extension DayLifecycle {
    /// 今天起 days 天内已生成的项目（不含提示、导引），编号 a1、a2…
    static func aiItemRefs(now: Date = .now, days: Int = 14, context: ModelContext, calendar: Calendar) -> [DSAIItemRef] {
        let today = calendar.startOfDay(for: now)
        let end = calendar.date(byAdding: .day, value: days, to: today) ?? today
        let records = (try? context.fetch(FetchDescriptor<DayRecord>(
            predicate: #Predicate { $0.date >= today && $0.date < end },
            sortBy: [SortDescriptor(\.date)]))) ?? []
        var refs: [DSAIItemRef] = []
        for record in records {
            for item in orderedItems(record) where item.kind != .notice && !isTutorial(item) && item.status != .done {
                refs.append(DSAIItemRef(ref: "a\(refs.count + 1)", date: record.date, itemId: item.itemId,
                                        title: item.title, start: item.start, end: item.end, kind: item.kind))
            }
        }
        return refs
    }

    /// 执行选中的操作。返回成功条数和失败原因（逐条，不中断）。
    static func applyAI(_ commands: [DSAICommand], now: Date = .now, context: ModelContext,
                        calendar: Calendar) -> (done: Int, failures: [String]) {
        var done = 0
        var failures: [String] = []
        func find(_ ref: DSAIItemRef) -> (DayRecord, PlannedItem)? {
            guard let record = try? fetchDay(ref.date, context: context),
                  let item = record.items.first(where: { $0.itemId == ref.itemId }) else { return nil }
            return (record, item)
        }
        for command in commands where command.selected {
            do {
                switch command.op {
                case .add:
                    guard let date = command.date, let draft = command.draft,
                          let record = try dayForPlanning(date, now: now, context: context, calendar: calendar) else {
                        failures.append("\(command.summary)：超出可规划的范围"); continue
                    }
                    _ = try addItem(draft, to: record, context: context, calendar: calendar)
                case .delete:
                    guard let target = command.target, let (record, item) = find(target) else {
                        failures.append("\(command.summary)：找不到这一项"); continue
                    }
                    try deleteItem(item, from: record, context: context, calendar: calendar)
                case .move:
                    guard let target = command.target, let date = command.date, let (record, item) = find(target) else {
                        failures.append("\(command.summary)：找不到这一项"); continue
                    }
                    guard try copyItem(item, to: [date], now: now, context: context, calendar: calendar) > 0 else {
                        failures.append("\(command.summary)：那天不能添加（超出范围或已有同名项目）"); continue
                    }
                    try deleteItem(item, from: record, context: context, calendar: calendar)
                case .update:
                    guard let target = command.target, let (record, item) = find(target) else {
                        failures.append("\(command.summary)：找不到这一项"); continue
                    }
                    var draft = DSItemDraft(from: item)
                    let patch = command.patch
                    if let v = patch.title { draft.title = v }
                    if let v = patch.start { draft.start = v; draft.end = patch.end ?? draft.end }
                    if let v = patch.place { draft.place = v }
                    if let v = patch.weight { draft.weight = v }
                    try updateItem(item, with: draft, in: record, context: context, calendar: calendar)
                }
                done += 1
            } catch {
                failures.append("\(command.summary)：\(error.localizedDescription)")
            }
        }
        return (done, failures)
    }
}
