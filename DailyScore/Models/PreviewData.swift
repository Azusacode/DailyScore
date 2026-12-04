// DailyScore/Models/PreviewData.swift
import Foundation
import SwiftData

/// 预览与画布用的内存容器：一天示例数据，启动时构造一次。
@MainActor
enum PreviewData {
    static let calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Tokyo") ?? .gmt
        return calendar
    }()

    private static let store = makeStore()

    static var container: ModelContainer { store.container }
    static var day: DayRecord { store.day }

    private static func makeStore() -> (container: ModelContainer, day: DayRecord) {
        let schema = Schema([DayRecord.self, PlannedItem.self, SavedPlace.self])
        let configuration = ModelConfiguration(schema: schema, isStoredInMemoryOnly: true)
        let container: ModelContainer
        do {
            container = try ModelContainer(for: schema, configurations: [configuration])
        } catch {
            fatalError("预览数据容器创建失败：\(error)")
        }
        let day = seed(in: container.mainContext)
        return (container, day)
    }

    private static func seed(in context: ModelContext) -> DayRecord {
        let base = calendar.date(from: DateComponents(year: 2026, month: 12, day: 3)) ?? Date()
        func at(_ hour: Int, _ minute: Int) -> Date {
            calendar.date(bySettingHour: hour, minute: minute, second: 0, of: base) ?? base
        }

        let record = DayRecord(date: base, planLockedAt: at(8, 12), suggestedWeight: 22)

        let items: [PlannedItem] = [
            {
                let item = PlannedItem(
                    itemId: "c:2026-12-03:09:00",
                    title: "示例课程",
                    kindRaw: ItemKind.classSession.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: at(9, 0),
                    end: at(10, 30),
                    weight: 2,
                    strongAlert: true,
                    statusRaw: ItemStatus.done.rawValue,
                    completedAt: at(8, 58),
                    locationMatchRaw: LocationMatch.inPlace.rawValue
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "c:2026-12-03:11:00",
                    title: "示例课程 B",
                    kindRaw: ItemKind.classSession.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: at(11, 0),
                    end: at(12, 30),
                    weight: 2,
                    strongAlert: true
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "r:study-slot",
                    title: "自习时段",
                    kindRaw: ItemKind.studySlot.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: at(13, 0),
                    end: at(15, 0),
                    weight: 2
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "t:jt:1",
                    title: "考试A 语法练习",
                    kindRaw: ItemKind.studyTask.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: at(15, 30),
                    end: at(16, 30),
                    weight: 5,
                    estMinutes: 60,
                    track: "jt",
                    statusRaw: ItemStatus.inProgress.rawValue,
                    focusStartedAt: at(15, 32)
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "t:dk:2",
                    title: "考试B 练习",
                    kindRaw: ItemKind.studyTask.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: at(16, 40),
                    end: at(17, 40),
                    weight: 5,
                    estMinutes: 60,
                    track: "dk"
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "t:ip:3",
                    title: "英语写作练习",
                    kindRaw: ItemKind.studyTask.rawValue,
                    placeRaw: PlaceKind.home.rawValue,
                    start: at(18, 30),
                    end: at(19, 30),
                    weight: 5,
                    estMinutes: 60,
                    track: "ip",
                    statusRaw: ItemStatus.done.rawValue,
                    completedAt: at(19, 20),
                    locationMatchRaw: LocationMatch.inPlace.rawValue,
                    focusSeconds: 3600
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "r:rt-gym",
                    title: "健身",
                    kindRaw: ItemKind.gym.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: at(20, 0),
                    end: at(21, 0),
                    weight: 3
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "y:words",
                    title: "英语单词 50 个",
                    kindRaw: ItemKind.wordsTask.rawValue,
                    placeRaw: PlaceKind.any.rawValue,
                    weight: 3
                )
                item.day = record
                return item
            }(),
            {
                let item = PlannedItem(
                    itemId: "n:attendance",
                    title: "出席警告：示例课程 还差 1 次",
                    kindRaw: ItemKind.notice.rawValue,
                    placeRaw: PlaceKind.any.rawValue,
                    weight: 0
                )
                item.day = record
                return item
            }(),
        ]

        record.items = items
        context.insert(record)
        try? context.save()
        return record
    }
}
