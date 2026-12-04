// DailyScore/Services/DSProgressExport.swift
// 把指定日期范围的 DayRecord 导出为 JSON（给网页写回用）或 CSV。
import Foundation
import SwiftData

/// 导出文件格式。
enum DSExportFormat {
    case json, csv

    var fileExtension: String {
        switch self {
        case .json: return "json"
        case .csv: return "csv"
        }
    }

    var displayName: String {
        switch self {
        case .json: return "JSON"
        case .csv: return "CSV"
        }
    }
}

enum DSExportError: Error, LocalizedError {
    case empty

    var errorDescription: String? {
        switch self {
        case .empty: return "这段时间还没有可导出的记录"
        }
    }
}

@MainActor
enum DSProgressExport {
    // MARK: 结构

    struct Payload: Codable {
        struct Day: Codable {
            struct Item: Codable {
                var id: String
                var status: String
                var completedAt: String?
                var focusMinutes: Int

                enum CodingKeys: String, CodingKey {
                    case id, status, completedAt, focusMinutes
                }

                func encode(to encoder: Encoder) throws {
                    var container = encoder.container(keyedBy: CodingKeys.self)
                    try container.encode(id, forKey: .id)
                    try container.encode(status, forKey: .status)
                    try container.encode(completedAt, forKey: .completedAt)
                    try container.encode(focusMinutes, forKey: .focusMinutes)
                }
            }

            var date: String
            var score: Int
            var lockedAt: String?
            var items: [Item]

            enum CodingKeys: String, CodingKey {
                case date, score, lockedAt, items
            }

            func encode(to encoder: Encoder) throws {
                var container = encoder.container(keyedBy: CodingKeys.self)
                try container.encode(date, forKey: .date)
                try container.encode(score, forKey: .score)
                try container.encode(lockedAt, forKey: .lockedAt)
                try container.encode(items, forKey: .items)
            }
        }

        var version: Int
        var days: [Day]
    }

    // MARK: 生成

    static func payload(days: [DayRecord], calendar: Calendar) -> Payload {
        let sorted = days.sorted { $0.date < $1.date }
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime]

        return Payload(version: 1, days: sorted.map { record in
            let result = DayLifecycle.score(record, calendar: calendar)
            let score = record.finalScore ?? result.score.total
            return Payload.Day(
                date: dateKey(record.date, calendar: calendar),
                score: score,
                lockedAt: record.planLockedAt.map { timeKey($0, calendar: calendar) },
                items: result.items.map { item in
                    Payload.Day.Item(
                        id: item.itemId,
                        status: statusKey(item.status),
                        completedAt: item.completedAt.map { formatter.string(from: $0) },
                        focusMinutes: item.focusSeconds / 60
                    )
                }
            )
        })
    }

    static func jsonData(days: [DayRecord], calendar: Calendar) throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        return try encoder.encode(payload(days: days, calendar: calendar))
    }

    static func csv(days: [DayRecord], calendar: Calendar) -> String {
        let sorted = days.sorted { $0.date < $1.date }
        var lines = ["日期,得分,等级,完成项,计划项,专注分钟"]
        for record in sorted {
            let result = DayLifecycle.score(record, calendar: calendar)
            let scored = result.items.filter { $0.isScored && $0.included }
            let done = scored.filter { $0.status == .done }.count
            let focusMinutes = result.items.reduce(0) { $0 + $1.focusSeconds } / 60
            let score = record.finalScore ?? result.score.total
            lines.append([
                dateKey(record.date, calendar: calendar),
                String(score),
                grade(for: score),
                String(done),
                String(scored.count),
                String(focusMinutes)
            ].joined(separator: ","))
        }
        return lines.joined(separator: "\n") + "\n"
    }

    /// 写到临时目录，返回可分享的文件 URL。
    static func writeFile(
        days: [DayRecord],
        format: DSExportFormat,
        calendar: Calendar
    ) throws -> URL {
        guard !days.isEmpty else { throw DSExportError.empty }
        let data: Data
        switch format {
        case .json:
            data = try jsonData(days: days, calendar: calendar)
        case .csv:
            data = Data(csv(days: days, calendar: calendar).utf8)
        }
        let stamp = dateKey(calendar.startOfDay(for: .now), calendar: calendar).replacingOccurrences(of: "-", with: "")
        let url = FileManager.default.temporaryDirectory
            .appending(path: "DailyScore-进度-\(stamp).\(format.fileExtension)")
        try data.write(to: url, options: .atomic)
        return url
    }

    /// 按总分推导等级（导出与回顾共用同一套阈值）。
    static func grade(for total: Int) -> String {
        switch total {
        case 90...: return "S"
        case 80..<90: return "A"
        case 65..<80: return "B"
        case 50..<65: return "C"
        default: return "D"
        }
    }

    // MARK: 工具

    static func dateKey(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    static func timeKey(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return String(format: "%02d:%02d", parts.hour ?? 0, parts.minute ?? 0)
    }

    private static func statusKey(_ status: ItemStatus) -> String {
        switch status {
        case .done: return "done"
        case .skipped: return "skipped"
        case .pending, .inProgress: return "pending"
        }
    }
}
