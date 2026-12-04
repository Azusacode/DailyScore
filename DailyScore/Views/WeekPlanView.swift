// DailyScore/Views/WeekPlanView.swift
// 周视图 / 月视图：顶部切换；周视图看这一周的 7 天，点今天回日视图，点其他天进入那天的计划。
import SwiftData
import SwiftUI

struct WeekPlanView: View {
    var calendar: Calendar = .current
    var now: Date = .now
    var onSwitchToDay: () -> Void = {}
    var onClose: () -> Void = {}

    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme
    @AppStorage("ds.planMode") private var planMode = "week"

    @State private var weekStart: Date
    @State private var records: [Date: DayRecord] = [:]
    @State private var selected: DSDateSelection?
    @State private var addTarget: DSRecordSelection?
    @State private var showAIPlan = false
    @State private var errorText: String?

    init(calendar: Calendar = .current, now: Date = .now,
         onSwitchToDay: @escaping () -> Void = {}, onClose: @escaping () -> Void = {}) {
        self.calendar = calendar
        self.now = now
        self.onSwitchToDay = onSwitchToDay
        self.onClose = onClose
        let days = DayLifecycle.weekDays(containing: now, calendar: calendar)
        _weekStart = State(initialValue: days.first ?? calendar.startOfDay(for: now))
    }

    var body: some View {
        VStack(spacing: 0) {
            Picker("视图", selection: $planMode) {
                Text("周").tag("week")
                Text("月").tag("month")
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, DSTheme.Spacing.md)
            .padding(.top, DSTheme.Spacing.xs)
            .padding(.bottom, DSTheme.Spacing.xs)

            if planMode == "month" {
                MonthPlanView(calendar: calendar, now: now, onSwitchToDay: onSwitchToDay, onClose: onClose)
            } else {
                weekList
            }
        }
        .navigationTitle(planMode == "month" ? "月视图" : "周视图")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("关闭") { onClose() }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    showAIPlan = true
                } label: {
                    Image(systemName: "sparkles")
                }
                .accessibilityLabel("一句话规划")
            }
        }
        .task { if planMode == "week" { load() } }
        .onChange(of: planMode) { _, newValue in
            if newValue == "week" { load() }
        }
        .sheet(item: $selected) { selection in
            NavigationStack {
                DayPlanView(date: selection.date, calendar: calendar, now: now)
            }
        }
        .sheet(item: $addTarget) { target in
            ItemEditorView(mode: .add, record: target.record, calendar: calendar, onDone: {
                addTarget = nil
                load()
            })
        }
        .sheet(isPresented: $showAIPlan) {
            AIPlanSheet(calendar: calendar, now: now, onDone: { load() })
        }
        .alert("加载失败", isPresented: Binding(
            get: { errorText != nil },
            set: { if !$0 { errorText = nil } }
        )) {
            Button("好", role: .cancel) {}
        } message: {
            Text(errorText ?? "")
        }
    }

    // MARK: 周切换

    private var weekList: some View {
        List {
            Section {
                weekHeader
            }

            Section {
                ForEach(days, id: \.self) { day in
                    dayRow(day)
                }
            }
        }
    }

    @ViewBuilder
    private var weekHeader: some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            Button {
                shift(by: -7)
            } label: {
                Image(systemName: "chevron.left")
            }
            .buttonStyle(.borderless)
            .disabled(!canShift(by: -7))
            .accessibilityLabel("上一周")

            VStack(spacing: 2) {
                Text(rangeText)
                    .font(.headline)
                if isCurrentWeek {
                    Text("本周")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity)

            Button {
                shift(by: 7)
            } label: {
                Image(systemName: "chevron.right")
            }
            .buttonStyle(.borderless)
            .disabled(!canShift(by: 7))
            .accessibilityLabel("下一周")
        }
        .padding(.vertical, 4)

        if !isCurrentWeek {
            Button("回到本周") {
                weekStart = DayLifecycle.weekDays(containing: now, calendar: calendar).first ?? weekStart
                load()
            }
            .font(.footnote)
        }
    }

    private var days: [Date] {
        (0..<7).compactMap { calendar.date(byAdding: .day, value: $0, to: weekStart) }
    }

    private var isCurrentWeek: Bool {
        weekStart == DayLifecycle.weekDays(containing: now, calendar: calendar).first
    }

    private var rangeText: String {
        guard let end = days.last else { return "" }
        let parts = calendar.dateComponents([.month, .day], from: weekStart)
        let endParts = calendar.dateComponents([.month, .day], from: end)
        return "\(parts.month ?? 0)月\(parts.day ?? 0)日 – \(endParts.month ?? 0)月\(endParts.day ?? 0)日"
    }

    private func canShift(by value: Int) -> Bool {
        guard let target = calendar.date(byAdding: .day, value: value, to: weekStart) else { return false }
        let today = calendar.startOfDay(for: now)
        let earliest = calendar.date(byAdding: .day, value: -DayLifecycle.planningPastDays, to: today) ?? today
        let latest = calendar.date(byAdding: .day, value: DayLifecycle.planningFutureDays, to: today) ?? today
        return target >= earliest && target <= latest
    }

    private func shift(by value: Int) {
        guard canShift(by: value),
              let target = calendar.date(byAdding: .day, value: value, to: weekStart) else { return }
        weekStart = target
        load()
    }

    // MARK: 每天

    private func dayRow(_ day: Date) -> some View {
        let role = DayLifecycle.role(of: day, now: now, calendar: calendar)
        let record = records[calendar.startOfDay(for: day)]
        return HStack(spacing: DSTheme.Spacing.xs) {
            Button {
                if role == .today {
                    onSwitchToDay()
                    onClose()
                } else if record != nil {
                    selected = DSDateSelection(date: day)
                }
            } label: {
                dayRowContent(day, role: role, record: record)
            }
            .buttonStyle(.plain)
            .disabled(role != .today && record == nil)

            if canQuickAdd(day) {
                Button {
                    quickAdd(day)
                } label: {
                    Image(systemName: "plus.circle")
                        .font(.title3)
                        .foregroundStyle(DSTheme.accent)
                        .frame(width: 36, height: 36)
                        .contentShape(Circle())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("给\(dayTitle(day))添加项目")
            }
        }
    }

    private func dayRowContent(_ day: Date, role: DSDayRole, record: DayRecord?) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: DSTheme.Spacing.xs) {
                Text(dayTitle(day))
                    .font(.subheadline.weight(.semibold))
                tag(role: role, record: record)
                Spacer()
                if role != .future, let record {
                    let result = DayLifecycle.score(record, calendar: calendar).score
                    Text("\(result.total) 分 · \(result.grade)")
                        .font(.subheadline.monospacedDigit().weight(.semibold))
                        .foregroundStyle(DSTheme.gradeColor(result.grade))
                } else if role == .future, let record {
                    let planned = record.items.filter { $0.kind != .notice && $0.included }
                    Text("计划 \(planned.count) 项 · 权重 \(DSFormat.points(planned.reduce(0) { $0 + $1.weight }))")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            if let record, record.items.contains(where: { $0.kind != .notice }) {
                let items = DayLifecycle.orderedItems(record)
                    .filter { $0.kind != .notice }
                    .prefix(3)
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(Array(items), id: \.itemId) { item in
                        Text("\(DSFormat.range(start: item.start, end: item.end, calendar: calendar))  \(item.title)")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
            } else if role == .future {
                Text("还没有安排")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            } else if role == .past {
                Text("这一天没有记录")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
        .contentShape(Rectangle())
    }

    private func dayTitle(_ day: Date) -> String {
        let parts = calendar.dateComponents([.month, .day, .weekday], from: day)
        let names = ["日", "一", "二", "三", "四", "五", "六"]
        let weekday = max(0, min(6, (parts.weekday ?? 1) - 1))
        return "\(parts.month ?? 0)/\(parts.day ?? 0) 周\(names[weekday])"
    }

    @ViewBuilder
    private func tag(role: DSDayRole, record: DayRecord?) -> some View {
        switch role {
        case .today:
            labelTag("今天", color: DSTheme.accent)
        case .future:
            labelTag("未来", color: .secondary)
        case .past:
            if let record, record.planLockedAt != nil {
                labelTag("已锁定", color: .green)
            } else {
                labelTag("过去", color: .secondary)
            }
        }
    }

    private func labelTag(_ text: String, color: Color) -> some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(color.opacity(0.14), in: Capsule())
    }

    // MARK: 快速添加

    private func canQuickAdd(_ day: Date) -> Bool {
        let role = DayLifecycle.role(of: day, now: now, calendar: calendar)
        guard role != .past else { return false }
        let today = calendar.startOfDay(for: now)
        guard let limit = calendar.date(byAdding: .day, value: DayLifecycle.planningFutureDays, to: today) else {
            return false
        }
        return calendar.startOfDay(for: day) <= limit
    }

    private func quickAdd(_ day: Date) {
        do {
            guard let record = try DayLifecycle.dayForPlanning(
                day, now: now, context: context, calendar: calendar
            ) else { return }
            addTarget = DSRecordSelection(record: record)
        } catch {
            errorText = error.localizedDescription
        }
    }

    // MARK: 数据

    private func load() {
        var result: [Date: DayRecord] = [:]
        for day in days {
            if let record = try? DayLifecycle.dayForPlanning(day, now: now, context: context, calendar: calendar) {
                result[calendar.startOfDay(for: record.date)] = record
            }
        }
        records = result
    }
}

struct DSDateSelection: Identifiable {
    let date: Date
    var id: Date { date }
}

/// 周视图里快速给某一天添加项目用的记录选择。
struct DSRecordSelection: Identifiable {
    let record: DayRecord
    var id: Date { record.date }
}

// MARK: - 预览

#Preview("周视图") {
    NavigationStack {
        WeekPlanView(calendar: PreviewData.calendar, now: PreviewData.day.date)
    }
    .modelContainer(PreviewData.container)
}
