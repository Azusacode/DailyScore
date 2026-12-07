// DailyScoreTests/QuietModeTests.swift
// 应用内免打扰：时段计算、提醒改成静默、早上的闹钟跳过被挡住的那天。
import Testing
import Foundation
@testable import DailyScore

@MainActor
struct QuietModeTests {
    var calendar: Calendar {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "Asia/Tokyo")!
        return c
    }

    func at(_ day: Int, _ hour: Int, _ minute: Int = 0) -> Date {
        calendar.date(from: DateComponents(year: 2026, month: 12, day: day, hour: hour, minute: minute))!
    }

    @Test func startStopAndAutoEnd() {
        let now = at(7, 10)
        var list = DSQuietMode.startingNow([], until: at(7, 12), now: now)
        #expect(list.count == 1)
        #expect(DSQuietMode.isQuiet(at: at(7, 11, 59), in: list))
        #expect(!DSQuietMode.isQuiet(at: at(7, 12), in: list))           // 到时间自动结束
        #expect(DSQuietMode.quietUntil(now, in: list) == at(7, 12))

        // 再开一次是替换，不是叠加
        list = DSQuietMode.startingNow(list, until: at(7, 11), now: now)
        #expect(list.count == 1 && list[0].end == at(7, 11))

        // 一次最多 24 小时
        let long = DSQuietMode.startingNow([], until: at(9, 10), now: now)
        #expect(long[0].end == at(8, 10))

        // 结束：正在生效的去掉，以后的保留
        let later = DSQuietWindow(id: "item:x", start: at(7, 15), end: at(7, 17), title: "面试")
        list = DSQuietMode.stopping(list + [later], now: at(7, 10, 30))
        #expect(list == [later])
        #expect(DSQuietMode.quietUntil(at(7, 10, 30), in: list) == nil)

        // 过期的自动清掉
        #expect(DSQuietMode.pruned(list, now: at(7, 18)).isEmpty)
    }

    @Test func chainedWindowsEndAtLastOne() {
        let a = DSQuietWindow(id: "manual", start: at(7, 9), end: at(7, 10), title: "手动开启")
        let b = DSQuietWindow(id: "item:exam", start: at(7, 9, 50), end: at(7, 12), title: "考试")
        #expect(DSQuietMode.quietUntil(at(7, 9, 30), in: [a, b]) == at(7, 12))
    }

    @Test func itemWindowToggle() throws {
        let now = at(7, 8)
        #expect(DSQuietMode.itemWindow(itemId: "a", title: "随时", start: nil, end: nil, now: now) == nil)
        #expect(DSQuietMode.itemWindow(itemId: "a", title: "已结束", start: at(7, 6), end: at(7, 7), now: now) == nil)
        let window = try #require(DSQuietMode.itemWindow(itemId: "c:exam", title: "期末考试",
                                                         start: at(7, 13), end: at(7, 15), now: now))
        #expect(window.id == "item:c:exam" && window.isItem)
        var list = DSQuietMode.toggling([], window, now: now)
        #expect(list == [window])
        list = DSQuietMode.toggling(list, window, now: now)
        #expect(list.isEmpty)
    }

    @Test func presetsOffersEndOfDayOnlyWhenFarEnough() {
        #expect(DSQuietMode.presets(now: at(7, 10), calendar: calendar).map(\.title) == ["1 小时", "2 小时", "3 小时", "到今天结束"])
        #expect(DSQuietMode.presets(now: at(7, 22), calendar: calendar).map(\.title) == ["1 小时", "2 小时", "3 小时"])
        #expect(DSQuietMode.presets(now: at(7, 10), calendar: calendar).last?.end == at(8, 0))
    }

    @Test func storageRoundTrip() throws {
        let defaults = try #require(UserDefaults(suiteName: "QuietModeTests"))
        defaults.removePersistentDomain(forName: "QuietModeTests")
        let list = DSQuietMode.startingNow([], until: .now.addingTimeInterval(3600), now: .now)
        DSQuietMode.save(list, defaults: defaults)
        #expect(DSQuietMode.load(defaults: defaults).count == 1)
        #expect(DSQuietMode.isQuietNow(defaults: defaults))
        DSQuietMode.save([], defaults: defaults)
        #expect(!DSQuietMode.isQuietNow(defaults: defaults))
        #expect(DSQuietMode.decode(Data("坏数据".utf8)).isEmpty)
    }

    @Test func remindersInsideWindowAreSilent() {
        let quiet = [DSQuietWindow(id: "manual", start: at(7, 9), end: at(7, 11), title: "手动开启")]
        func note(_ hour: Int, _ minute: Int = 0, strong: Bool) -> DSPlannedNotification {
            DSPlannedNotification(id: "ds.x", fireDate: at(7, hour, minute), title: "t", body: "b", strong: strong)
        }
        // 免打扰里：强提醒（闹钟）和普通提醒都变静默
        #expect(ReminderService.delivery(for: note(9, 50, strong: true), tier: .alarmKit, quiet: quiet) == .silent)
        #expect(ReminderService.delivery(for: note(10, 59, strong: false), tier: .alarmKit, quiet: quiet) == .silent)
        // 时段外照旧
        #expect(ReminderService.delivery(for: note(11, strong: true), tier: .alarmKit, quiet: quiet) == .alarm)
        #expect(ReminderService.delivery(for: note(8, 50, strong: true), tier: .timeSensitive, quiet: quiet) == .timeSensitive)
        #expect(ReminderService.delivery(for: note(8, 50, strong: true), tier: .standard, quiet: quiet) == .normal)
        #expect(ReminderService.delivery(for: note(12, strong: false), tier: .alarmKit, quiet: []) == .normal)
    }

    @Test func morningAlarmSkipsQuietMorning() throws {
        // 没有免打扰挡着：用每天重复的闹钟
        #expect(ReminderService.morningOnceDates(now: at(7, 22), hour: 8, minute: 0, quiet: [], calendar: calendar) == nil)
        let later = [DSQuietWindow(id: "manual", start: at(7, 9), end: at(7, 11), title: "手动开启")]
        #expect(ReminderService.morningOnceDates(now: at(7, 7), hour: 8, minute: 0, quiet: later, calendar: calendar) == nil)

        // 明早 7:30–10:00 考试：明天 8:00 不响，之后 6 天照常（单次闹钟）
        let exam = [DSQuietWindow(id: "item:exam", start: at(8, 7, 30), end: at(8, 10), title: "考试")]
        let once = try #require(ReminderService.morningOnceDates(now: at(7, 22), hour: 8, minute: 0,
                                                                 quiet: exam, calendar: calendar))
        #expect(!once.contains(at(8, 8)))
        #expect(once.first == at(9, 8))
        #expect(once.count == 6)
    }
}
