// DailyScoreTests/AICommandTests.swift
// AI 一句话操作：解析删除 / 移动 / 修改 / 添加，丢掉不存在的编号；确认后执行。
import Testing
import Foundation
import SwiftData
@testable import DailyScore

@MainActor
struct AICommandTests {
    let base = DayEditingTests()
    var calendar: Calendar { base.calendar }

    @Test func parseAndApply() throws {
        let (ctx, record) = try base.makeDay(locked: false)
        _ = try DayLifecycle.addItem(DSItemDraft(title: "跑步", kind: .gym,
                                                 start: calendar.date(bySettingHour: 7, minute: 0, second: 0, of: record.date),
                                                 end: calendar.date(bySettingHour: 7, minute: 30, second: 0, of: record.date),
                                                 place: .outdoor, weight: 2),
                                     to: record, context: ctx, calendar: calendar)
        let refs = DayLifecycle.aiItemRefs(now: record.date, context: ctx, calendar: calendar)
        let run = try #require(refs.first { $0.title == "跑步" })
        let key = DSMonthMarks.key(record.date, calendar: calendar)
        let raw = """
        {"actions":[
          {"op":"update","ref":"\(run.ref)","start":"08:00","weight":4},
          {"op":"delete","ref":"zz9"},
          {"op":"add","date":"\(key)","title":"背单词","kind":"wordsTask","start":null,"end":null,"place":"home","weight":2}
        ]}
        """
        let commands = DSAICommand.parse(raw, refs: refs, today: record.date, calendar: calendar)
        #expect(commands.map(\.op) == [.update, .add])          // 不存在的编号被丢掉
        #expect(commands[0].patch.title == nil && commands[0].patch.weight == 4)
        let result = DayLifecycle.applyAI(commands, now: record.date, context: ctx, calendar: calendar)
        #expect(result.done == 2 && result.failures.isEmpty)
        let updated = try #require(record.items.first { $0.title == "跑步" })
        #expect(calendar.component(.hour, from: updated.start!) == 8)
        #expect(calendar.component(.minute, from: updated.end!) == 30)      // 时长保持 30 分钟
        #expect(updated.place == .outdoor)                                    // 没提到的字段不变
        #expect(record.items.contains { $0.title == "背单词" })

        let delete = DSAICommand.parse(#"{"actions":[{"op":"delete","ref":"\#(run.ref)"}]}"#, refs: refs, today: record.date, calendar: calendar)
        _ = DayLifecycle.applyAI(delete, now: record.date, context: ctx, calendar: calendar)
        #expect(!record.items.contains { $0.title == "跑步" })
    }

    @Test func ieltsProgressMath() {
        let p = DSIeltsProgress(totalWords: 2820, dailyWords: 20, doneDays: 7)
        #expect(p.totalDays == 141 && p.currentDay == 8 && p.remainingDays == 134 && p.learnedWords == 140)
        #expect(DSIeltsWords.dayNumber("iw:12") == 12 && DSIeltsWords.dayNumber("ip:3") == nil)
    }
}
