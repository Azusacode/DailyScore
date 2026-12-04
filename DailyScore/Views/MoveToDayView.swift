// DailyScore/Views/MoveToDayView.swift
// 「移到其他天…」：先 copyItem 到选中的那一天，成功后再删除原项；
// 目标那天已经有同名同时间的项目时不动原项，避免项目丢失。
import SwiftData
import SwiftUI

struct MoveToDayView: View {
    let item: PlannedItem
    var calendar: Calendar = .current
    var now: Date = .now
    var onMoved: () -> Void = {}

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss

    @State private var selected: Date?
    @State private var errorText: String?
    @State private var moving = false

    private var today: Date { calendar.startOfDay(for: now) }

    private var days: [Date] {
        (0...DayLifecycle.planningFutureDays).compactMap {
            calendar.date(byAdding: .day, value: $0, to: today)
        }
    }

    private var sourceDay: Date? {
        item.day.map { calendar.startOfDay(for: $0.date) }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                        ForEach(days, id: \.self) { day in
                            dayCell(day)
                        }
                    }
                    .padding(.vertical, 4)
                } header: {
                    Text("移到哪一天")
                } footer: {
                    Text("会先把这一项复制到那天，成功后再从这一天删掉。只显示从今天起 21 天内可规划的天。")
                }

                if let errorText {
                    Section {
                        Text(errorText)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(item.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("移动") { move() }
                        .disabled(selected == nil || moving)
                }
            }
        }
    }

    private func dayCell(_ day: Date) -> some View {
        let selectable = isSelectable(day)
        let isOn = selected.map { calendar.isDate($0, inSameDayAs: day) } ?? false
        return Button {
            guard selectable else { return }
            selected = calendar.startOfDay(for: day)
        } label: {
            HStack(spacing: 6) {
                Image(systemName: isOn ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isOn ? DSTheme.accent : Color.secondary)
                Text(dayLabel(day))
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
        if let sourceDay, calendar.isDate(start, inSameDayAs: sourceDay) { return false }
        return start >= today
    }

    private func dayLabel(_ day: Date) -> String {
        let parts = calendar.dateComponents([.month, .day, .weekday], from: day)
        let names = ["日", "一", "二", "三", "四", "五", "六"]
        let weekday = max(0, min(6, (parts.weekday ?? 1) - 1))
        var text = "\(parts.month ?? 0)/\(parts.day ?? 0) 周\(names[weekday])"
        if calendar.startOfDay(for: day) == today {
            text += " · 今天"
        } else if let tomorrow = calendar.date(byAdding: .day, value: 1, to: today),
                  calendar.isDate(day, inSameDayAs: tomorrow) {
            text += " · 明天"
        }
        return text
    }

    private func move() {
        guard let target = selected, !moving else { return }
        moving = true
        defer { moving = false }
        do {
            let copied = try DayLifecycle.copyItem(item, to: [target], context: context, calendar: calendar)
            guard copied > 0 else {
                errorText = "没有移动：那天已经有同名同时间的项目，或不在可规划范围。"
                return
            }
            guard let record = item.day else {
                errorText = "没有移动：找不到原来那天的记录。"
                return
            }
            try DayLifecycle.deleteItem(item, from: record, context: context, calendar: calendar)
            onMoved()
            dismiss()
        } catch {
            errorText = error.localizedDescription
        }
    }
}

// MARK: - 预览

#Preview("移到其他天") {
    NavigationStack {
        MoveToDayView(item: MovePreview.item, calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
}

@MainActor
private enum MovePreview {
    static var item: PlannedItem {
        DayLifecycle.orderedItems(PreviewData.day).first { $0.kind == .studyTask }
            ?? PlannedItem(itemId: "preview", title: "示例")
    }
}
