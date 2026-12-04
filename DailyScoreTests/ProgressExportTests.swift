// DailyScoreTests/ProgressExportTests.swift
import Testing
import Foundation
import SwiftData
@testable import DailyScore

@MainActor
struct ProgressExportTests {
    let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return calendar
    }()

    private func makeContainer() throws -> ModelContainer {
        try ModelContainer(
            for: DayRecord.self, PlannedItem.self, SavedPlace.self,
            configurations: ModelConfiguration(isStoredInMemoryOnly: true)
        )
    }

    private func makeDay(
        _ date: Date,
        lockedAt: Date?,
        score: Int,
        status: ItemStatus,
        focusSeconds: Int
    ) -> DayRecord {
        let record = DayRecord(date: date, planLockedAt: lockedAt, suggestedWeight: 5, finalScore: score)
        let start = calendar.date(bySettingHour: 14, minute: 0, second: 0, of: date)
        let end = calendar.date(bySettingHour: 15, minute: 0, second: 0, of: date)
        let item = PlannedItem(
            itemId: "t:jt:1",
            title: "考试A 文法",
            kindRaw: ItemKind.studyTask.rawValue,
            placeRaw: PlaceKind.school.rawValue,
            start: start,
            end: end,
            weight: 5,
            estMinutes: 60,
            track: "jt",
            statusRaw: status.rawValue,
            completedAt: status == .done ? start?.addingTimeInterval(40 * 60) : nil,
            focusSeconds: focusSeconds
        )
        record.items = [item]
        return record
    }

    @Test func jsonFieldsAndNulls() throws {
        let container = try makeContainer()
        let context = container.mainContext
        let day1 = makeDay(
            calendar.date(from: DateComponents(year: 2026, month: 12, day: 1))!,
            lockedAt: calendar.date(bySettingHour: 8, minute: 10, second: 0,
                                    of: calendar.date(from: DateComponents(year: 2026, month: 12, day: 1))!),
            score: 100, status: .done, focusSeconds: 3600
        )
        let day2 = makeDay(
            calendar.date(from: DateComponents(year: 2026, month: 12, day: 2))!,
            lockedAt: nil, score: 0, status: .pending, focusSeconds: 0
        )
        context.insert(day1)
        context.insert(day2)
        try context.save()

        let data = try DSProgressExport.jsonData(days: [day2, day1], calendar: calendar)
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        #expect(root["version"] as? Int == 1)

        let days = try #require(root["days"] as? [[String: Any]])
        #expect(days.count == 2)
        #expect(days[0]["date"] as? String == "2026-12-01")
        #expect(days[0]["score"] as? Int == 100)
        #expect(days[0]["lockedAt"] as? String == "08:10")

        let items = try #require(days[0]["items"] as? [[String: Any]])
        #expect(items.count == 1)
        #expect(items[0]["id"] as? String == "t:jt:1")
        #expect(items[0]["status"] as? String == "done")
        #expect((items[0]["completedAt"] as? String)?.hasPrefix("2026-12-01T") == true)
        #expect(items[0]["focusMinutes"] as? Int == 60)

        #expect(days[1]["lockedAt"] is NSNull)
        #expect(days[1]["score"] as? Int == 0)

        let pendingItems = try #require(days[1]["items"] as? [[String: Any]])
        #expect(pendingItems[0]["status"] as? String == "pending")
        #expect(pendingItems[0]["completedAt"] is NSNull)
    }

    @Test func csvHeaderAndRows() throws {
        let container = try makeContainer()
        let context = container.mainContext
        let day1 = makeDay(
            calendar.date(from: DateComponents(year: 2026, month: 12, day: 1))!,
            lockedAt: nil, score: 100, status: .done, focusSeconds: 3600
        )
        let day2 = makeDay(
            calendar.date(from: DateComponents(year: 2026, month: 12, day: 2))!,
            lockedAt: nil, score: 0, status: .pending, focusSeconds: 0
        )
        context.insert(day1)
        context.insert(day2)
        try context.save()

        let csv = DSProgressExport.csv(days: [day1, day2], calendar: calendar)
        let lines = csv.split(separator: "\n")
        #expect(lines.count == 3)
        #expect(lines[0] == "日期,得分,等级,完成项,计划项,专注分钟")
        #expect(lines[1].hasPrefix("2026-12-01,100,S,"))
        #expect(lines[1].hasSuffix(",1,1,60"))
        #expect(lines[2].hasPrefix("2026-12-02,0,D,"))
        #expect(lines[2].hasSuffix(",0,1,0"))
    }
}
