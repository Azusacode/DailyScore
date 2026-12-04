// DailyScore/Views/CopyToDaysView.swift
// 把项目复制到未来几天的选择页。快捷日期的计算是纯函数，便于测试。
import SwiftData
import SwiftUI

enum DSQuickCopy: String, CaseIterable, Identifiable {
    case tomorrow
    case restOfWorkdays
    case nextWeekSameDay
    case weeklySameDay

    var id: String { rawValue }

    var title: String {
        switch self {
        case .tomorrow: return "明天"
        case .restOfWorkdays: return "本周剩下的工作日"
        case .nextWeekSameDay: return "下周同一天"
        case .weeklySameDay: return "之后每周同一天（4 周）"
        }
    }
}

enum DSCopyDates {
    /// 从明天开始的 14 天。
    static func nextDays(count: Int = 14, from now: Date, calendar: Calendar) -> [Date] {
        let today = calendar.startOfDay(for: now)
        return (1...count).compactMap { calendar.date(byAdding: .day, value: $0, to: today) }
    }

    static func quickDates(_ quick: DSQuickCopy, from now: Date, calendar: Calendar) -> [Date] {
        let today = calendar.startOfDay(for: now)
        switch quick {
        case .tomorrow:
            return [calendar.date(byAdding: .day, value: 1, to: today)].compactMap { $0 }

        case .restOfWorkdays:
            // 本周剩下的工作日：明天开始，到本周日为止，跳过周六周日。
            let weekday = calendar.component(.weekday, from: today)   // 1 = 周日
            let daysToSunday = (7 - weekday) % 7                       // 周日 = 0
            guard daysToSunday > 0 else { return [] }
            return (1...daysToSunday)
                .compactMap { calendar.date(byAdding: .day, value: $0, to: today) }
                .filter { !calendar.isDateInWeekend($0) }

        case .nextWeekSameDay:
            return [calendar.date(byAdding: .day, value: 7, to: today)].compactMap { $0 }

        case .weeklySameDay:
            return (1...4).compactMap { calendar.date(byAdding: .day, value: 7 * $0, to: today) }
        }
    }

    /// 「12/5 周五」。
    static func label(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.month, .day, .weekday], from: date)
        let names = ["日", "一", "二", "三", "四", "五", "六"]
        let weekday = (parts.weekday ?? 1) - 1
        return "\(parts.month ?? 0)/\(parts.day ?? 0) 周\(names[max(0, min(6, weekday))])"
    }
}

struct CopyToDaysView: View {
    let item: PlannedItem
    var calendar: Calendar = .current
    var onDone: (Int) -> Void = { _ in }

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var selected: Set<Date> = []
    @State private var message: String?
    @State private var copied = 0

    private var days: [Date] {
        DSCopyDates.nextDays(from: .now, calendar: calendar)
    }

    private var sourceDay: Date? {
        item.day.map { calendar.startOfDay(for: $0.date) }
    }

    var body: some View {
        NavigationStack {
            List {
                Section("快捷选择") {
                    ForEach(DSQuickCopy.allCases) { quick in
                        Button(quick.title) {
                            let dates = DSCopyDates.quickDates(quick, from: .now, calendar: calendar)
                            selected = Set(dates.filter { isSelectable($0) })
                        }
                    }
                }

                Section {
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                        ForEach(days, id: \.self) { day in
                            dayCell(day)
                        }
                    }
                    .padding(.vertical, 4)
                } header: {
                    Text("未来 14 天")
                } footer: {
                    Text("只复制到未来；来源当天和过去的天不能选。已存在的同名同时间项目会自动跳过。")
                }

                if let message {
                    Section {
                        Text(message)
                            .font(.footnote)
                            .foregroundStyle(.green)
                    }
                }
            }
            .navigationTitle("复制到其他天")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("复制到 \(selected.count) 天") { copy() }
                        .disabled(selected.isEmpty)
                }
            }
        }
    }

    private func dayCell(_ day: Date) -> some View {
        let selectable = isSelectable(day)
        let isOn = selected.contains(day)
        return Button {
            guard selectable else { return }
            if isOn { selected.remove(day) } else { selected.insert(day) }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: isOn ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isOn ? DSTheme.accent : Color.secondary)
                Text(DSCopyDates.label(day, calendar: calendar))
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(selectable ? Color.primary : Color.secondary)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 10)
            .background(
                RoundedRectangle(cornerRadius: 12)
                    .fill(isOn ? DSTheme.accent.opacity(0.12) : DSTheme.cardFill)
            )
            .opacity(selectable ? 1 : 0.45)
        }
        .buttonStyle(.plain)
        .disabled(!selectable)
    }

    private func isSelectable(_ day: Date) -> Bool {
        let start = calendar.startOfDay(for: day)
        if let sourceDay, start == sourceDay { return false }
        return start > calendar.startOfDay(for: .now)
    }

    private func copy() {
        do {
            let count = try DayLifecycle.copyItem(
                item,
                to: Array(selected),
                context: context,
                calendar: calendar
            )
            copied = count
            message = "已复制到 \(count) 天"
            onDone(count)
            if count > 0 {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { dismiss() }
            }
        } catch {
            message = error.localizedDescription
        }
    }
}

// MARK: - 预览

#Preview("复制到其他天") {
    CopyPreview()
}

private struct CopyPreview: View {
    var body: some View {
        let items = DayLifecycle.orderedItems(PreviewData.day)
        let item = items.first { $0.kind == .studyTask } ?? items[0]
        CopyToDaysView(item: item, calendar: PreviewData.calendar)
            .modelContainer(PreviewData.container)
    }
}
