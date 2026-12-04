// DailyScoreWatch/DailyScoreWatchApp.swift
// Apple Watch 版：查看今日目标、签到、确认完成。数据全部来自配对的 iPhone。
import SwiftUI

@main
struct DailyScoreWatchApp: App {
    @State private var store = WatchStore()

    var body: some Scene {
        WindowGroup {
            NavigationStack {
                TodayWatchView()
            }
            .environment(store)
            .task { store.activate() }
        }
    }
}
