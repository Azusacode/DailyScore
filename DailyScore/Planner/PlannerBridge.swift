// DailyScore/Planner/PlannerBridge.swift
// 用 JavaScriptCore 运行 planner-core.js（与网页同一套排程），把结果转换成 [PlanItem]。
import Foundation
import JavaScriptCore

/// 某一天的计划：计分项目 + 网页上已经打钩的任务 ID（用于初始化为已完成）。
struct DSDayPlan: Sendable {
    var date: Date
    var items: [PlanItem]
    var doneIds: Set<String>
}

enum DSPlannerError: Error, LocalizedError {
    case missingResource(String)
    case script(String)
    case badOutput

    var errorDescription: String? {
        switch self {
        case .missingResource(let name): return "缺少资源文件：\(name)"
        case .script(let message): return "排程脚本出错：\(message)"
        case .badOutput: return "排程结果无法解析"
        }
    }
}

struct PlannerBridge: Sendable {
    let snapshot: Data
    let tracks: Data
    let script: String
    /// App 里打过勾的网页任务（taskId → 完成日期 yyyy-MM-dd）。合并进快照的 taskDone，
    /// 否则排程不知道已经做完，会一直排同一项（例如英语单词一直是「第 3 天」）。
    var appTaskDone: [String: String] = [:]
    var reviewDays: Int = 3

    /// 优先用用户导入的快照（Application Support），没有就用应用内置的。
    static func load(bundle: Bundle = .main) throws -> PlannerBridge {
        func resource(_ name: String, _ ext: String) throws -> URL {
            guard let url = bundle.url(forResource: name, withExtension: ext) else {
                throw DSPlannerError.missingResource("\(name).\(ext)")
            }
            return url
        }
        let imported = importedSnapshotURL
        let snapshotURL = FileManager.default.fileExists(atPath: imported.path) ? imported : try resource("planner_snapshot", "json")
        return PlannerBridge(
            snapshot: try Data(contentsOf: snapshotURL),
            tracks: try Data(contentsOf: try resource("tracks", "json")),
            script: try String(contentsOf: try resource("planner-core", "js"), encoding: .utf8)
        )
    }

    static var importedSnapshotURL: URL {
        URL.applicationSupportDirectory.appending(path: "planner_snapshot.json")
    }

    /// - Parameters:
    ///   - target: 要生成计划的日期
    ///   - today: 排程基准日（网页按"今天"往后排，过期任务优先）
    func dayPlan(for target: Date, today: Date, calendar: Calendar) throws -> DSDayPlan {
        let raw = try runScript(todayKey: Self.key(today, calendar), targetKey: Self.key(target, calendar))
        guard let data = raw.data(using: .utf8),
              let output = try? JSONDecoder().decode(JSOutput.self, from: data) else {
            throw DSPlannerError.badOutput
        }
        return Self.convert(output, on: calendar.startOfDay(for: target), calendar: calendar)
    }

    // MARK: - JavaScriptCore

    private func runScript(todayKey: String, targetKey: String) throws -> String {
        guard let context = JSContext() else { throw DSPlannerError.script("无法创建 JSContext") }
        var failure: String?
        context.exceptionHandler = { _, value in failure = value?.toString() ?? "未知错误" }
        context.evaluateScript(script)
        if let failure { throw DSPlannerError.script(failure) }
        guard let planner = context.objectForKeyedSubscript("DSPlanner"), !planner.isUndefined else {
            throw DSPlannerError.script("找不到 DSPlanner")
        }
        let result = planner.invokeMethod("dayPlan", withArguments: [
            String(decoding: Self.merging(appTaskDone, into: snapshot), as: UTF8.self),
            String(decoding: tracks, as: UTF8.self),
            todayKey, targetKey,
            "{\"reviewDays\":\(reviewDays)}"
        ])
        if let failure { throw DSPlannerError.script(failure) }
        guard let text = result?.toString(), text != "undefined" else { throw DSPlannerError.badOutput }
        return text
    }

    /// 把 App 里的完成记录合并进快照的 taskDone（网页已有的记录优先，保留网页的完成日期）
    static func merging(_ done: [String: String], into snapshot: Data) -> Data {
        guard !done.isEmpty,
              var root = (try? JSONSerialization.jsonObject(with: snapshot)) as? [String: Any] else { return snapshot }
        var taskDone = root["taskDone"] as? [String: Any] ?? [:]
        for (id, date) in done where taskDone[id] == nil { taskDone[id] = date }
        root["taskDone"] = taskDone
        return (try? JSONSerialization.data(withJSONObject: root)) ?? snapshot
    }

    // MARK: - JS 输出结构

    struct JSOutput: Decodable {
        var classes: [JSClass]
        var events: [JSEvent]
        var tasks: [JSTask]
    }
    struct JSClass: Decodable {
        var title: String
        var time: String
        var endTime: String?
        var tag: String?
        var key: String
    }
    struct JSEvent: Decodable {
        var kind: String
        var title: String
        var time: String?
        var endTime: String?
        var key: String
        var ruleId: String?
        var eventId: String?
        var study: Bool?
        var original: String?
    }
    struct JSTask: Decodable {
        var taskId: String
        var key: String
        var title: String
        var track: String
        var done: Bool
        var time: String?
        var endTime: String?
        var est: Int
        var weight: Double
        var anytime: Bool?
        var slotTitle: String?
    }

    // MARK: - 转换规则（与企划书 §4.2 一致）

    static func convert(_ output: JSOutput, on day: Date, calendar: Calendar) -> DSDayPlan {
        func at(_ hm: String?) -> Date? {
            guard let hm, hm.count == 5 else { return nil }
            let parts = hm.split(separator: ":").compactMap { Int($0) }
            guard parts.count == 2 else { return nil }
            return calendar.date(bySettingHour: parts[0], minute: parts[1], second: 0, of: day)
        }
        func plus(_ date: Date?, minutes: Int) -> Date? {
            date.map { $0.addingTimeInterval(TimeInterval(minutes * 60)) }
        }

        var items: [PlanItem] = []
        var done: Set<String> = []

        // 课程：当天最早的一节走强提醒
        let firstClass = output.classes.map(\.time).min()
        for c in output.classes {
            let isExam = c.tag == "red" && c.title.contains("考试")
            items.append(PlanItem(
                id: c.key, title: c.title,
                kind: isExam ? .exam : .classSession,
                start: at(c.time), end: at(c.endTime) ?? plus(at(c.time), minutes: 90),
                place: .school, weight: isExam ? 4 : 2,
                estMinutes: nil, track: nil,
                strongAlert: isExam || c.time == firstClass
            ))
        }

        // 规则与事件
        for e in output.events {
            let base = e.original ?? e.title
            if e.ruleId != nil {
                if e.study == true, e.time?.isEmpty == false, e.endTime?.isEmpty == false {
                    items.append(PlanItem(
                        id: e.key, title: e.title, kind: .studySlot,
                        start: at(e.time), end: at(e.endTime),
                        place: base.contains("图书馆") ? .school : .any,
                        weight: 2, estMinutes: nil, track: nil, strongAlert: true))
                } else if base.contains("健身") {
                    items.append(PlanItem(
                        id: e.key, title: e.title, kind: .gym,
                        start: at(e.time), end: at(e.endTime) ?? plus(at(e.time), minutes: 90),
                        place: .school, weight: 3, estMinutes: nil, track: nil, strongAlert: true))
                } else if e.study == true, (e.time ?? "").isEmpty {
                    // 每天要做、时间不固定的学习（例如「微分方程」）：随时完成的计分学习任务
                    items.append(PlanItem(
                        id: e.key, title: e.title, kind: .studyTask,
                        start: nil, end: nil, place: .any,
                        weight: 3, estMinutes: 30, track: nil, strongAlert: false))
                } else if e.kind != "work", e.kind != "garbage", let start = at(e.time) {
                    items.append(PlanItem(
                        id: e.key, title: e.title, kind: .weekly,
                        start: start, end: at(e.endTime) ?? plus(start, minutes: 60),
                        place: .any, weight: 3, estMinutes: nil, track: nil, strongAlert: false))
                } else {
                    items.append(notice(e))
                }
            } else if e.title.hasPrefix("【检查】") || e.title.hasPrefix("【复盘】") {
                items.append(PlanItem(
                    id: e.key, title: e.title, kind: .weekly,
                    start: nil, end: nil, place: .any, weight: 3,
                    estMinutes: nil, track: nil, strongAlert: false))
            } else {
                items.append(notice(e))
            }
        }

        // 学习任务（网页排程结果）
        for t in output.tasks {
            if t.done { done.insert(t.key) }
            let start = (t.anytime == true) ? nil : at(t.time)
            let place: PlaceKind = {
                guard start != nil, let slot = t.slotTitle else { return .any }
                return slot.contains("图书馆") ? .school : .any
            }()
            items.append(PlanItem(
                id: t.key, title: t.title,
                kind: t.track == "iw" ? .wordsTask : .studyTask,
                start: start, end: start == nil ? nil : (at(t.endTime) ?? plus(start, minutes: t.est)),
                place: place, weight: t.weight,
                estMinutes: t.est, track: t.track, strongAlert: false))
        }

        items.sort { ($0.start ?? .distantFuture, $0.id) < ($1.start ?? .distantFuture, $1.id) }
        return DSDayPlan(date: day, items: items, doneIds: done)
    }

    private static func notice(_ e: JSEvent) -> PlanItem {
        PlanItem(id: e.key, title: e.title, kind: .notice, start: nil, end: nil,
                 place: .any, weight: 0, estMinutes: nil, track: nil, strongAlert: false)
    }

    static func key(_ date: Date, _ calendar: Calendar) -> String {
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
    }
}
