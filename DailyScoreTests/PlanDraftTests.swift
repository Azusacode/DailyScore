// DailyScoreTests/PlanDraftTests.swift
// AI 一句话规划的解析：过滤过去 / 太远的日期、修正类型和时间、权重限制在 1～5。
import Testing
import Foundation
@testable import DailyScore

struct PlanDraftTests {
    var calendar: Calendar {
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Asia/Tokyo")!; return c
    }

    @Test func parsesAndFilters() {
        let today = calendar.date(from: DateComponents(year: 2026, month: 12, day: 4))!
        let raw = """
        {"items":[
          {"date":"2026-12-05","title":"咖啡馆复习电磁学","kind":"studyTask","start":"14:00","end":null,"place":"cafe","weight":9},
          {"date":"2026-12-03","title":"昨天的","kind":"weekly","start":null,"end":null,"place":"any","weight":2},
          {"date":"2027-06-01","title":"太远","kind":"weekly","start":null,"end":null,"place":"any","weight":2},
          {"date":"2026-12-04","title":"背单词","kind":"wordsTask","start":"20:00","end":"20:30","place":"home","weight":2},
          {"date":"2026-12-06","title":"跑步","kind":"exam","start":"07:00","end":"07:30","place":"outdoor","weight":0}
        ]}
        """
        let drafts = DSPlanDraft.parse(raw, today: today, calendar: calendar)
        #expect(drafts.map(\.draft.title) == ["背单词", "咖啡馆复习电磁学", "跑步"])
        #expect(drafts[0].draft.start == nil)                       // 背单词是随时类
        #expect(drafts[1].draft.place == .cafe)
        #expect(drafts[1].draft.weight == 5)                        // 9 → 5
        #expect(drafts[1].draft.end == drafts[1].draft.start!.addingTimeInterval(3600))
        #expect(drafts[2].draft.kind == .weekly)                    // 不允许的类型改成固定事项
        #expect(drafts[2].draft.weight == 1)
        #expect(drafts[2].draft.place == .outdoor && !PlaceKind.outdoor.needsCheck)
    }

    @Test func badJsonGivesEmpty() {
        #expect(DSPlanDraft.parse("不是 JSON", today: .now, calendar: calendar).isEmpty)
    }
}
