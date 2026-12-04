// DailyScoreTests/StatsCategoriesTests.swift
// 学习任务完成率：关键词归类、完成比例、tracks.json 里的学习线、UserDefaults 存取。
import Testing
import Foundation
@testable import DailyScore

struct StatsCategoriesTests {
    private func category(
        id: String = "c:math",
        name: String = "数学",
        keywords: [String] = ["数学"],
        track: String? = nil
    ) -> DSStatsCategory {
        DSStatsCategory(id: id, name: name, keywords: keywords, colorHex: "#FF8800")
    }

    private func item(
        _ title: String,
        track: String? = nil,
        scored: Bool = true,
        done: Bool = false
    ) -> DSStatsCategoryItem {
        DSStatsCategoryItem(title: title, track: track, isScored: scored, isDone: done)
    }

    @Test func splitsKeywords() {
        #expect(DSStatsCategoryMath.keywords(from: "数学 微积分,线代，数学") == ["数学", "微积分", "线代"])
        #expect(DSStatsCategoryMath.keywords(from: "   ") == [])
    }

    @Test func customCategoryMatchesAnyKeyword() {
        let math = category(keywords: ["数学", "Math"])
        #expect(DSStatsCategoryMath.matches(item("数学练习"), math))
        #expect(DSStatsCategoryMath.matches(item("Math 复盘"), math))       // 英文不区分大小写
        #expect(!DSStatsCategoryMath.matches(item("跑步"), math))
        #expect(!DSStatsCategoryMath.matches(item("数学练习", scored: false), math))  // 不计分的不算
    }

    @Test func builtInCategoryMatchesTrack() {
        let dk = category(id: "dk", name: "考试B", keywords: [])
        #expect(DSStatsCategoryMath.matches(item("电磁学", track: "dk"), dk))
        #expect(!DSStatsCategoryMath.matches(item("电磁学", track: "ip"), dk))
        #expect(!DSStatsCategoryMath.matches(item("电磁学", track: "dk", scored: false), dk))
    }

    @Test func rateUsesDoneOverScored() {
        let math = category(keywords: ["数学", "Math"])
        let items = [
            item("数学练习", track: "dk", done: true),
            item("Math 复盘", done: false),
            item("跑步", done: true),
            item("数学但不计分", scored: false, done: true)
        ]
        let rate = DSStatsCategoryMath.rate(items: items, category: math)
        #expect(rate == 0.5)
        let count = DSStatsCategoryMath.count(items: items, category: math)
        #expect(count == (done: 1, total: 2))
    }

    @Test func emptyCategoryHasNoRate() {
        let iw = category(id: "iw", name: "英语单词", keywords: [])
        #expect(DSStatsCategoryMath.rate(items: [item("数学练习", track: "dk", done: true)], category: iw) == nil)
        let count = DSStatsCategoryMath.count(items: [], category: iw)
        #expect(count == (done: 0, total: 0))
    }

    @Test func oneItemCanBelongToSeveralCategories() {
        let math = category(keywords: ["数学"])
        let review = category(id: "c:review", name: "复盘", keywords: ["复盘"])
        let sample = item("数学复盘", done: true)
        #expect(DSStatsCategoryMath.matches(sample, math))
        #expect(DSStatsCategoryMath.matches(sample, review))
        #expect(DSStatsCategoryMath.rate(items: [sample], category: math) == 1)
        #expect(DSStatsCategoryMath.rate(items: [sample], category: review) == 1)
    }

    @Test func trackIDsComeFromTracksJSON() {
        let json = #"{"tracks":[{"id":"dk"},{"id":"ip"},{"id":"jt"}]}"#
        let data = Data(json.utf8)
        let ids = DSStatsCategoryStore.trackIDs(from: data)
        #expect(ids == ["dk", "ip", "jt"])
        // 只显示 tracks.json 里存在的 + my
        let builtIns = DSStatsCategoryStore.builtInOrder.filter { $0 == "my" || ids.contains($0) }
        #expect(builtIns == ["dk", "ip", "my"])
        #expect(!builtIns.contains("iw"))
    }

    @Test func persistsCustomCategoriesAndHiddenTracks() {
        let suite = "StatsCategoriesTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)

        let custom = [
            DSStatsCategory(id: "c:a", name: "数学", keywords: ["数学", "微积分"], colorHex: "#FF0000"),
            DSStatsCategory(id: "c:b", name: "英语", keywords: ["英语"], colorHex: "#00FF00")
        ]
        DSStatsCategoryStore.saveCustom(custom, defaults: defaults)
        #expect(DSStatsCategoryStore.loadCustom(defaults: defaults) == custom)

        DSStatsCategoryStore.saveHiddenIDs(["dk", "c:a"], defaults: defaults)
        #expect(DSStatsCategoryStore.loadHiddenIDs(defaults: defaults) == Set(["dk", "c:a"]))

        DSStatsCategoryStore.saveCustom([], defaults: defaults)
        #expect(DSStatsCategoryStore.loadCustom(defaults: defaults).isEmpty)
    }
}
