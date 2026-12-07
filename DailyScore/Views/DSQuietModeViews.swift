// DailyScore/Views/DSQuietModeViews.swift
// 免打扰的界面：今日页右上角的月亮菜单、今日页顶部的提示条、设置里的分区、长按卡片的「这段时间免打扰」。
// 规则和生效方式见 Services/DSQuietMode.swift。
import SwiftData
import SwiftUI

/// 今日页导航栏右上角：没开时是空心月亮，开着是实心月亮
struct DSQuietMenu: View {
    let now: Date
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @AppStorage(DSQuietMode.storageKey) private var raw = Data()
    @State private var pickingEnd = false

    var body: some View {
        // 外面传进来的 now 每 30 秒才更新一次（只用来定时刷新）；判断用真正的现在，刚打开就能显示「免打扰中」
        let now = max(self.now, Date.now)
        let windows = DSQuietMode.pruned(DSQuietMode.decode(raw), now: now)
        let until = DSQuietMode.quietUntil(now, in: windows)
        Menu {
            DSQuietMenuItems(now: now, calendar: calendar, until: until, onPickEnd: { pickingEnd = true })
        } label: {
            Image(systemName: until == nil ? "moon" : "moon.fill")
                .foregroundStyle(until == nil ? Color.accentColor : Color.indigo)
        }
        .accessibilityLabel(until == nil ? "免打扰" : "免打扰中")
        .sheet(isPresented: $pickingEnd) {
            DSQuietUntilSheet { end in
                DSQuietMode.update(context: context, calendar: calendar) { DSQuietMode.startingNow($0, until: end, now: .now) }
            }
        }
    }
}

/// 菜单里的按钮（今日页和设置共用）
struct DSQuietMenuItems: View {
    let now: Date
    var calendar: Calendar = .current
    let until: Date?
    var onPickEnd: () -> Void

    @Environment(\.modelContext) private var context

    var body: some View {
        if let until {
            Section("免打扰中，\(DSFormat.time(until, calendar: calendar)) 自动结束") {
                Button {
                    change { DSQuietMode.startingNow($0, until: until.addingTimeInterval(30 * 60), now: .now) }
                } label: {
                    Label("延长 30 分钟", systemImage: "plus.circle")
                }
                Button(role: .destructive) {
                    change { DSQuietMode.stopping($0, now: .now) }
                } label: {
                    Label("结束免打扰", systemImage: "moon.slash")
                }
            }
        } else {
            Section("开启免打扰：DailyScore 不响、不震动") {
                ForEach(DSQuietMode.presets(now: now, calendar: calendar), id: \.title) { preset in
                    Button(preset.title) {
                        let end = preset.end.timeIntervalSince(now)
                        change { DSQuietMode.startingNow($0, until: .now.addingTimeInterval(end), now: .now) }
                    }
                }
                Button("选择结束时间…", action: onPickEnd)
            }
        }
    }

    private func change(_ edit: ([DSQuietWindow]) -> [DSQuietWindow]) {
        DSQuietMode.update(context: context, calendar: calendar, edit)
    }
}

/// 自己选结束时间
struct DSQuietUntilSheet: View {
    var onStart: (Date) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var end = Date.now.addingTimeInterval(90 * 60)
    private let opened = Date.now

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    DatePicker(
                        "结束时间",
                        selection: $end,
                        in: opened.addingTimeInterval(5 * 60)...opened.addingTimeInterval(DSQuietMode.maxLength),
                        displayedComponents: [.date, .hourAndMinute]
                    )
                    .datePickerStyle(.wheel)
                    .labelsHidden()
                    .frame(maxWidth: .infinity)
                } footer: {
                    Text("到这个时间之前，DailyScore 的提醒不响、不震动、不亮屏，只进通知中心；闹钟这段时间也不响。到时间自动结束，最长 24 小时。")
                }
            }
            .navigationTitle("免打扰到…")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("开始") {
                        onStart(end)
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

/// 今日页顶部：免打扰中的提示（带「结束」按钮）；今天稍后有安排好的免打扰时也提一句
struct DSQuietBanner: View {
    let now: Date
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme
    @AppStorage(DSQuietMode.storageKey) private var raw = Data()

    var body: some View {
        let now = max(self.now, Date.now)
        let windows = DSQuietMode.pruned(DSQuietMode.decode(raw), now: now)
        if let until = DSQuietMode.quietUntil(now, in: windows) {
            row(icon: "moon.fill",
                title: "免打扰中",
                detail: "到 \(DSFormat.time(until, calendar: calendar)) 自动结束 · 提醒不响不震，只进通知中心",
                button: "结束") {
                DSQuietMode.update(context: context, calendar: calendar) { DSQuietMode.stopping($0, now: .now) }
            }
        } else if let next = windows.first(where: { $0.start > now && calendar.isDate($0.start, inSameDayAs: now) }) {
            row(icon: "moon",
                title: "\(DSFormat.time(next.start, calendar: calendar))–\(DSFormat.time(next.end, calendar: calendar)) 自动免打扰",
                detail: next.title,
                button: "取消") {
                DSQuietMode.update(context: context, calendar: calendar) { list in list.filter { $0.id != next.id } }
            }
        }
    }

    private func row(icon: String, title: String, detail: String, button: String,
                     action: @escaping () -> Void) -> some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            Image(systemName: icon)
                .font(.title3)
                .foregroundStyle(.indigo)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            Button(button, action: action)
                .buttonStyle(.bordered)
                .tint(.indigo)
                .controlSize(.small)
        }
        .padding(DSTheme.Spacing.sm)
        .dsCard(colorScheme)
    }
}

/// 长按卡片：「这段时间免打扰」（有开始和结束时间、还没结束的项目才有）
struct DSQuietItemButton: View {
    let itemId: String
    let title: String
    let start: Date?
    let end: Date?
    let now: Date
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @AppStorage(DSQuietMode.storageKey) private var raw = Data()

    var body: some View {
        if let window = DSQuietMode.itemWindow(itemId: itemId, title: title, start: start, end: end, now: now) {
            let on = DSQuietMode.decode(raw).contains { $0.id == window.id }
            Button {
                DSQuietMode.update(context: context, calendar: calendar) { DSQuietMode.toggling($0, window, now: .now) }
            } label: {
                Label(on ? "取消这段时间的免打扰" : "这段时间免打扰", systemImage: on ? "moon.slash" : "moon")
            }
        }
    }
}

/// 设置里的「免打扰」分区内容（每一段单独一行）
struct DSQuietSettingsRows: View {
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @AppStorage(DSQuietMode.storageKey) private var raw = Data()
    @State private var pickingEnd = false
    @State private var tick = Date.now

    var body: some View {
        let now = max(tick, Date.now)
        let windows = DSQuietMode.pruned(DSQuietMode.decode(raw), now: now)
        let until = DSQuietMode.quietUntil(now, in: windows)
        Group {
            statusRow(until: until, now: now)
                // 停在设置页时也按时显示「已结束」
                .onReceive(Timer.publish(every: 30, on: .main, in: .common).autoconnect()) { tick = $0 }
                .sheet(isPresented: $pickingEnd) {
                    DSQuietUntilSheet { end in
                        DSQuietMode.update(context: context, calendar: calendar) { DSQuietMode.startingNow($0, until: end, now: .now) }
                    }
                }
            ForEach(windows.filter { !$0.contains(now) }) { window in
                LabeledContent {
                    Text(rangeText(window, now: now)).foregroundStyle(.secondary)
                } label: {
                    Text(window.title).lineLimit(1)
                }
                .swipeActions {
                    Button("取消", role: .destructive) {
                        DSQuietMode.update(context: context, calendar: calendar) { list in list.filter { $0.id != window.id } }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func statusRow(until: Date?, now: Date) -> some View {
        if let until {
            HStack {
                Label("免打扰中，到 \(DSFormat.time(until, calendar: calendar))", systemImage: "moon.fill")
                    .foregroundStyle(.indigo)
                Spacer()
                Button("结束", role: .destructive) {
                    DSQuietMode.update(context: context, calendar: calendar) { DSQuietMode.stopping($0, now: .now) }
                }
                .buttonStyle(.borderless)
            }
        } else {
            Menu {
                DSQuietMenuItems(now: now, calendar: calendar, until: nil, onPickEnd: { pickingEnd = true })
            } label: {
                Label("开启免打扰…", systemImage: "moon")
            }
        }
    }

    private func rangeText(_ window: DSQuietWindow, now: Date) -> String {
        let day = calendar.isDate(window.start, inSameDayAs: now) ? "今天" : DSFormat.monthDay(window.start, calendar: calendar)
        return "\(day) \(DSFormat.time(window.start, calendar: calendar))–\(DSFormat.time(window.end, calendar: calendar))"
    }
}
