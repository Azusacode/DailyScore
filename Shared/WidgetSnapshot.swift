// Shared/WidgetSnapshot.swift
// App 与小组件共用：App 每次计划或打卡变化时写入，小组件只读。存放在 App Group 容器里。
import Foundation

struct WidgetSnapshot: Codable, Sendable, Equatable {
    struct Item: Codable, Sendable, Equatable, Identifiable {
        var id: String
        var title: String
        var kind: String          // ItemKind.rawValue
        var start: Date?
        var end: Date?
        var done: Bool
        var skipped: Bool
        var track: String?
    }

    var day: Date                 // 当天 00:00
    var total: Int                // 当前得分
    var grade: String
    var locked: Bool              // 是否已早间锁定
    var doneCount: Int
    var scoredCount: Int
    var items: [Item]             // 已计入、非提示类，按时间排序；随时类在最后
    var updatedAt: Date

    static let appGroup = "group.com.example.dailyscore"
    static let fileName = "widget_snapshot.json"

    static var fileURL: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)?
            .appending(path: fileName)
    }

    static func load() -> WidgetSnapshot? {
        guard let url = fileURL, let data = try? Data(contentsOf: url) else { return nil }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .secondsSince1970
        return try? decoder.decode(WidgetSnapshot.self, from: data)
    }

    func save() throws {
        guard let url = Self.fileURL else { return }
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .secondsSince1970
        try encoder.encode(self).write(to: url, options: .atomic)
    }

    /// 某一时刻：进行中的项目、接下来的项目
    func current(at date: Date) -> Item? {
        items.first { item in
            guard !item.done, !item.skipped, let s = item.start, let e = item.end else { return false }
            return s <= date && date < e
        }
    }

    func upcoming(after date: Date, limit: Int) -> [Item] {
        Array(items.filter { !$0.done && !$0.skipped && ($0.start.map { $0 > date } ?? false) }.prefix(limit))
    }

    /// 小组件时间线需要刷新的时刻：每个项目的开始和结束
    func refreshDates(after date: Date) -> [Date] {
        let all = items.flatMap { [$0.start, $0.end].compactMap { $0 } }.filter { $0 > date }
        return Array(Set(all)).sorted()
    }
}
