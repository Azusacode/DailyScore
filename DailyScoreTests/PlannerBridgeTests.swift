// DailyScoreTests/PlannerBridgeTests.swift（公开版：空白数据，用户自己添加项目）
import Testing
import Foundation
@testable import DailyScore

struct PlannerBridgeTests {
    let calendar: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return c
    }()

    func date(_ y: Int, _ m: Int, _ d: Int) -> Date {
        calendar.date(from: DateComponents(year: y, month: m, day: d))!
    }

    /// 公开版不带任何个人课表、规则或学习计划：每天生成的计划都是空的。
    @Test func emptyDataGivesEmptyPlan() throws {
        let bridge = try PlannerBridge.load()
        for d in [date(2026, 12, 2), date(2026, 12, 6), date(2027, 3, 1)] {
            let plan = try bridge.dayPlan(for: d, today: date(2026, 12, 2), calendar: calendar)
            #expect(plan.items.isEmpty)
        }
    }
}
