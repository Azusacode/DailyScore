// DailyScore/Views/CalendarSyncView.swift
// 日历同步开关（Claude 维护）。打开后把每天的计划写进系统日历里单独的「DailyScore」日历。
import SwiftUI
import SwiftData

struct CalendarSyncView: View {
    @Environment(\.modelContext) private var context
    @State private var enabled = CalendarSync.isEnabled
    @State private var working = false
    @State private var message: String?
    @State private var confirmOff = false

    var body: some View {
        Form {
            Section {
                Toggle("同步到系统日历", isOn: Binding(
                    get: { enabled },
                    set: { newValue in newValue ? turnOn() : (confirmOff = true) }
                ))
                .disabled(working)
            } footer: {
                Text("打开后，每天的计划会写进一个单独的「DailyScore」日历，打卡、修改、放弃都会同步更新（已完成显示 ✅，放弃显示 ✕）。只会读写这个日历，不碰你的其他日历；在系统日历里改动不会回到 App。日历事件不带提醒，提醒由 App 负责，避免重复响。")
            }
            if let message {
                Section { Text(message).font(.callout) }
            }
        }
        .navigationTitle("日历同步")
        .confirmationDialog("关闭日历同步", isPresented: $confirmOff, titleVisibility: .visible) {
            Button("关闭，保留日历里的内容") { turnOff(remove: false) }
            Button("关闭，并删除 DailyScore 日历", role: .destructive) { turnOff(remove: true) }
            Button("取消", role: .cancel) {}
        }
    }

    private func turnOn() {
        working = true
        Task {
            let ok = await CalendarSync.enable()
            enabled = ok
            working = false
            if ok {
                let today = Calendar.current.startOfDay(for: .now)
                if let record = try? DayLifecycle.fetchDay(today, context: context) {
                    CalendarSync.sync(record, calendar: .current)
                }
                message = "已开启。打开系统「日历」App 就能看到 DailyScore 日历。"
            } else {
                message = "没有获得日历权限。请到 设置 → 隐私与安全性 → 日历 → DailyScore，选择「完全访问」。"
            }
        }
    }

    private func turnOff(remove: Bool) {
        CalendarSync.disable(removeCalendar: remove)
        enabled = false
        message = remove ? "已关闭，并删除了 DailyScore 日历。" : "已关闭，日历里已有的内容保留。"
    }
}

#Preview {
    NavigationStack { CalendarSyncView() }
}
