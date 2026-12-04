// WatchShared/WatchPayload.swift
// 手机 ↔ 手表共用的数据格式。手机是唯一的数据来源：
// - 手机每次计划或打卡变化后，把今天的摘要（WatchPayload）发给手表（WCSession applicationContext）
// - 手表上点「签到 / 完成」，把动作发回手机（sendMessage，手机不在身边时 transferUserInfo 排队），
//   由手机按原规则打卡（定位、评分都在手机上算），再把新的摘要发回来
import Foundation

struct WatchPayload: Codable, Sendable, Equatable {
    struct Item: Codable, Sendable, Equatable, Identifiable {
        var id: String
        var title: String
        var kind: String              // ItemKind.rawValue
        var start: Date?
        var end: Date?
        var done: Bool
        var skipped: Bool
        var attendance: Bool          // 课程 / 考试 / 自习时段：按钮叫「签到」；其他叫「完成」
        var weight: Double
        var completedAt: Date?
    }

    var day: Date                     // 当天 00:00
    var total: Int
    var grade: String
    var locked: Bool                  // 早间计划是否已确认
    var morning: Double
    var sleep: Double
    var tasks: Double
    var doneCount: Int
    var scoredCount: Int
    var items: [Item]                 // 已计入、非提示类，按时间排序，随时类在最后
    var updatedAt: Date

    // MARK: 消息键

    static let contextKey = "payload"
    static let actionKey = "action"
    static let itemKey = "itemId"
    static let sentAtKey = "sentAt"
    // 手表打卡时测到的位置（手机在后台拿不到定位，用手表的 GPS 判断地点）
    static let latKey = "lat"
    static let lonKey = "lon"
    static let accuracyKey = "acc"

    enum Action: String, Sendable {
        case complete      // 签到或完成（手机按项目类型处理）
        case refresh       // 手表请求最新摘要
    }

    // MARK: 编解码

    func encoded() throws -> Data {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        return try encoder.encode(self)
    }

    static func decode(_ data: Data) throws -> WatchPayload {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return try decoder.decode(WatchPayload.self, from: data)
    }
}

// MARK: - 按钮规则（与手机 ItemRowView 一致）

extension WatchPayload.Item {
    enum ActionState: Equatable, Sendable {
        case done                 // 已完成
        case skipped              // 已放弃
        case notYet(Date)         // 还没到时间（开始前 15 分钟才能点）
        case closed               // 签到已截止（过了结束时间）
        case available            // 现在可以点
    }

    static let earlyMinutes: Double = 15

    func actionState(now: Date) -> ActionState {
        if done { return .done }
        if skipped { return .skipped }
        guard let start else { return .available }          // 随时类：随时可完成
        let earliest = start.addingTimeInterval(-Self.earlyMinutes * 60)
        if now < earliest { return .notYet(earliest) }
        if attendance, let end, now > end { return .closed }
        return .available
    }

    var actionTitle: String { attendance ? "签到" : "完成" }
}

extension WatchPayload {
    /// 现在正在进行的项目（有时间、未完成、now 在 [开始, 结束] 内）
    func current(now: Date) -> Item? {
        items.first { item in
            guard !item.done, !item.skipped, let start = item.start, let end = item.end else { return false }
            return start <= now && now <= end
        }
    }

    /// 下一个还没开始的项目
    func next(now: Date) -> Item? {
        items.first { item in
            guard !item.done, !item.skipped, let start = item.start else { return false }
            return start > now
        }
    }

    /// 摘要是不是今天的（手机还没同步新的一天时，手表要提示）
    func isToday(now: Date, calendar: Calendar = .current) -> Bool {
        calendar.isDate(day, inSameDayAs: now)
    }
}
