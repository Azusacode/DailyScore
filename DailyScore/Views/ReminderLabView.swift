// DailyScore/Views/ReminderLabView.swift
import SwiftUI

struct ReminderLabView: View {
    @State private var log: [String] = []

    var body: some View {
        List {
            Section {
                Text("步骤：先点两个「授权」，然后打开勿扰模式、锁屏，等待提醒。把每一层是否弹出、有没有声音告诉 Claude。")
                    .font(.callout)
                    .foregroundStyle(.secondary)
            }
            Section("① AlarmKit 系统闹钟") {
                Button("授权闹钟") { run { await ReminderLab.alarmAuthorization() } }
                Button("60 秒后响闹钟") { run { await ReminderLab.scheduleAlarm(after: 60) } }
            }
            Section("② 时效性通知 / ③ 普通通知") {
                Button("授权通知") { run { await ReminderLab.notificationAuthorization() } }
                Button("60 秒后发时效性通知") { run { await ReminderLab.scheduleNotification(after: 60, timeSensitive: true) } }
                Button("90 秒后发普通通知") { run { await ReminderLab.scheduleNotification(after: 90, timeSensitive: false) } }
            }
            Section("结果") {
                if log.isEmpty {
                    Text("还没有操作").foregroundStyle(.secondary)
                }
                ForEach(Array(log.enumerated().reversed()), id: \.offset) { _, line in
                    Text(line).font(.footnote.monospaced())
                }
            }
        }
        .navigationTitle("强提醒验证")
    }

    private func run(_ action: @escaping @MainActor () async -> String) {
        Task { @MainActor in
            let stamp = Date.now.formatted(date: .omitted, time: .standard)
            log.append("\(stamp)  \(await action())")
        }
    }
}

#Preview {
    NavigationStack { ReminderLabView() }
}
