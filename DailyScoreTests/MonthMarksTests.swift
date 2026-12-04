// DailyScoreTests/MonthMarksTests.swift
// 月视图标记：用测试里自带的小快照，不依赖个人数据（公开版也能跑）。
import Testing
import Foundation
@testable import DailyScore

struct MonthMarksTests {
    var calendar: Calendar {
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Asia/Tokyo")!; return c
    }
    func d(_ m: Int, _ day: Int, _ y: Int = 2026) -> Date { calendar.date(from: DateComponents(year: y, month: m, day: day))! }

    let json = """
    {"version":4,
     "weeks":{"2026-11-30":{"note":"","rows":[
        {"id":"r1","start":"09:00","end":"10:30","cells":["","课A","","","","",""],"tags":["","blue","","","","",""],"done":[false,false,false,false,false,false,false]},
        {"id":"r2","start":"10:40","end":"12:10","cells":["","","","【考试】课B","","",""],"tags":["","","","red","","",""],"done":[false,false,false,false,false,false,false]}]}},
     "events":[{"id":"h1","date":"2026-12-26","end":"2027-01-03","kind":"holiday","title":"冬季休業","time":"","endTime":""},
               {"id":"x1","date":"2027-01-27","end":"","kind":"exam","title":"試験準備日","time":"","endTime":""}],
     "rules":[{"id":"w1","title":"打工","kind":"work","freq":"weekly","days":[1,5],"time":"15:30","endTime":"23:00","from":"2026-12-01","until":"2026-12-31","skip":["2026-12-05"],"study":false}]}
    """

    @Test func marksFromSnapshot() throws {
        let snapshot = try PlannerSnapshot.load(from: Data(json.utf8))
        let tue = DSMonthMarks.mark(for: d(12, 1), snapshot: snapshot, calendar: calendar)
        #expect(tue.classes && tue.work && !tue.holiday)                                   // 周二：课 + 打工（拼色）
        #expect(DSMonthMarks.mark(for: d(12, 3), snapshot: snapshot, calendar: calendar).exam)   // 红色「考试」格子
        #expect(!DSMonthMarks.mark(for: d(12, 5), snapshot: snapshot, calendar: calendar).work)  // skip 的那天
        #expect(DSMonthMarks.mark(for: d(1, 2, 2027), snapshot: snapshot, calendar: calendar).holiday)
        #expect(!DSMonthMarks.mark(for: d(1, 27, 2027), snapshot: snapshot, calendar: calendar).exam) // 準備日不算考试
        let month = DSMonthMarks.marks(month: d(12, 10), snapshot: snapshot, calendar: calendar)
        #expect(month.keys.allSatisfy { calendar.component(.month, from: $0) == 12 })
        #expect(month[d(12, 28)]?.holiday == true)
    }
}
