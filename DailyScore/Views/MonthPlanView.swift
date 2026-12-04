// DailyScore/Views/MonthPlanView.swift
// 月视图：周一开头的 7 列日历，按网页快照给每一天上底色（假日 / 课程 / 考试 / 打工），
// 同时显示过去和今天的得分、未来已规划的项目数。标记在后台算，算完再上色。
import SwiftData
import SwiftUI

// MARK: - 格子底色（纯函数，便于测试）

/// 月视图格子的四种底色。
enum DSMonthColor: String, CaseIterable, Identifiable, Sendable {
    case holiday
    case classes
    case exam
    case work

    var id: String { rawValue }

    var title: String {
        switch self {
        case .holiday: return "假日"
        case .classes: return "课程"
        case .exam: return "考试"
        case .work: return "打工"
        }
    }

    var color: Color {
        switch self {
        case .holiday: return DSTheme.monthHoliday
        case .classes: return DSTheme.monthClasses
        case .exam: return DSTheme.monthExam
        case .work: return DSTheme.monthWork
        }
    }
}

/// 某一天格子的拼色方式：一种颜色整格，两种颜色斜着分成两半，空数组表示不上色。
/// 优先级：考试 > 假日 > 课程；有打工时在另一半拼橙色，只有打工就整格橙色。
struct DSMonthCellStyle: Equatable, Sendable {
    var colors: [DSMonthColor]

    var isSplit: Bool { colors.count > 1 }

    static func style(for mark: DSDayMark) -> DSMonthCellStyle {
        var colors: [DSMonthColor] = []
        if mark.exam {
            colors.append(.exam)
        } else if mark.holiday {
            colors.append(.holiday)
        } else if mark.classes {
            colors.append(.classes)
        }
        if mark.work { colors.append(.work) }
        return DSMonthCellStyle(colors: colors)
    }
}

// MARK: - 月视图

struct MonthPlanView: View {
    var calendar: Calendar = .current
    var now: Date = .now
    var onSwitchToDay: () -> Void = {}
    var onClose: () -> Void = {}

    @Environment(\.colorScheme) private var colorScheme
    @Query(sort: \DayRecord.date) private var allRecords: [DayRecord]

    @State private var month: Date
    @State private var marks: [Date: DSDayMark] = [:]
    @State private var loadingMarks = false
    @State private var selected: DSDateSelection?
    @State private var markAlert: DSMonthMarkAlert?

    init(calendar: Calendar = .current, now: Date = .now,
         onSwitchToDay: @escaping () -> Void = {}, onClose: @escaping () -> Void = {}) {
        self.calendar = calendar
        self.now = now
        self.onSwitchToDay = onSwitchToDay
        self.onClose = onClose
        let start = calendar.dateInterval(of: .month, for: now)?.start ?? calendar.startOfDay(for: now)
        _month = State(initialValue: start)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
                monthHeader
                weekdayHeader
                grid
                legend
            }
            .padding(.horizontal, DSTheme.Spacing.md)
            .padding(.vertical, DSTheme.Spacing.sm)
        }
        .background(DSTheme.pageFill)
        .task(id: month) {
            await loadMarks()
        }
        .sheet(item: $selected) { selection in
            NavigationStack {
                DayPlanView(date: selection.date, calendar: calendar, now: now)
            }
        }
        .alert(markAlert?.title ?? "这一天的标记", isPresented: Binding(
            get: { markAlert != nil },
            set: { if !$0 { markAlert = nil } }
        )) {
            Button("好", role: .cancel) {}
        } message: {
            Text(markAlert?.text ?? "")
        }
    }

    // MARK: 月份切换

    private var currentMonthStart: Date {
        calendar.dateInterval(of: .month, for: now)?.start ?? calendar.startOfDay(for: now)
    }

    private var isCurrentMonth: Bool {
        calendar.isDate(month, equalTo: currentMonthStart, toGranularity: .month)
    }

    private var monthTitle: String {
        let parts = calendar.dateComponents([.year, .month], from: month)
        return "\(parts.year ?? 0)年\(parts.month ?? 0)月"
    }

    private var monthHeader: some View {
        VStack(spacing: 4) {
            HStack(spacing: DSTheme.Spacing.sm) {
                Button {
                    shiftMonth(-1)
                } label: {
                    Image(systemName: "chevron.left")
                }
                .buttonStyle(.borderless)
                .disabled(!canShiftMonth(-1))
                .accessibilityLabel("上个月")

                VStack(spacing: 1) {
                    Text(monthTitle)
                        .font(.headline)
                    if isCurrentMonth {
                        Text("本月")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity)

                Button {
                    shiftMonth(1)
                } label: {
                    Image(systemName: "chevron.right")
                }
                .buttonStyle(.borderless)
                .disabled(!canShiftMonth(1))
                .accessibilityLabel("下个月")
            }

            if !isCurrentMonth {
                Button("回到本月") {
                    month = currentMonthStart
                }
                .font(.footnote)
                .buttonStyle(.borderless)
            }
        }
        .padding(.vertical, 4)
    }

    /// 只能看本月前 2 个月到后 3 个月
    private func canShiftMonth(_ value: Int) -> Bool {
        guard let target = calendar.date(byAdding: .month, value: value, to: month),
              let low = calendar.date(byAdding: .month, value: -2, to: currentMonthStart),
              let high = calendar.date(byAdding: .month, value: 3, to: currentMonthStart) else { return false }
        return target >= low && target <= high
    }

    private func shiftMonth(_ value: Int) {
        guard canShiftMonth(value),
              let target = calendar.date(byAdding: .month, value: value, to: month) else { return }
        month = target
    }

    // MARK: 日历格子

    private var weekdayHeader: some View {
        LazyVGrid(columns: gridColumns, spacing: 4) {
            ForEach(0..<7, id: \.self) { index in
                Text(DSRepeatRule.weekdayTitles[index])
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
            }
        }
        .accessibilityHidden(true)
    }

    private var gridColumns: [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 4), count: 7)
    }

    /// 当月的天 + 前后空格，保证 7 的倍数。
    private var cells: [Date?] {
        guard let interval = calendar.dateInterval(of: .month, for: month),
              let range = calendar.range(of: .day, in: .month, for: month) else { return [] }
        let first = calendar.startOfDay(for: interval.start)
        let offset = DSRepeatRule.mondayBasedWeekday(first, calendar: calendar)
        var result = [Date?](repeating: nil, count: offset)
        for index in 0..<range.count {
            result.append(calendar.date(byAdding: .day, value: index, to: first))
        }
        while result.count % 7 != 0 { result.append(nil) }
        return result
    }

    private var grid: some View {
        let records = recordsByDay
        return LazyVGrid(columns: gridColumns, spacing: 4) {
            ForEach(Array(cells.enumerated()), id: \.offset) { pair in
                if let day = pair.element {
                    monthCell(day, records: records)
                } else {
                    Color.clear
                        .frame(minHeight: 54)
                        .accessibilityHidden(true)
                }
            }
        }
    }

    @ViewBuilder
    private func monthCell(_ date: Date, records: [Date: DayRecord]) -> some View {
        let day = calendar.startOfDay(for: date)
        let role = DayLifecycle.role(of: day, now: now, calendar: calendar)
        let mark = marks[day] ?? DSDayMark()
        let style = DSMonthCellStyle.style(for: mark)
        let record = records[day]
        let isToday = role == .today

        Button {
            tap(day, role: role, mark: mark)
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text("\(calendar.component(.day, from: day))")
                    .font(.subheadline.weight(isToday ? .bold : .medium).monospacedDigit())
                    .foregroundStyle(numberStyle(role: role, isToday: isToday))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Spacer(minLength: 0)
                footer(role: role, record: record)
            }
            .padding(6)
            .frame(maxWidth: .infinity, minHeight: 54, alignment: .topLeading)
            .background { cellBackground(style) }
            .overlay {
                if isToday {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(DSTheme.accent, lineWidth: 2)
                }
            }
            .contentShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityText(day: day, role: role, mark: mark, record: record))
    }

    private func numberStyle(role: DSDayRole, isToday: Bool) -> AnyShapeStyle {
        if isToday { return AnyShapeStyle(DSTheme.accent) }
        return role == .past ? AnyShapeStyle(Color.primary.opacity(0.42)) : AnyShapeStyle(Color.primary)
    }

    @ViewBuilder
    private func footer(role: DSDayRole, record: DayRecord?) -> some View {
        if role == .future {
            if let record {
                let count = plannedCount(record)
                if count > 0 { plannedDots(count) }
            }
        } else if let record {
            Text("\(totalScore(record))分")
                .font(.caption2.weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(role == .today ? AnyShapeStyle(DSTheme.accent) : AnyShapeStyle(.secondary))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
    }

    private func plannedDots(_ count: Int) -> some View {
        HStack(spacing: 2) {
            ForEach(0..<min(count, 4), id: \.self) { _ in
                Circle()
                    .fill(DSTheme.accent)
                    .frame(width: 4, height: 4)
            }
            if count > 4 {
                Text("+")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(DSTheme.accent)
            }
        }
        .accessibilityLabel("已规划 \(count) 项")
    }

    @ViewBuilder
    private func cellBackground(_ style: DSMonthCellStyle) -> some View {
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        ZStack {
            if style.colors.isEmpty {
                shape.fill(Color(.secondarySystemGroupedBackground))
            } else if style.colors.count > 1 {
                // 斜分两半：先铺中性底，再各画半个三角形，避免两层半透明色叠在一起发灰。
                shape.fill(Color(.secondarySystemGroupedBackground))
                DSMonthUpperLeftHalf()
                    .fill(fill(style.colors[0].color))
                    .clipShape(shape)
                DSMonthDiagonalHalf()
                    .fill(fill(style.colors[1].color))
                    .clipShape(shape)
            } else if let first = style.colors.first {
                shape.fill(fill(first.color))
            }
            shape.strokeBorder(borderColor(style), lineWidth: 0.8)
        }
    }

    private func fill(_ color: Color) -> Color {
        color.opacity(colorScheme == .dark ? 0.34 : 0.20)
    }

    private func borderColor(_ style: DSMonthCellStyle) -> Color {
        guard let first = style.colors.first else { return Color.primary.opacity(0.06) }
        return first.color.opacity(colorScheme == .dark ? 0.55 : 0.35)
    }

    // MARK: 图例

    private var legend: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: DSTheme.Spacing.sm) {
                ForEach(DSMonthColor.allCases) { item in
                    HStack(spacing: 4) {
                        RoundedRectangle(cornerRadius: 3, style: .continuous)
                            .fill(fill(item.color))
                            .overlay(
                                RoundedRectangle(cornerRadius: 3, style: .continuous)
                                    .strokeBorder(item.color.opacity(0.5), lineWidth: 0.8)
                            )
                            .frame(width: 10, height: 10)
                        Text(item.title)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }

            if loadingMarks {
                HStack(spacing: 4) {
                    ProgressView()
                        .controlSize(.mini)
                    Text("正在算这个月的标记…")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .padding(.top, 2)
    }

    // MARK: 数据

    /// 当前月的记录（用 @Query 保证增删改后自动刷新）
    private var recordsByDay: [Date: DayRecord] {
        guard let end = calendar.date(byAdding: .month, value: 1, to: month) else { return [:] }
        var result: [Date: DayRecord] = [:]
        for record in allRecords {
            let day = calendar.startOfDay(for: record.date)
            if day >= month, day < end { result[day] = record }
        }
        return result
    }

    private func plannedCount(_ record: DayRecord) -> Int {
        record.items.filter { $0.kind != .notice && $0.included }.count
    }

    private func totalScore(_ record: DayRecord) -> Int {
        if let final = record.finalScore { return final }
        return DayLifecycle.score(record, calendar: calendar).score.total
    }

    /// 标记在后台算：快照读取 + 一整个月的判断不占主线程。
    private func loadMarks() async {
        let target = month
        let calendar = calendar
        loadingMarks = true
        let result = await Task.detached(priority: .userInitiated) { () -> [Date: DSDayMark] in
            guard let snapshot = DSMonthMarks.currentSnapshot() else { return [:] }
            return DSMonthMarks.marks(month: target, snapshot: snapshot, calendar: calendar)
        }.value
        guard !Task.isCancelled else { return }
        marks = result
        loadingMarks = false
    }

    // MARK: 点击

    private func tap(_ day: Date, role: DSDayRole, mark: DSDayMark) {
        if role == .today {
            onSwitchToDay()
            onClose()
            return
        }
        let today = calendar.startOfDay(for: now)
        let limit = calendar.date(byAdding: .day, value: DayLifecycle.planningFutureDays, to: today) ?? today
        if role == .future, day <= limit {
            selected = DSDateSelection(date: day)
            return
        }
        if role == .past, recordsByDay[day] != nil {
            selected = DSDateSelection(date: day)
            return
        }
        markAlert = DSMonthMarkAlert(title: alertTitle(day), text: markText(mark))
    }

    private func alertTitle(_ day: Date) -> String {
        let parts = calendar.dateComponents([.month, .day], from: day)
        return "\(parts.month ?? 0)月\(parts.day ?? 0)日"
    }

    private func markText(_ mark: DSDayMark) -> String {
        var parts: [String] = []
        if mark.exam { parts.append("考试") }
        if mark.holiday { parts.append("假日") }
        if mark.classes { parts.append("课程") }
        if mark.work { parts.append("打工") }

        var text = parts.isEmpty ? "" : parts.joined(separator: " · ")
        if !mark.titles.isEmpty {
            text += (text.isEmpty ? "" : "\n") + mark.titles.joined(separator: "、")
        }
        return text.isEmpty ? "这一天没有特别的标记。" : text
    }

    private func accessibilityText(day: Date, role: DSDayRole, mark: DSDayMark, record: DayRecord?) -> String {
        var parts = [alertTitle(day)]
        if role == .today { parts.append("今天") }
        if mark.exam { parts.append("考试") }
        if mark.holiday { parts.append("假日") }
        if mark.classes { parts.append("课程") }
        if mark.work { parts.append("打工") }
        if role == .future, let record {
            parts.append("已规划 \(plannedCount(record)) 项")
        } else if let record {
            parts.append("\(totalScore(record)) 分")
        }
        return parts.joined(separator: "，")
    }
}

// MARK: - 斜分两半的形状

/// 左上角的三角形：有打工时，主色只占这一半。
private struct DSMonthUpperLeftHalf: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}

/// 右下角的三角形：有打工时盖在格子的另一半上。
private struct DSMonthDiagonalHalf: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}

private struct DSMonthMarkAlert: Identifiable {
    let id = UUID()
    let title: String
    let text: String
}

// MARK: - 预览

#Preview("月视图") {
    NavigationStack {
        MonthPlanView(calendar: PreviewData.calendar, now: PreviewData.day.date)
    }
    .modelContainer(PreviewData.container)
}

#Preview("月视图 · 深色") {
    NavigationStack {
        MonthPlanView(calendar: PreviewData.calendar, now: PreviewData.day.date)
    }
    .modelContainer(PreviewData.container)
    .preferredColorScheme(.dark)
}
