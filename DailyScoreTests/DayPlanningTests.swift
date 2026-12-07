// DailyScoreTests/DayPlanningTests.swift
// 作息目标、权重 1～5、提前规划（未来的天、复制）、导入重排保留自建项目、提醒每天排一次。
import Testing
import Foundation
import SwiftData
@testable import DailyScore

@MainActor
struct DayPlanningTests {
    let base = DayEditingTests()
    var calendar: Calendar { base.calendar }
    var today: Date { calendar.date(from: DateComponents(year: 2026, month: 12, day: 3, hour: 7))! }

    func context() throws -> ModelContext {
        let container = try ModelContainer(for: DayRecord.self, PlannedItem.self, SavedPlace.self,
                                           configurations: ModelConfiguration(isStoredInMemoryOnly: true))
        return ModelContext(container)
    }

    func day(_ offset: Int) -> Date {
        calendar.date(byAdding: .day, value: offset, to: calendar.startOfDay(for: today))!
    }

    // MARK: 作息目标

    @Test func sleepGoalShiftsTiers() {
        let goal = DSSleepGoal(bedtimeMinutes: -60, durationMinutes: 480)   // 23:00、8 小时
        let rules = ScoringRules.standard.with(sleepGoal: goal)
        #expect(rules.bedtimeTiers.map(\.minutesAfterMidnight) == [-60, -30, 0])
        #expect(rules.durationTiers.map(\.minutes) == [480, 420, 360])
        #expect(rules.sleepMax == 10)
        #expect(rules.morningMax + rules.sleepMax + rules.tasksMax == 100)
        #expect(goal.bedtimeText == "23:00")
    }

    @Test func sleepGoalScoring() {
        let dayStart = calendar.startOfDay(for: today)
        let rules = ScoringRules.standard.with(sleepGoal: DSSleepGoal(bedtimeMinutes: -60, durationMinutes: 480))
        func input(_ bedMinutes: Int, _ asleep: Int) -> ScoringDayInput {
            ScoringDayInput(date: dayStart, planLockedAt: nil, suggestedWeight: 0, items: [],
                            screenTimePenalty: 0,
                            sleepStart: dayStart.addingTimeInterval(Double(bedMinutes) * 60), asleepMinutes: asleep)
        }
        #expect(ScoringEngine.score(input(-70, 490), rules: rules, calendar: calendar).sleep == 10)  // 22:50 睡、8h10m
        #expect(ScoringEngine.score(input(-20, 430), rules: rules, calendar: calendar).sleep == 4)   // 晚 40 分 1 + 少 50 分 3
        #expect(ScoringEngine.score(input(-40, 430), rules: rules, calendar: calendar).sleep == 6)   // 晚 20 分 3 + 少 50 分 3
        #expect(ScoringEngine.score(input(10, 300), rules: rules, calendar: calendar).sleep == 0)    // 晚 70 分、5 小时
        // 出厂标准不变：24:00 / 7 小时
        #expect(ScoringEngine.score(input(-10, 425), rules: .standard, calendar: calendar).sleep == 10)
    }

    // MARK: 权重

    @Test func builtInWeightEditableBeforeLock() throws {
        let (ctx, record) = try base.makeDay(locked: false)
        let course = record.items.first { $0.itemId == "c:1" }!
        #expect(DayLifecycle.canEditWeight(course, in: record))
        var draft = DSItemDraft(from: course)
        draft.weight = 5
        try DayLifecycle.updateItem(course, with: draft, in: record, context: ctx, calendar: calendar,
                                    now: calendar.date(byAdding: .hour, value: 1, to: record.date)!)
        #expect(course.weight == 5)
        #expect(course.kind == .classSession)          // 网页排的项目类型仍然不能改
        draft.weight = 9
        try DayLifecycle.updateItem(course, with: draft, in: record, context: ctx, calendar: calendar,
                                    now: calendar.date(byAdding: .hour, value: 1, to: record.date)!)
        #expect(course.weight == 5)                     // 上限 5
        #expect(record.suggestedWeight == 7)            // 分母下限仍按网页原始权重（2 + 5）
    }

    @Test func customWeightUpToFiveAndLockedFrozen() throws {
        let (ctx, record) = try base.makeDay(locked: false)
        let item = try DayLifecycle.addItem(DSItemDraft(title: "刷题", kind: .studyTask, weight: 5),
                                            to: record, context: ctx, calendar: calendar)
        #expect(item.weight == 5)
        let (ctx2, locked) = try base.makeDay(locked: true)
        let course = locked.items.first { $0.itemId == "c:1" }!
        #expect(!DayLifecycle.canEditWeight(course, in: locked))
        var draft = DSItemDraft(from: course); draft.weight = 1
        try DayLifecycle.updateItem(course, with: draft, in: locked, context: ctx2, calendar: calendar,
                                    now: calendar.date(byAdding: .hour, value: 9, to: locked.date)!)
        #expect(course.weight == 2)
    }

    // MARK: 未来的天

    @Test func rolesAndPlanningRange() throws {
        let ctx = try context()
        #expect(DayLifecycle.role(of: day(-1), now: today, calendar: calendar) == .past)
        #expect(DayLifecycle.role(of: day(0), now: today, calendar: calendar) == .today)
        #expect(DayLifecycle.role(of: day(3), now: today, calendar: calendar) == .future)
        #expect(try DayLifecycle.dayForPlanning(day(-2), now: today, context: ctx, calendar: calendar) == nil)
        #expect(try DayLifecycle.dayForPlanning(day(30), now: today, context: ctx, calendar: calendar) == nil)
        let future = try #require(try DayLifecycle.dayForPlanning(day(2), now: today, context: ctx, calendar: calendar))
        #expect(future.planLockedAt == nil)
        #expect(DayLifecycle.canPlan(future, now: today, calendar: calendar))
        #expect(!DayLifecycle.canCheckIn(future, now: today, calendar: calendar))
        let week = DayLifecycle.weekDays(containing: day(0), calendar: calendar)
        #expect(week.count == 7)
        #expect(calendar.component(.weekday, from: week[0]) == 2)   // 周一开始
    }

    @Test func copyItemToOtherDays() throws {
        let ctx = try context()
        let todayRecord = try DayLifecycle.ensureDay(day(0), context: ctx, calendar: calendar)
        let at = { (h: Int, m: Int) in self.calendar.date(bySettingHour: h, minute: m, second: 0, of: self.day(0))! }
        let source = try DayLifecycle.addItem(
            DSItemDraft(title: "图书馆复习", kind: .studyTask, start: at(19, 0), end: at(20, 30), place: .school, weight: 4),
            to: todayRecord, context: ctx, calendar: calendar)
        let n = try DayLifecycle.copyItem(source, to: [day(1), day(2), day(-1), day(0), day(2)],
                                          now: today, context: ctx, calendar: calendar)
        #expect(n == 2)                                   // 过去的天、当天本身、重复的日期都跳过
        let tomorrow = try #require(try DayLifecycle.fetchDay(day(1), context: ctx))
        let copy = try #require(tomorrow.items.first { $0.title == "图书馆复习" })
        #expect(copy.itemId.hasPrefix("u:"))
        #expect(copy.weight == 4 && copy.place == .school && copy.kind == .studyTask)
        #expect(calendar.component(.hour, from: copy.start!) == 19)
        #expect(calendar.isDate(copy.start!, inSameDayAs: day(1)))
        // 再复制一次不会重复
        #expect(try DayLifecycle.copyItem(source, to: [day(1)], now: today, context: ctx, calendar: calendar) == 0)
    }

    @Test func copyBuiltInClassBecomesWeekly() throws {
        let (ctx, record) = try base.makeDay(locked: false)
        let course = record.items.first { $0.itemId == "c:1" }!
        let tomorrow = calendar.date(byAdding: .day, value: 1, to: record.date)!
        #expect(try DayLifecycle.copyItem(course, to: [tomorrow], now: record.date, context: ctx, calendar: calendar) == 1)
        let copy = try #require(try DayLifecycle.fetchDay(tomorrow, context: ctx)?.items.first { $0.title == "课" })
        #expect(copy.kind == .weekly)
    }

    // MARK: 导入重排

    @Test func regenerateKeepsCustomItems() throws {
        let ctx = try context()
        let future = try #require(try DayLifecycle.dayForPlanning(day(2), now: today, context: ctx, calendar: calendar))
        try DayLifecycle.addItem(DSItemDraft(title: "自己加的", kind: .weekly), to: future, context: ctx, calendar: calendar)
        let plannedCount = future.items.filter { !DayLifecycle.isCustom($0) }.count
        let same = try DayLifecycle.regenerateKeepingCustom(future, now: today, context: ctx, calendar: calendar)
        #expect(same === future)                          // 原地更新，记录本身不删
        #expect(future.items.contains { $0.title == "自己加的" })
        #expect(future.items.filter { !DayLifecycle.isCustom($0) }.count == plannedCount)
        #expect(try DayLifecycle.regenerateUpcoming(now: today, context: ctx, calendar: calendar) == 1)
    }

    @Test func regenerateSkipsDeletedAndKeepsExcluded() throws {
        let ctx = try context()
        let future = try #require(try DayLifecycle.dayForPlanning(day(2), now: today, context: ctx, calendar: calendar))
        let planned = future.items.filter { !DayLifecycle.isCustom($0) && $0.kind != .notice }
        guard planned.count >= 2 else { return }          // 公开版是空白计划，没有可删的项目
        let gone = planned[0].itemId, off = planned[1].itemId
        try DayLifecycle.deleteItem(planned[0], from: future, context: ctx, calendar: calendar)
        planned[1].included = false
        _ = try DayLifecycle.regenerateKeepingCustom(future, now: today, context: ctx, calendar: calendar)
        #expect(!future.items.contains { $0.itemId == gone })                         // 删掉的不会再加回来
        #expect(future.items.first { $0.itemId == off }?.included == false)            // 不计入的保持不计入
    }

    // MARK: 提醒

    @Test func remindersScheduledOncePerDay() throws {
        let (_, record) = try base.makeDay(locked: false)
        let defaults = UserDefaults(suiteName: "test.reminders.\(UUID().uuidString)")!
        #expect(DayLifecycle.scheduleRemindersIfNeeded(record, calendar: calendar, defaults: defaults))
        #expect(!DayLifecycle.scheduleRemindersIfNeeded(record, calendar: calendar, defaults: defaults))
    }
}

// 英语单词等网页任务：App 里打的勾要回写给排程，否则一直排同一天
@MainActor
struct AppTaskDoneTests {
    @Test func mergesWithoutOverridingWebDates() throws {
        let snapshot = #"{"version":1,"taskDone":{"iw:1":"2026-11-16"}}"#.data(using: .utf8)!
        let merged = PlannerBridge.merging(["iw:1": "2026-12-01", "iw:3": "2026-12-04"], into: snapshot)
        let root = try #require(try JSONSerialization.jsonObject(with: merged) as? [String: Any])
        let done = try #require(root["taskDone"] as? [String: String])
        #expect(done["iw:1"] == "2026-11-16")
        #expect(done["iw:3"] == "2026-12-04")
    }

    @Test func ieltsAdvancesAfterAppCompletion() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        // 自带的小数据：30 个词、每天 10 个，从 12/1 开始（不依赖个人数据）
        let base = try PlannerBridge.load()
        let snapshot = #"{"version":4,"weeks":{},"events":[],"rules":[],"taskDone":{},"customTasks":[],"ielts":{"start":"2026-12-01"}}"#
        let tracks = #"{"source":"test","tracks":[{"id":"iw","name":"单词","weight":3}],"ielts":{"words":30,"daily":10},"jtPlan":[],"dkPlan":[]}"#
        var bridge = PlannerBridge(snapshot: Data(snapshot.utf8), tracks: Data(tracks.utf8), script: base.script)
        let day = calendar.date(from: DateComponents(year: 2026, month: 12, day: 4))!
        func words(_ b: PlannerBridge) throws -> [String] {
            try b.dayPlan(for: day, today: day, calendar: calendar).items
                .filter { $0.id.hasPrefix("t:iw:") }.map(\.id)
        }
        let before = try words(bridge)
        #expect(before.first == "t:iw:1")                       // 一直没打勾：永远排第 1 天
        bridge.appTaskDone = ["iw:1": "2026-12-01", "iw:2": "2026-12-02"]
        #expect(try words(bridge).first == "t:iw:3")            // App 里打过勾后往后排
    }
}
