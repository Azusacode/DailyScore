// DailyScore/Services/DeepSeekService.swift
// DeepSeek API（OpenAI 兼容）：每日点评 + 一句话添加项目。
// 隐私：只发送项目标题、时间、完成情况和分数；不发送定位、坐标、地点名称或网页原始数据。
// API Key 由用户在设置里填写，保存在本机钥匙串。
import Foundation
import Security

// MARK: - 发给 AI 的当天摘要（纯数据）

struct DSDaySummary: Sendable, Codable {
    struct Line: Sendable, Codable {
        var time: String       // "14:40–15:05" 或 "随时"
        var title: String
        var kind: String       // 中文类型名
        var weight: Double
        var result: String     // "完成" "迟到" "未完成" "放弃" "未计入"
        var earned: Double
        var maxPoints: Double
    }
    var date: String
    var total: Int
    var grade: String
    var morningPoints: Double
    var lines: [Line]
    var sleepPoints: Double = 0
    var health: DSHealthDay? = nil       // 由 dailyReview 在发送前按开关附上
}

@MainActor
extension DSDaySummary {
    init(record: DayRecord, calendar: Calendar) {
        let result = DayLifecycle.score(record, calendar: calendar)
        func hm(_ d: Date?) -> String {
            guard let d else { return "" }
            let c = calendar.dateComponents([.hour, .minute], from: d)
            return String(format: "%02d:%02d", c.hour ?? 0, c.minute ?? 0)
        }
        let kindName: [ItemKind: String] = [
            .classSession: "课程", .exam: "考试", .gym: "健身", .studySlot: "自习时段",
            .studyTask: "学习任务", .wordsTask: "单词", .weekly: "固定事项", .notice: "提示"
        ]
        var lines: [Line] = []
        for (i, item) in result.items.enumerated() where item.kind != .notice {
            let s = result.score.breakdown[i]
            let status: String
            if !item.included { status = "未计入" }
            else if item.status == .skipped { status = "放弃" }
            else if item.status != .done { status = "未完成" }
            else if s.completion < 1 || s.timeFactor < 1 { status = "完成但扣分" }
            else { status = "完成" }
            lines.append(Line(
                time: item.start == nil ? "随时" : "\(hm(item.start))–\(hm(item.end))",
                title: String(item.title.prefix(60)), kind: kindName[item.kind] ?? "",
                weight: item.weight, result: status,
                earned: (s.earned * 10).rounded() / 10, maxPoints: (s.maxPoints * 10).rounded() / 10))
        }
        let c = calendar.dateComponents([.year, .month, .day], from: record.date)
        self.init(date: String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0),
                  total: result.score.total, grade: result.score.grade,
                  morningPoints: result.score.morning, lines: lines)
        self.sleepPoints = result.score.sleep
    }
}

// MARK: - 服务

enum DSAIError: Error, LocalizedError {
    case noKey
    case http(Int, String)
    case badResponse
    case network(String)

    var errorDescription: String? {
        switch self {
        case .noKey: return "还没有填写 DeepSeek API Key（设置 → AI）"
        case .http(let code, let message): return "DeepSeek 返回错误 \(code)：\(message)"
        case .badResponse: return "DeepSeek 的回复无法解析"
        case .network(let message): return "网络错误：\(message)"
        }
    }
}

enum DeepSeekService {
    static let endpoint = URL(string: "https://api.deepseek.com/chat/completions")!
    static let modelKey = "ds.ai.model"
    static let enabledKey = "ds.ai.enabled"

    /// 模型名可在设置里改（DeepSeek 更新模型名时不用改代码）
    static var model: String {
        get { UserDefaults.standard.string(forKey: modelKey) ?? "deepseek-flash" }
        set { UserDefaults.standard.set(newValue, forKey: modelKey) }
    }

    /// 总开关：关掉后任何数据都不会发出
    static var isEnabled: Bool {
        get { UserDefaults.standard.bool(forKey: enabledKey) }
        set { UserDefaults.standard.set(newValue, forKey: enabledKey) }
    }

    static var hasKey: Bool { DSKeychain.read() != nil }
    static func saveKey(_ key: String) throws { try DSKeychain.save(key.trimmingCharacters(in: .whitespacesAndNewlines)) }
    static func deleteKey() { DSKeychain.delete() }

    // MARK: 功能

    /// 测试 Key 是否可用
    static func testConnection() async throws -> String {
        try await chat(system: "你是连接测试助手。", user: "只回复：连接成功", json: false, maxTokens: 20)
    }

    /// 每日点评：80～150 字，指出做得好的、主要失分项、明天一条具体建议
    static func dailyReview(_ summary: DSDaySummary) async throws -> String {
        var summary = summary
        if HealthService.isEnabled, HealthService.shareWithAI,
           let day = DSDaySummary.parseDay(summary.date) {
            summary.health = await HealthService.day(day, calendar: .current)
        }
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .custom { date, enc in
            var c = enc.singleValueContainer()
            try c.encode(date.formatted(.dateTime.month().day().hour().minute()))
        }
        let data = try encoder.encode(summary)
        let system = """
        你是一位严格但关心学生的学长，负责点评他一天的计划执行情况。用简体中文，80～150 字，不用标题和列表符号。
        内容：1）一句肯定做到的事；2）指出失分最多的 1～2 项及原因（未完成、迟到、22 点后、不在计划地点、计时不足、作息分低）；3）给明天一条具体可执行的建议。
        如果数据里有 health（睡眠、步数、心率、训练），结合它判断状态，例如睡眠不足时建议降低晚间强度、提前入睡；没有就不要提。
        不说教，不编造数据里没有的事。
        """
        return try await chat(system: system, user: "今天的数据（JSON）：\n" + String(decoding: data, as: UTF8.self),
                              json: false, maxTokens: 400)
    }

    /// 一句话添加项目，例如「下午3点图书馆复习电磁学一小时」→ 草稿（由用户确认后再添加）
    static func parseItem(_ text: String, day: Date, calendar: Calendar) async throws -> DSItemDraft {
        let system = """
        把用户的一句话转换成当天的一个计划项目，只输出 JSON 对象，字段：
        {"title": 字符串(简短), "kind": "studyTask"|"weekly"|"gym"|"wordsTask",
         "start": "HH:mm" 或 null, "end": "HH:mm" 或 null, "place": "school"|"home"|"office"|"library"|"cafe"|"gym"|"outdoor"|"any",
         "estMinutes": 整数或 null}
        规则：学习、复习、做题 → studyTask；运动 → gym；背单词这类随时可做的 → wordsTask 且 start/end 为 null；
        其他 → weekly。学校、教室 → school；在家 → home；办公室、公司、打工 → office；校外图书馆 → library；咖啡馆 → cafe；健身房 → gym；跑步、散步、户外 → outdoor；否则 any。
        只有开始时间没有时长时，studyTask 默认 60 分钟。不要输出 JSON 以外的任何文字。
        """
        let raw = try await chat(system: system, user: text, json: true, maxTokens: 200)
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let title = obj["title"] as? String else { throw DSAIError.badResponse }
        func at(_ value: Any?) -> Date? {
            guard let s = value as? String else { return nil }
            let p = s.split(separator: ":").compactMap { Int($0) }
            guard p.count == 2 else { return nil }
            return calendar.date(bySettingHour: p[0], minute: p[1], second: 0, of: day)
        }
        let kind = ItemKind(rawValue: obj["kind"] as? String ?? "") ?? .weekly
        return DSItemDraft(
            title: title,
            kind: DSItemDraft.allowedKinds.contains(kind) ? kind : .weekly,
            start: at(obj["start"]), end: at(obj["end"]),
            place: PlaceKind(rawValue: obj["place"] as? String ?? "") ?? .any,
            weight: 2, estMinutes: obj["estMinutes"] as? Int)
    }

    // MARK: 一句话 → 多天规划

    /// 一句话变成多天、多项的规划，例如「下周一到周五每天晚上 8 点背 30 分钟单词，周六去咖啡馆复习电磁学」。
    /// 只发送这句话和今天的日期、星期，不发送已有计划。结果由用户在预览里确认后才添加。
    static func parsePlan(_ text: String, today: Date, calendar: Calendar) async throws -> [DSPlanDraft] {
        let c = calendar.dateComponents([.year, .month, .day], from: today)
        let todayKey = String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
        let weekday = ["周日", "周一", "周二", "周三", "周四", "周五", "周六"][calendar.component(.weekday, from: today) - 1]
        let system = """
        你把用户的一句话整理成日程。今天是 \(todayKey)（\(weekday)），一周从周一开始。
        只输出 JSON 对象：{"items": [ {"date": "yyyy-MM-dd", "title": 简短标题,
          "kind": "studyTask"|"weekly"|"gym"|"wordsTask", "start": "HH:mm" 或 null, "end": "HH:mm" 或 null,
          "place": "school"|"home"|"office"|"library"|"cafe"|"gym"|"outdoor"|"any", "weight": 1到5的整数} ]}
        规则：重复的安排（每天、每周一三、下周一到周五）展开成每一天一条，最多 60 条，只排今天到 60 天以内；
        没说日期就是今天；学习、复习、做题 → studyTask；运动 → gym；背单词 → wordsTask 且 start/end 为 null；其他 → weekly。
        学校、教室 → school；在家 → home；办公室、公司、打工 → office；校外图书馆 → library；咖啡馆 → cafe；健身房 → gym；
        跑步、散步、户外 → outdoor；否则 any。只有开始时间没有时长时默认 60 分钟。用户说重要、考试相关 → weight 4～5，默认 2。
        不要输出 JSON 以外的任何文字。
        """
        let raw = try await chat(system: system, user: text, json: true, maxTokens: 3000)
        let drafts = DSPlanDraft.parse(raw, today: today, calendar: calendar)
        guard !drafts.isEmpty else { throw DSAIError.badResponse }
        return drafts
    }

    // MARK: 一句话操作已有计划（添加 / 删除 / 移动 / 修改）

    /// 会发送：这句话、今天日期、14 天内已有项目的编号 / 日期 / 时间 / 标题 / 类型（不发地点、坐标、完成情况）。
    /// 结果只是预览，用户确认后由 DayLifecycle.applyAI 执行。
    static func parseCommands(_ text: String, refs: [DSAIItemRef], today: Date, calendar: Calendar) async throws -> [DSAICommand] {
        let c = calendar.dateComponents([.year, .month, .day], from: today)
        let todayKey = String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
        let weekday = ["周日", "周一", "周二", "周三", "周四", "周五", "周六"][calendar.component(.weekday, from: today) - 1]
        let hm = { (d: Date?) -> String in
            guard let d else { return "随时" }
            let x = calendar.dateComponents([.hour, .minute], from: d)
            return String(format: "%02d:%02d", x.hour ?? 0, x.minute ?? 0)
        }
        let list = refs.map { r -> String in
            let x = calendar.dateComponents([.year, .month, .day], from: r.date)
            let day = String(format: "%04d-%02d-%02d", x.year ?? 0, x.month ?? 0, x.day ?? 0)
            return "\(r.ref) | \(day) | \(hm(r.start))-\(r.end == nil ? "" : hm(r.end)) | \(r.title)"
        }.joined(separator: "\n")
        let system = """
        你根据用户的一句话修改日程。今天是 \(todayKey)（\(weekday)），一周从周一开始。
        已有项目（编号 | 日期 | 时间 | 标题）：
        \(list.isEmpty ? "（没有）" : list)
        只输出 JSON 对象：{"actions": [ ... ]}，每个动作是下面之一：
        {"op":"add","date":"yyyy-MM-dd","title":"…","kind":"studyTask"|"weekly"|"gym"|"wordsTask","start":"HH:mm"或null,"end":"HH:mm"或null,"place":"school"|"home"|"office"|"library"|"cafe"|"gym"|"outdoor"|"any","weight":1到5}
        {"op":"delete","ref":"编号"}
        {"op":"move","ref":"编号","date":"yyyy-MM-dd"}
        {"op":"update","ref":"编号","title":可选,"start":"HH:mm"可选,"end":"HH:mm"可选,"place":可选,"weight":可选}
        规则：删除、移动、修改只能引用上面列出的编号，找不到对应项目就不要输出；重复的安排展开成每天一条；最多 60 条；
        不确定的不要猜。不要输出 JSON 以外的任何文字。
        """
        let raw = try await chat(system: system, user: text, json: true, maxTokens: 3000)
        let commands = DSAICommand.parse(raw, refs: refs, today: today, calendar: calendar)
        guard !commands.isEmpty else { throw DSAIError.badResponse }
        return commands
    }

    // MARK: 底层请求

    private static func chat(system: String, user: String, json: Bool, maxTokens: Int) async throws -> String {
        guard isEnabled, let key = DSKeychain.read() else { throw DSAIError.noKey }
        var body: [String: Any] = [
            "model": model,
            "messages": [["role": "system", "content": system], ["role": "user", "content": user]],
            "temperature": json ? 0 : 0.7,
            "max_tokens": maxTokens,
            "stream": false
        ]
        if json { body["response_format"] = ["type": "json_object"] }
        var request = URLRequest(url: endpoint, timeoutInterval: 30)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)

        let data: Data, response: URLResponse
        do { (data, response) = try await URLSession.shared.data(for: request) }
        catch { throw DSAIError.network(error.localizedDescription) }
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard code == 200 else {
            let message = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])
                .flatMap { ($0["error"] as? [String: Any])?["message"] as? String } ?? "未知错误"
            throw DSAIError.http(code, message)
        }
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let choices = obj["choices"] as? [[String: Any]],
              let message = choices.first?["message"] as? [String: Any],
              let content = message["content"] as? String else { throw DSAIError.badResponse }
        return content.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

// MARK: - 钥匙串

enum DSKeychain {
    private static let service = "com.example.dailyscore.deepseek"

    static func save(_ value: String) throws {
        delete()
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: Data(value.utf8)
        ]
        let status = SecItemAdd(query as CFDictionary, nil)
        guard status == errSecSuccess else { throw DSAIError.network("钥匙串保存失败（\(status)）") }
    }

    static func read() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess,
              let data = item as? Data, let text = String(data: data, encoding: .utf8), !text.isEmpty else { return nil }
        return text
    }

    static func delete() {
        SecItemDelete([kSecClass as String: kSecClassGenericPassword,
                       kSecAttrService as String: service] as CFDictionary)
    }
}

extension DSDaySummary {
    static func parseDay(_ key: String) -> Date? {
        let p = key.split(separator: "-").compactMap { Int($0) }
        guard p.count == 3 else { return nil }
        return Calendar.current.date(from: DateComponents(year: p[0], month: p[1], day: p[2]))
    }
}
