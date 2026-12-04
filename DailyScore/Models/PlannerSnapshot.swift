// DailyScore/Models/PlannerSnapshot.swift
// 周计划网页备份 JSON 的 Codable 模型：只负责导入与校验，不含业务逻辑。
import Foundation

/// 快照解码/校验失败。
enum DSSnapshotError: Error, LocalizedError, Equatable {
    case unsupportedVersion(Int)

    var errorDescription: String? {
        switch self {
        case .unsupportedVersion(let version):
            return "不支持的快照版本：\(version)（只支持第 4 版）"
        }
    }
}

// MARK: - 顶层

struct PlannerSnapshot: Sendable {
    var version: Int = 0
    /// 键为周一的 "yyyy-MM-dd"。
    var weeks: [String: DSWeek] = [:]
    var template: DSTemplate?
    var events: [DSEvent] = []
    var rules: [DSRule] = []
    var stars: [String: Bool] = [:]
    var seeds: [String: Bool] = [:]
    /// 任务 ID → 完成日期。
    var taskDone: [String: String] = [:]
    var customTasks: [DSCustomTask] = []
    var checkins: [String: Bool] = [:]
    var trackWeight: [String: Int] = [:]
    var ielts: DSIelts?
    /// 日期 → 当天专注分钟。
    var focus: [String: Int] = [:]
    var reviews: DSAnyJSON = .null

    /// 解码并校验版本号；版本不是 4 时抛出 `DSSnapshotError.unsupportedVersion`。
    static func load(from data: Data) throws -> PlannerSnapshot {
        let snapshot = try JSONDecoder().decode(PlannerSnapshot.self, from: data)
        guard snapshot.version == 4 else {
            throw DSSnapshotError.unsupportedVersion(snapshot.version)
        }
        return snapshot
    }
}

extension PlannerSnapshot: Codable {
    private enum CodingKeys: String, CodingKey {
        case version, weeks, template, events, rules, stars, seeds
        case taskDone, customTasks, checkins, trackWeight, ielts, focus, reviews
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func decode<T: Decodable>(_ key: CodingKeys, default fallback: T) -> T {
            (try? c.decodeIfPresent(T.self, forKey: key)) ?? fallback
        }
        version = decode(.version, default: 0)
        weeks = decode(.weeks, default: [:])
        events = decode(.events, default: [])
        rules = decode(.rules, default: [])
        stars = decode(.stars, default: [:])
        seeds = decode(.seeds, default: [:])
        taskDone = decode(.taskDone, default: [:])
        customTasks = decode(.customTasks, default: [])
        checkins = decode(.checkins, default: [:])
        trackWeight = decode(.trackWeight, default: [:])
        focus = decode(.focus, default: [:])
        reviews = decode(.reviews, default: .null)
        template = (try? c.decodeIfPresent(DSTemplate.self, forKey: .template)) ?? nil
        ielts = (try? c.decodeIfPresent(DSIelts.self, forKey: .ielts)) ?? nil
    }
}

// MARK: - 周 / 行 / 模板

struct DSWeek: Sendable {
    var note: String = ""
    var rows: [DSRow] = []
}

extension DSWeek: Codable {
    private enum CodingKeys: String, CodingKey { case note, rows }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        note = (try? c.decodeIfPresent(String.self, forKey: .note)) ?? nil ?? ""
        rows = (try? c.decodeIfPresent([DSRow].self, forKey: .rows)) ?? nil ?? []
    }
}

struct DSTemplate: Sendable {
    var rows: [DSRow] = []
}

extension DSTemplate: Codable {
    private enum CodingKeys: String, CodingKey { case rows }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        rows = (try? c.decodeIfPresent([DSRow].self, forKey: .rows)) ?? nil ?? []
    }
}

/// 一周里的一行时间段：7 个格子对应周一到周日。
struct DSRow: Sendable, Hashable {
    var id: String = ""
    /// "HH:mm"
    var start: String = ""
    /// "HH:mm"
    var end: String = ""
    var cells: [String] = []
    var tags: [String] = []
    var done: [Bool] = []
}

extension DSRow: Codable {
    private enum CodingKeys: String, CodingKey { case id, start, end, cells, tags, done }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decodeIfPresent(String.self, forKey: .id)) ?? nil ?? ""
        start = (try? c.decodeIfPresent(String.self, forKey: .start)) ?? nil ?? ""
        end = (try? c.decodeIfPresent(String.self, forKey: .end)) ?? nil ?? ""
        cells = (try? c.decodeIfPresent([String].self, forKey: .cells)) ?? nil ?? []
        tags = (try? c.decodeIfPresent([String].self, forKey: .tags)) ?? nil ?? []
        done = (try? c.decodeIfPresent([Bool].self, forKey: .done)) ?? nil ?? []
    }
}

// MARK: - 事件 / 规则 / 自定义任务

struct DSEvent: Sendable, Hashable, Identifiable {
    var id: String = ""
    /// "yyyy-MM-dd"
    var date: String = ""
    /// "yyyy-MM-dd" 或空
    var end: String = ""
    var title: String = ""
    /// exam / important / holiday / work / garbage / other
    var kind: String = ""
    /// "HH:mm" 或空
    var time: String = ""
    /// "HH:mm" 或空
    var endTime: String = ""
}

extension DSEvent: Codable {
    private enum CodingKeys: String, CodingKey { case id, date, end, title, kind, time, endTime }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = (try? c.decodeIfPresent(String.self, forKey: .id)) ?? nil ?? ""
        date = (try? c.decodeIfPresent(String.self, forKey: .date)) ?? nil ?? ""
        end = (try? c.decodeIfPresent(String.self, forKey: .end)) ?? nil ?? ""
        title = (try? c.decodeIfPresent(String.self, forKey: .title)) ?? nil ?? ""
        kind = (try? c.decodeIfPresent(String.self, forKey: .kind)) ?? nil ?? ""
        time = (try? c.decodeIfPresent(String.self, forKey: .time)) ?? nil ?? ""
        endTime = (try? c.decodeIfPresent(String.self, forKey: .endTime)) ?? nil ?? ""
    }
}

struct DSRule: Sendable, Hashable, Identifiable {
    var id: String = ""
    var title: String = ""
    var kind: String = ""
    /// weekly / nth
    var freq: String = ""
    /// weekly 用：0 = 周一 … 6 = 周日
    var days: [Int] = []
    /// nth 用：每月第 n 个 weekday
    var weekday: Int?
    var n: Int?
    /// "HH:mm" 或空
    var time: String = ""
    /// "HH:mm" 或空
    var endTime: String = ""
    /// "yyyy-MM-dd"
    var from: String = ""
    /// "yyyy-MM-dd" 或空
    var until: String = ""
    /// 跳过的日期 "yyyy-MM-dd"
    var skip: [String] = []
    /// 是否为自习时段
    var study: Bool = false
}

extension DSRule: Codable {
    private enum CodingKeys: String, CodingKey {
        case id, title, kind, freq, days, weekday, n, time, endTime, from, until, skip, study
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func text(_ key: CodingKeys) -> String {
            (try? c.decodeIfPresent(String.self, forKey: key)) ?? nil ?? ""
        }
        id = text(.id)
        title = text(.title)
        kind = text(.kind)
        freq = text(.freq)
        days = (try? c.decodeIfPresent([Int].self, forKey: .days)) ?? nil ?? []
        weekday = (try? c.decodeIfPresent(Int.self, forKey: .weekday)) ?? nil
        n = (try? c.decodeIfPresent(Int.self, forKey: .n)) ?? nil
        time = text(.time)
        endTime = text(.endTime)
        from = text(.from)
        until = text(.until)
        skip = (try? c.decodeIfPresent([String].self, forKey: .skip)) ?? nil ?? []
        study = (try? c.decodeIfPresent(Bool.self, forKey: .study)) ?? nil ?? false
    }
}

struct DSCustomTask: Sendable, Hashable, Identifiable {
    var id: String = ""
    var title: String = ""
    /// "yyyy-MM-dd"
    var due: String = ""
    var est: Int = 0
    var weight: Double = 0
    /// "yyyy-MM-dd" 或缺失
    var start: String?
    /// 缺失按 false
    var goal: Bool = false
}

extension DSCustomTask: Codable {
    private enum CodingKeys: String, CodingKey { case id, title, due, est, weight, start, goal }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func text(_ key: CodingKeys) -> String {
            (try? c.decodeIfPresent(String.self, forKey: key)) ?? nil ?? ""
        }
        id = text(.id)
        title = text(.title)
        due = text(.due)
        est = (try? c.decodeIfPresent(Int.self, forKey: .est)) ?? nil ?? 0
        weight = (try? c.decodeIfPresent(Double.self, forKey: .weight)) ?? nil ?? 0
        start = (try? c.decodeIfPresent(String.self, forKey: .start)) ?? nil
        goal = (try? c.decodeIfPresent(Bool.self, forKey: .goal)) ?? nil ?? false
    }
}

struct DSIelts: Sendable, Hashable {
    /// "yyyy-MM-dd"
    var start: String = ""
}

extension DSIelts: Codable {
    private enum CodingKeys: String, CodingKey { case start }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        start = (try? c.decodeIfPresent(String.self, forKey: .start)) ?? nil ?? ""
    }
}

// MARK: - 可吞掉任意 JSON 的值

/// 用来承接 `reviews` 这类结构不固定、也可能随时改版的字段。
indirect enum DSAnyJSON: Sendable, Equatable {
    case null
    case bool(Bool)
    case number(Double)
    case string(String)
    case array([DSAnyJSON])
    case object([String: DSAnyJSON])
}

extension DSAnyJSON: Codable {
    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() {
            self = .null
        } else if let value = try? c.decode(Bool.self) {
            self = .bool(value)
        } else if let value = try? c.decode(Double.self) {
            self = .number(value)
        } else if let value = try? c.decode(String.self) {
            self = .string(value)
        } else if let value = try? c.decode([DSAnyJSON].self) {
            self = .array(value)
        } else if let value = try? c.decode([String: DSAnyJSON].self) {
            self = .object(value)
        } else {
            throw DecodingError.dataCorruptedError(in: c, debugDescription: "无法识别的 JSON 值")
        }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .null:
            try c.encodeNil()
        case .bool(let value):
            try c.encode(value)
        case .number(let value):
            try c.encode(value)
        case .string(let value):
            try c.encode(value)
        case .array(let value):
            try c.encode(value)
        case .object(let value):
            try c.encode(value)
        }
    }
}

// MARK: - 校验

extension PlannerSnapshot {
    /// 返回人类可读的问题列表；空数组表示没有发现问题。
    func validate() -> [String] {
        var issues: [String] = []

        for weekKey in weeks.keys.sorted() {
            guard let week = weeks[weekKey] else { continue }
            if !Self.isValidDate(weekKey) {
                issues.append("周计划日期「\(weekKey)」格式不对，应为 yyyy-MM-dd")
            }
            issues.append(contentsOf: Self.rowIssues(week.rows, label: weekKey))
        }

        if let template {
            issues.append(contentsOf: Self.rowIssues(template.rows, label: "周模板"))
        }

        for (index, event) in events.enumerated() {
            let label = "事件「\(event.title.isEmpty ? "#\(index + 1)" : event.title)」"
            if !event.date.isEmpty && !Self.isValidDate(event.date) {
                issues.append("\(label)：date「\(event.date)」格式不对，应为 yyyy-MM-dd")
            }
            if !event.end.isEmpty && !Self.isValidDate(event.end) {
                issues.append("\(label)：end「\(event.end)」格式不对，应为 yyyy-MM-dd")
            }
            if !event.time.isEmpty && !Self.isValidTime(event.time) {
                issues.append("\(label)：time「\(event.time)」格式不对，应为 HH:mm")
            }
            if !event.endTime.isEmpty && !Self.isValidTime(event.endTime) {
                issues.append("\(label)：endTime「\(event.endTime)」格式不对，应为 HH:mm")
            }
        }

        for (index, rule) in rules.enumerated() {
            let label = "规则「\(rule.title.isEmpty ? "#\(index + 1)" : rule.title)」"
            if !rule.from.isEmpty && !Self.isValidDate(rule.from) {
                issues.append("\(label)：from「\(rule.from)」格式不对，应为 yyyy-MM-dd")
            }
            if !rule.until.isEmpty && !Self.isValidDate(rule.until) {
                issues.append("\(label)：until「\(rule.until)」格式不对，应为 yyyy-MM-dd")
            }
            if !rule.time.isEmpty && !Self.isValidTime(rule.time) {
                issues.append("\(label)：time「\(rule.time)」格式不对，应为 HH:mm")
            }
            if !rule.endTime.isEmpty && !Self.isValidTime(rule.endTime) {
                issues.append("\(label)：endTime「\(rule.endTime)」格式不对，应为 HH:mm")
            }
            for day in rule.skip where !Self.isValidDate(day) {
                issues.append("\(label)：skip 里的「\(day)」格式不对，应为 yyyy-MM-dd")
            }
            for day in rule.days where !(0...6).contains(day) {
                issues.append("\(label)：days 里的 \(day) 超出 0…6（0 = 周一）")
            }
            if rule.freq == "nth" {
                if let weekday = rule.weekday, !(0...6).contains(weekday) {
                    issues.append("\(label)：weekday \(weekday) 超出 0…6（0 = 周一）")
                }
                if let n = rule.n, !(1...5).contains(n) {
                    issues.append("\(label)：n \(n) 超出 1…5")
                }
            }
        }

        for (index, task) in customTasks.enumerated() {
            let label = "自定义任务「\(task.title.isEmpty ? "#\(index + 1)" : task.title)」"
            if !task.due.isEmpty && !Self.isValidDate(task.due) {
                issues.append("\(label)：due「\(task.due)」格式不对，应为 yyyy-MM-dd")
            }
            if let start = task.start, !start.isEmpty, !Self.isValidDate(start) {
                issues.append("\(label)：start「\(start)」格式不对，应为 yyyy-MM-dd")
            }
        }

        for key in taskDone.keys.sorted() where !Self.isValidDate(taskDone[key] ?? "") {
            issues.append("taskDone「\(key)」的完成日期「\(taskDone[key] ?? "")」格式不对，应为 yyyy-MM-dd")
        }
        for key in checkins.keys.sorted() where !Self.isValidDate(key) {
            issues.append("checkins 的日期「\(key)」格式不对，应为 yyyy-MM-dd")
        }
        for key in focus.keys.sorted() where !Self.isValidDate(key) {
            issues.append("focus 的日期「\(key)」格式不对，应为 yyyy-MM-dd")
        }
        if let ielts, !ielts.start.isEmpty, !Self.isValidDate(ielts.start) {
            issues.append("ielts 的 start「\(ielts.start)」格式不对，应为 yyyy-MM-dd")
        }

        return issues
    }

    private static func rowIssues(_ rows: [DSRow], label: String) -> [String] {
        var issues: [String] = []
        for (index, row) in rows.enumerated() {
            let rowLabel = "\(label) 第 \(index + 1) 行"
            if row.cells.count != 7 {
                issues.append("\(rowLabel)：cells 有 \(row.cells.count) 个，应为 7 个")
            }
            if row.tags.count != 7 {
                issues.append("\(rowLabel)：tags 有 \(row.tags.count) 个，应为 7 个")
            }
            if !row.done.isEmpty && row.done.count != 7 {
                issues.append("\(rowLabel)：done 有 \(row.done.count) 个，应为 7 个")
            }
            if !row.start.isEmpty && !isValidTime(row.start) {
                issues.append("\(rowLabel)：start「\(row.start)」格式不对，应为 HH:mm")
            }
            if !row.end.isEmpty && !isValidTime(row.end) {
                issues.append("\(rowLabel)：end「\(row.end)」格式不对，应为 HH:mm")
            }
        }
        return issues
    }

    /// 只做格式校验：yyyy-MM-dd 且月、日在合理范围内。
    static func isValidDate(_ text: String) -> Bool {
        let parts = text.split(separator: "-", omittingEmptySubsequences: false)
        guard parts.count == 3,
              parts[0].count == 4, parts[1].count == 2, parts[2].count == 2,
              let year = Int(parts[0]), year >= 0,
              let month = Int(parts[1]), let day = Int(parts[2])
        else { return false }
        return (1...12).contains(month) && (1...31).contains(day)
    }

    /// 只做格式校验：HH:mm 且时、分在合理范围内。
    static func isValidTime(_ text: String) -> Bool {
        let parts = text.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 2,
              parts[0].count == 2, parts[1].count == 2,
              parts[0].allSatisfy(\.isNumber), parts[1].allSatisfy(\.isNumber),
              let hour = Int(parts[0]), let minute = Int(parts[1])
        else { return false }
        return (0..<24).contains(hour) && (0..<60).contains(minute)
    }
}
