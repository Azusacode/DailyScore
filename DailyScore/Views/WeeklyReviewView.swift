// DailyScore/Views/WeeklyReviewView.swift
// 每周回顾：7 天得分、学习线完成情况、失分原因排行。
import Charts
import SwiftData
import SwiftUI

struct WeeklyReviewView: View {
    @Query(sort: \DayRecord.date, order: .reverse) private var records: [DayRecord]
    @State private var weekStart: Date

    private let calendar: Calendar
    private let now: Date

    init(calendar: Calendar = .current, now: Date = .now) {
        self.calendar = calendar
        self.now = now
        _weekStart = State(initialValue: Self.startOfWeek(for: now, calendar: calendar))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DSTheme.Spacing.md) {
                weekPicker

                if days.isEmpty {
                    ContentUnavailableView(
                        "这一周还没有记录",
                        systemImage: "calendar",
                        description: Text("使用几天后再回来看回顾")
                    )
                    .padding(.top, 40)
                } else {
                    scoreChart
                    summaryCards
                    trackSection
                    reasonSection
                }
            }
            .padding(DSTheme.Spacing.md)
        }
        .background(DSTheme.pageFill)
        .navigationTitle("本周回顾")
        .navigationBarTitleDisplayMode(.inline)
    }

    // MARK: 周切换

    private var weekPicker: some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            Button {
                shift(by: -7)
            } label: {
                Image(systemName: "chevron.left")
                    .frame(width: 32, height: 32)
                    .background(DSTheme.cardFill, in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("上一周")

            VStack(spacing: 2) {
                Text(rangeText)
                    .font(.subheadline.weight(.semibold))
                Text(isCurrentWeek ? "本周" : "第 \(weekNumber) 周")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity)

            Button {
                shift(by: 7)
            } label: {
                Image(systemName: "chevron.right")
                    .frame(width: 32, height: 32)
                    .background(DSTheme.cardFill, in: Circle())
            }
            .buttonStyle(.plain)
            .disabled(isCurrentWeek)
            .opacity(isCurrentWeek ? 0.4 : 1)
            .accessibilityLabel("下一周")
        }
    }

    // MARK: 图表

    private var scoreChart: some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
            Text("每日得分")
                .font(.headline)
            Chart(dayPoints) { point in
                if point.hasRecord {
                    BarMark(
                        x: .value("星期", point.label),
                        y: .value("得分", point.total)
                    )
                    .foregroundStyle(DSTheme.gradeColor(point.grade))
                    .cornerRadius(4)
                }
                RuleMark(y: .value("平均", average))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    .foregroundStyle(.secondary)
                    .annotation(position: .top, alignment: .leading) {
                        Text("平均 \(Int(average.rounded()))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
            }
            .chartYScale(domain: 0...100)
            .frame(height: 200)
            .accessibilityLabel("这一周每日得分柱状图")
        }
        .padding(DSTheme.Spacing.md)
        .dsCard(colorScheme)
    }

    // MARK: 概要

    private var summaryCards: some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            summaryCard(title: "周平均", value: String(format: "%.1f", average), icon: "chart.bar.fill")
            summaryCard(title: "最高", value: best?.text ?? "—", icon: "arrow.up.circle.fill")
            summaryCard(title: "最低", value: worst?.text ?? "—", icon: "arrow.down.circle.fill")
        }
    }

    private func summaryCard(title: String, value: String, icon: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Image(systemName: icon)
                .font(.footnote)
                .foregroundStyle(DSTheme.accent)
            Text(value)
                .font(.system(.title3, design: .rounded, weight: .semibold))
                .monospacedDigit()
            Text(title)
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(DSTheme.Spacing.sm)
        .dsCard(colorScheme)
    }

    // MARK: 学习线

    private var trackSection: some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
            Text("学习线")
                .font(.headline)
            if trackStats.isEmpty {
                Text("这一周没有学习任务")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(trackStats) { stat in
                    HStack(spacing: DSTheme.Spacing.sm) {
                        Circle()
                            .fill(DSTrack.color(stat.track))
                            .frame(width: 10, height: 10)
                        Text(DSTrack.title(stat.track))
                            .font(.subheadline)
                        Spacer()
                        Text("\(stat.done) / \(stat.total) 项")
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
            }
            Divider()
            HStack {
                Label("累计专注", systemImage: "timer")
                    .font(.subheadline)
                Spacer()
                Text(String(format: "%.1f 小时", focusHours))
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
        .padding(DSTheme.Spacing.md)
        .dsCard(colorScheme)
    }

    // MARK: 失分原因

    private var reasonSection: some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
            Text("失分最多的原因")
                .font(.headline)
            if reasons.isEmpty {
                Label("这一周没有明显失分", systemImage: "checkmark.seal.fill")
                    .font(.subheadline)
                    .foregroundStyle(.green)
            } else {
                ForEach(reasons) { reason in
                    HStack {
                        Text(reason.name)
                            .font(.subheadline)
                        Spacer()
                        Text("−\(String(format: "%.1f", reason.lost)) 分")
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.orange)
                    }
                }
            }
        }
        .padding(DSTheme.Spacing.md)
        .dsCard(colorScheme)
    }

    @Environment(\.colorScheme) private var colorScheme

    // MARK: 数据

    private var weekEnd: Date {
        calendar.date(byAdding: .day, value: 6, to: weekStart) ?? weekStart
    }

    private var isCurrentWeek: Bool {
        weekStart == Self.startOfWeek(for: now, calendar: calendar)
    }

    private var weekNumber: Int {
        calendar.component(.weekOfYear, from: weekStart)
    }

    private var rangeText: String {
        "\(DSFormat.monthDay(weekStart, calendar: calendar)) – \(DSFormat.monthDay(weekEnd, calendar: calendar))"
    }

    private func shift(by days: Int) {
        guard let next = calendar.date(byAdding: .day, value: days, to: weekStart) else { return }
        if days > 0 && next > Self.startOfWeek(for: now, calendar: calendar) { return }
        weekStart = next
    }

    private var days: [DayRecord] {
        let end = calendar.date(byAdding: .day, value: 1, to: weekEnd) ?? weekEnd
        return records
            .filter { $0.date >= weekStart && $0.date < end }
            .sorted { $0.date < $1.date }
    }

    private var dayPoints: [DSWeekPoint] {
        let byDate = Dictionary(days.map { (calendar.startOfDay(for: $0.date), $0) },
                                uniquingKeysWith: { first, _ in first })
        let labels = ["一", "二", "三", "四", "五", "六", "日"]
        return (0..<7).compactMap { offset in
            guard let date = calendar.date(byAdding: .day, value: offset, to: weekStart) else { return nil }
            let key = calendar.startOfDay(for: date)
            guard let record = byDate[key] else {
                return DSWeekPoint(date: date, label: labels[offset], total: 0, grade: "D", hasRecord: false)
            }
            let result = DayLifecycle.score(record, calendar: calendar)
            let total = record.finalScore ?? result.score.total
            return DSWeekPoint(
                date: date,
                label: labels[offset],
                total: total,
                grade: record.finalScore == nil ? result.score.grade : DSProgressExport.grade(for: total),
                hasRecord: true
            )
        }
    }

    private var average: Double {
        let scored = dayPoints.filter(\.hasRecord)
        guard !scored.isEmpty else { return 0 }
        return Double(scored.reduce(0) { $0 + $1.total }) / Double(scored.count)
    }

    private var best: DSWeekPoint? {
        dayPoints.filter(\.hasRecord).max { $0.total < $1.total }
    }

    private var worst: DSWeekPoint? {
        dayPoints.filter(\.hasRecord).min { $0.total < $1.total }
    }

    private var trackStats: [DSWeekTrack] {
        var planned: [String: Int] = [:]
        var done: [String: Int] = [:]
        for record in days {
            for item in DayLifecycle.orderedItems(record) where item.kind == .studyTask {
                let track = item.track ?? "my"
                planned[track, default: 0] += 1
                if item.status == .done { done[track, default: 0] += 1 }
            }
        }
        return DSTrack.order.compactMap { track in
            guard let total = planned[track], total > 0 else { return nil }
            return DSWeekTrack(track: track, done: done[track] ?? 0, total: total)
        }
    }

    private var focusHours: Double {
        let seconds = days.reduce(0) { partial, record in
            partial + record.items.reduce(0) { $0 + $1.focusSeconds }
        }
        return Double(seconds) / 3600
    }

    private var reasons: [DSReason] {
        let rules = ScoringRules.default
        var lostByReason: [String: Double] = [:]
        for record in days {
            let result = DayLifecycle.score(record, calendar: calendar)
            for (index, item) in result.items.enumerated() where index < result.score.breakdown.count {
                guard item.isScored, item.included else { continue }
                let entry = result.score.breakdown[index]
                let lost = entry.maxPoints - entry.earned
                guard lost > 0.05 else { continue }
                lostByReason[reasonName(item: item, entry: entry, rules: rules), default: 0] += lost
            }
        }
        return lostByReason
            .map { DSReason(name: $0.key, lost: $0.value) }
            .sorted { $0.lost > $1.lost }
            .prefix(3)
            .map { $0 }
    }

    private func reasonName(item: PlannedItem, entry: ItemScore, rules: ScoringRules) -> String {
        if item.status != .done { return "未完成" }
        if entry.completion < 1 {
            return item.isAttendance ? "迟到" : "计时不足"
        }
        if entry.timeFactor < 1 {
            return abs(entry.timeFactor - rules.afterNightFactor) < 0.0001 ? "22 点后完成" : "超时完成"
        }
        if entry.placeFactor < 1 { return "不在计划地点" }
        return "其他"
    }

    static func startOfWeek(for date: Date, calendar: Calendar) -> Date {
        let day = calendar.startOfDay(for: date)
        let weekday = calendar.component(.weekday, from: day)   // 1 = 周日
        let offset = (weekday + 5) % 7                          // 周一 = 0
        return calendar.date(byAdding: .day, value: -offset, to: day) ?? day
    }
}

// MARK: - 辅助类型

private struct DSWeekPoint: Identifiable {
    let date: Date
    let label: String
    let total: Int
    let grade: String
    let hasRecord: Bool
    var id: Date { date }
    var text: String { "\(total)" }
}

private struct DSWeekTrack: Identifiable {
    let track: String
    let done: Int
    let total: Int
    var id: String { track }
}

private struct DSReason: Identifiable {
    let name: String
    let lost: Double
    var id: String { name }
}

// MARK: - 预览

#Preview("本周回顾") {
    NavigationStack {
        WeeklyReviewView(calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
}

#Preview("本周回顾 · 深色") {
    NavigationStack {
        WeeklyReviewView(calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
    .preferredColorScheme(.dark)
}
