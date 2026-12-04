// DailyScore/Views/ManualSleepView.swift
// 手动填写入睡与起床时间（没戴手表时用）。
import SwiftData
import SwiftUI

struct ManualSleepView: View {
    let record: DayRecord
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss

    @State private var sleepStart: Date
    @State private var sleepEnd: Date

    init(record: DayRecord, calendar: Calendar = .current) {
        self.record = record
        self.calendar = calendar
        let day = calendar.startOfDay(for: record.date)
        let lower = calendar.date(byAdding: .hour, value: -6, to: day) ?? day      // 前一天 18:00
        let upper = calendar.date(byAdding: .hour, value: 6, to: day) ?? day       // 当天 06:00
        let defaultStart = calendar.date(byAdding: .hour, value: -1, to: day) ?? day
        let start = record.sleepStart ?? defaultStart
        _sleepStart = State(initialValue: min(max(start, lower), upper))
        let end = record.sleepEnd ?? calendar.date(byAdding: .hour, value: 7, to: day) ?? day
        _sleepEnd = State(initialValue: end)
    }

    var body: some View {
        Form {
            Section {
                // 系统的时间选择器在范围跨过 0 点时选不到凌晨，所以入睡时间用「时 / 分」两个滚轮自己算
                LabeledContent("入睡") {
                    HStack(spacing: 0) {
                        Picker("时", selection: startHour) {
                            ForEach(Self.bedHours, id: \.self) { Text(String(format: "%02d 时", $0)).tag($0) }
                        }
                        Picker("分", selection: startMinute) {
                            ForEach(Array(stride(from: 0, to: 60, by: 5)), id: \.self) {
                                Text(String(format: "%02d 分", $0)).tag($0)
                            }
                        }
                    }
                    .pickerStyle(.menu)
                    .labelsHidden()
                }
                DatePicker("起床", selection: $sleepEnd, in: endRange, displayedComponents: .hourAndMinute)
            } header: {
                Text("睡眠时间")
            } footer: {
                Text("入睡时间可以选前一天 18:00 到当天 06:00，起床时间选当天 03:00 到 14:00。手动填写会覆盖健康数据。")
            }

            Section {
                LabeledContent("睡了", value: durationText)
                LabeledContent("作息分", value: "\(DSFormat.points(sleepScore)) / 10")
            } footer: {
                Text("入睡越早、睡得越够，作息分越高（满分 10）。")
            }

            if record.sleepSource == "manual" {
                Section {
                    Button {
                        DayLifecycle.clearManualSleep(record, context: context)
                        dismiss()
                    } label: {
                        Label("改用健康数据", systemImage: "heart.text.square")
                    }
                } footer: {
                    Text("清除手动填写后，下次刷新会重新读取「健康」里的睡眠。")
                }
            }
        }
        .navigationTitle("手动填写睡眠")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("取消") { dismiss() }
            }
            ToolbarItem(placement: .confirmationAction) {
                Button("保存") {
                    DayLifecycle.setManualSleep(
                        record,
                        start: sleepStart,
                        end: sleepEnd,
                        context: context,
                        calendar: calendar
                    )
                    dismiss()
                }
            }
        }
        .onChange(of: sleepStart) { _, newValue in
            if sleepEnd <= newValue {
                sleepEnd = calendar.date(byAdding: .hour, value: 8, to: newValue) ?? newValue
            }
        }
    }

    // MARK: 入睡时间（前一天 18 点到当天 6 点）

    static let bedHours = Array(18...23) + Array(0...6)

    /// 入睡时间相对当天 0 点的分钟数（-360…360）
    private var startOffset: Int {
        let day = calendar.startOfDay(for: record.date)
        return Int(sleepStart.timeIntervalSince(day) / 60)
    }

    private func setStart(hour: Int, minute: Int) {
        let day = calendar.startOfDay(for: record.date)
        let offset = (hour >= 18 ? hour - 24 : hour) * 60 + minute
        let value = min(max(offset, -360), 360)
        sleepStart = calendar.date(byAdding: .minute, value: value, to: day) ?? sleepStart
    }

    private var startHour: Binding<Int> {
        Binding(
            get: { ((startOffset < 0 ? startOffset + 1440 : startOffset) / 60) % 24 },
            set: { setStart(hour: $0, minute: (startOffset % 60 + 60) % 60 / 5 * 5) }
        )
    }

    private var startMinute: Binding<Int> {
        Binding(
            get: { (startOffset % 60 + 60) % 60 / 5 * 5 },
            set: { setStart(hour: ((startOffset < 0 ? startOffset + 1440 : startOffset) / 60) % 24, minute: $0) }
        )
    }

    // MARK: 范围

    private var startRange: ClosedRange<Date> {
        let day = calendar.startOfDay(for: record.date)
        let lower = calendar.date(byAdding: .hour, value: -6, to: day) ?? day
        let upper = calendar.date(byAdding: .hour, value: 6, to: day) ?? day
        return lower...upper
    }

    private var endRange: ClosedRange<Date> {
        let day = calendar.startOfDay(for: record.date)
        let lower = calendar.date(byAdding: .hour, value: 3, to: day) ?? day
        let upper = calendar.date(byAdding: .hour, value: 14, to: day) ?? day
        return lower...upper
    }

    private var durationText: String {
        var end = sleepEnd
        if end <= sleepStart {
            end = calendar.date(byAdding: .day, value: 1, to: end) ?? end
        }
        let minutes = max(0, Int(end.timeIntervalSince(sleepStart) / 60))
        let hours = minutes / 60
        let rest = minutes % 60
        return rest == 0 ? "\(hours) 小时" : "\(hours) 小时 \(rest) 分"
    }

    private var sleepScore: Double {
        var end = sleepEnd
        if end <= sleepStart {
            end = calendar.date(byAdding: .day, value: 1, to: end) ?? end
        }
        return ScoringEngine.sleepPoints(
            day: ScoringDayInput(
                date: record.date,
                planLockedAt: nil,
                suggestedWeight: 0,
                items: [],
                screenTimePenalty: 0,
                sleepStart: sleepStart,
                asleepMinutes: max(0, Int(end.timeIntervalSince(sleepStart) / 60))
            ),
            dayStart: calendar.startOfDay(for: record.date),
            rules: .default
        )
    }
}

// MARK: - 预览

#Preview("手动睡眠") {
    NavigationStack {
        ManualSleepView(record: PreviewData.day, calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
}

#Preview("手动睡眠 · 深色") {
    NavigationStack {
        ManualSleepView(record: PreviewData.day, calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
    .preferredColorScheme(.dark)
}
