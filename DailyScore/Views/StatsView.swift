// DailyScore/Views/StatsView.swift
import Charts
import SwiftData
import SwiftUI

/// 统计页：得分趋势、学习任务完成率、关键指标。计算只在数据变化时做一次。
struct StatsView: View {
    @Query(sort: \DayRecord.date, order: .reverse) private var records: [DayRecord]
    @State private var range: DSRange = .week
    @State private var snapshot: DSStatsSnapshot?
    @State private var categories: [DSStatsCategory] = []
    @State private var hiddenCategoryIDs: Set<String> = []
    @State private var showCategoryEditor = false

    private let calendar: Calendar
    private let now: Date

    init(calendar: Calendar = .current, now: Date = .now) {
        self.calendar = calendar
        self.now = now
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DSTheme.Spacing.md) {
                Picker("时间范围", selection: $range) {
                    ForEach(DSRange.allCases) { range in
                        Text(range.title).tag(range)
                    }
                }
                .pickerStyle(.segmented)

                if let snapshot {
                    if snapshot.points.isEmpty {
                        ContentUnavailableView(
                            "还没有可统计的数据",
                            systemImage: "chart.xyaxis.line",
                            description: Text("完成今天的计划后，这里会出现得分趋势")
                        )
                        .padding(.top, 40)
                    } else {
                        scoreChart(snapshot)
                        trackChart(snapshot)
                        metricsGrid(snapshot)
                    }                } else {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.top, 60)
                }
            }
            .padding(DSTheme.Spacing.md)
        }
        .background(DSTheme.pageFill)
        .navigationTitle("统计")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                NavigationLink {
                    WeeklyReviewView(calendar: calendar, now: now)
                } label: {
                    Text("本周回顾")
                }
            }
        }
        .task {
            if !loadCategoriesIfNeeded() { rebuildIfNeeded() }
        }
        .onChange(of: range) { _, _ in rebuild() }
        .onChange(of: records.count) { _, _ in rebuild() }
        .onAppear {
            if !loadCategoriesIfNeeded() { rebuildIfNeeded() }
        }
        .sheet(isPresented: $showCategoryEditor) {
            NavigationStack {
                DSStatsCategoryEditor(
                    builtIns: categories.filter { !$0.isCustom },
                    initialCustoms: categories.filter(\.isCustom),
                    initialHidden: hiddenCategoryIDs
                ) { newCustoms, newHidden in
                    let updated = categories.filter { !$0.isCustom } + newCustoms
                    categories = updated
                    hiddenCategoryIDs = newHidden
                    DSStatsCategoryStore.saveCustom(newCustoms)
                    DSStatsCategoryStore.saveHiddenIDs(newHidden)
                    snapshot = compute(categories: updated, hidden: newHidden)
                }
            }
        }
    }

    // MARK: 图表

    private func scoreChart(_ snapshot: DSStatsSnapshot) -> some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
            Text("每日得分")
                .font(.headline)
            Chart(snapshot.points) { point in
                AreaMark(
                    x: .value("日期", point.date, unit: .day),
                    y: .value("得分", point.total)
                )
                .interpolationMethod(.catmullRom)
                .foregroundStyle(
                    LinearGradient(
                        colors: [DSTheme.accent.opacity(0.32), DSTheme.accent.opacity(0.02)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )

                LineMark(
                    x: .value("日期", point.date, unit: .day),
                    y: .value("得分", point.total)
                )
                .interpolationMethod(.catmullRom)
                .foregroundStyle(DSTheme.accent)
                .lineStyle(StrokeStyle(lineWidth: 2.5, lineCap: .round))

                PointMark(
                    x: .value("日期", point.date, unit: .day),
                    y: .value("得分", point.total)
                )
                .foregroundStyle(DSTheme.gradeColor(point.grade))
                .symbolSize(44)

                RuleMark(y: .value("目标", 80))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 4]))
                    .foregroundStyle(.secondary)
                    .annotation(position: .top, alignment: .trailing) {
                        Text("目标 80")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
            }
            .chartYScale(domain: 0...100)
            .chartXScale(domain: xDomain)
            .chartXAxis {
                AxisMarks(values: snapshot.axisTicks) { value in
                    AxisGridLine()
                    AxisValueLabel {
                        if let date = value.as(Date.self) {
                            Text(DSFormat.monthDay(date, calendar: calendar))
                        }
                    }
                }
            }
            .chartYAxis {
                AxisMarks(values: [0, 40, 80, 100])
            }
            .frame(height: 210)
            .accessibilityLabel("每日得分折线图，共 \(snapshot.points.count) 天")
        }
        .padding(DSTheme.Spacing.md)
        .dsCard(scheme)
    }

    private func trackChart(_ snapshot: DSStatsSnapshot) -> some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
            HStack {
                Text("学习任务完成率")
                    .font(.headline)
                Spacer(minLength: 0)
                Button("编辑") { showCategoryEditor = true }
                    .font(.footnote)
                    .accessibilityLabel("编辑学习任务完成率分类")
            }

            if snapshot.categoryStats.isEmpty {
                Text("没有显示的学习线，点「编辑」勾选。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(snapshot.categoryStats) { stat in
                    categoryRow(stat)
                }
            }
        }
        .padding(DSTheme.Spacing.md)
        .dsCard(scheme)
    }

    private func categoryRow(_ stat: DSCategoryStat) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Circle()
                    .fill(stat.category.color)
                    .frame(width: 8, height: 8)
                Text(stat.category.name)
                    .font(.subheadline)
                Spacer(minLength: 0)
                Text(stat.percentText)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            ProgressView(value: stat.rate ?? 0)
                .tint(stat.category.color)
                .opacity(stat.rate == nil ? 0 : 1)
            if let detail = stat.detail {
                Text(detail)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(stat.category.name) 完成率 \(stat.percentText)")
    }

    private func metricsGrid(_ snapshot: DSStatsSnapshot) -> some View {
        LazyVGrid(
            columns: [GridItem(.flexible(), spacing: DSTheme.Spacing.sm),
                      GridItem(.flexible(), spacing: DSTheme.Spacing.sm)],
            spacing: DSTheme.Spacing.sm
        ) {
            ForEach(snapshot.metrics) { metric in
                VStack(alignment: .leading, spacing: 6) {
                    Image(systemName: metric.systemImage)
                        .font(.subheadline)
                        .foregroundStyle(DSTheme.accent)
                    Text(metric.value)
                        .font(.system(.title3, design: .rounded, weight: .semibold))
                        .monospacedDigit()
                    Text(metric.title)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    if let detail = metric.detail {
                        Text(detail)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(DSTheme.Spacing.sm)
                .dsCard(scheme)
                .accessibilityElement(children: .combine)
            }
        }
    }

    private var scheme: ColorScheme {
        colorScheme
    }

    @Environment(\.colorScheme) private var colorScheme

    // MARK: 计算

    private func rebuildIfNeeded() {
        if snapshot == nil { rebuild() }
    }

    private func rebuild() {
        snapshot = compute(categories: categories, hidden: hiddenCategoryIDs)
    }

    private func compute(categories: [DSStatsCategory], hidden: Set<String>) -> DSStatsSnapshot {
        let days = filteredDays()
        let points = days.map { record in
            DSScorePoint(
                date: record.date,
                total: totalScore(record),
                grade: grade(record)
            )
        }
        return DSStatsSnapshot(
            points: points,
            axisTicks: axisTicks(for: days),
            categoryStats: categoryStats(for: days, categories: categories, hidden: hidden),
            metrics: metrics(for: days, points: points)
        )
    }

    /// 第一次进入时读取分类；返回是否真的读过（避免重复读 UserDefaults）。
    @discardableResult
    private func loadCategoriesIfNeeded() -> Bool {
        guard categories.isEmpty else { return false }
        let loaded = DSStatsCategoryStore.categories()
        let hidden = DSStatsCategoryStore.loadHiddenIDs()
        categories = loaded
        hiddenCategoryIDs = hidden
        snapshot = compute(categories: loaded, hidden: hidden)
        return true
    }

    private func filteredDays() -> [DayRecord] {
        let start = calendar.date(
            byAdding: .day,
            value: -(range.days - 1),
            to: calendar.startOfDay(for: now)
        ) ?? now
        // 提前规划会生成未来的天：统计只看到今天为止，同一天只取一条
        let today = calendar.startOfDay(for: now)
        var seen = Set<Date>()
        return records
            .filter { $0.date >= start && $0.date <= today }
            .sorted { $0.date < $1.date }
            .filter { seen.insert(calendar.startOfDay(for: $0.date)).inserted }
    }

    private func totalScore(_ record: DayRecord) -> Int {
        if let final = record.finalScore { return final }
        return DayLifecycle.score(record, calendar: calendar).score.total
    }

    private func grade(_ record: DayRecord) -> String {
        if record.finalScore != nil {
            let total = totalScore(record)
            switch total {
            case 90...: return "S"
            case 80..<90: return "A"
            case 65..<80: return "B"
            case 50..<65: return "C"
            default: return "D"
            }
        }
        return DayLifecycle.score(record, calendar: calendar).score.grade
    }

    /// 横轴固定为所选范围（今天往前 7 / 30 天），不随有没有记录变化
    private var xDomain: ClosedRange<Date> {
        let today = calendar.startOfDay(for: now)
        let first = calendar.date(byAdding: .day, value: -(range.days - 1), to: today) ?? today
        let end = calendar.date(byAdding: .hour, value: 12, to: today) ?? today
        return calendar.date(byAdding: .hour, value: -12, to: first)! ... end
    }

    private func axisTicks(for days: [DayRecord]) -> [Date] {
        let today = calendar.startOfDay(for: now)
        guard !days.isEmpty,
              let first = calendar.date(byAdding: .day, value: -(range.days - 1), to: today) else { return [] }
        let last = today
        let step = range == .week ? 1 : 7
        var ticks: [Date] = []
        var cursor = calendar.startOfDay(for: first)
        var index = 0
        while cursor <= last {
            if index % step == 0 { ticks.append(cursor) }
            guard let next = calendar.date(byAdding: .day, value: 1, to: cursor) else { break }
            cursor = next
            index += 1
        }
        return ticks
    }

    private func categoryStats(
        for days: [DayRecord],
        categories: [DSStatsCategory],
        hidden: Set<String>
    ) -> [DSCategoryStat] {
        let items: [DSStatsCategoryItem] = days
            .flatMap { DayLifecycle.orderedItems($0) }
            .filter { $0.kind != .notice }
            .map { item in
                DSStatsCategoryItem(
                    title: item.title,
                    track: item.track,
                    isScored: item.isScored && item.included,
                    isDone: item.status == .done
                )
            }
        return categories
            .filter { !hidden.contains($0.id) }
            .map { category in
                let count = DSStatsCategoryMath.count(items: items, category: category)
                return DSCategoryStat(category: category, done: count.done, total: count.total)
            }
    }

    private func metrics(for days: [DayRecord], points: [DSScorePoint]) -> [DSMetric] {
        let all = days.flatMap { DayLifecycle.orderedItems($0) }
        let attendance = all.filter(\.isAttendance)
        let onTimeAttendance = attendance.filter { item in
            guard item.status == .done, let completed = item.completedAt, let start = item.start else {
                return false
            }
            return completed <= start.addingTimeInterval(Double(ScoringRules.default.checkInMinutes) * 60)
        }
        let doneItems = all.filter { $0.status == .done && $0.kind != .notice }
        let onTimeDone = doneItems.filter { item in
            guard let completed = item.completedAt else { return false }
            let deadline = item.end
                ?? calendar.date(bySettingHour: ScoringRules.default.nightCutoffHour,
                                 minute: 0, second: 0, of: item.start ?? completed)
                ?? completed
            return completed <= deadline
        }
        let located = doneItems.filter {
            $0.locationMatch == .inPlace || $0.locationMatch == .outside || $0.locationMatch == .unknown
        }
        let inPlace = located.filter { $0.locationMatch == .inPlace }
        let lateNight = doneItems.filter { item in
            guard let completed = item.completedAt else { return false }
            return calendar.component(.hour, from: completed) >= ScoringRules.default.nightCutoffHour
        }
        let focusHours = Double(all.reduce(0) { $0 + $1.focusSeconds }) / 3600
        let average = points.isEmpty
            ? 0
            : Double(points.reduce(0) { $0 + $1.total }) / Double(points.count)

        let sleepDays = days.filter { $0.asleepMinutes != nil }
        let averageSleepMinutes = sleepDays.isEmpty
            ? nil
            : Double(sleepDays.reduce(0) { $0 + ($1.asleepMinutes ?? 0) }) / Double(sleepDays.count)
        let averageSleepText: String
        if let minutes = averageSleepMinutes {
            averageSleepText = "\(Int(minutes) / 60) 小时 \(Int(minutes) % 60) 分"
        } else {
            averageSleepText = "—"
        }
        let bedtimeDays = days.filter { $0.sleepStart != nil }
        let averageBedtimeText: String
        if bedtimeDays.isEmpty {
            averageBedtimeText = "—"
        } else {
            let offsets = bedtimeDays.map { day -> Double in
                let dayStart = calendar.startOfDay(for: day.date)
                return (day.sleepStart ?? dayStart).timeIntervalSince(dayStart) / 60
            }
            let average = offsets.reduce(0, +) / Double(offsets.count)
            var minutes = Int(average.rounded()) % 1440
            if minutes < 0 { minutes += 1440 }
            averageBedtimeText = String(format: "%02d:%02d", minutes / 60, minutes % 60)
        }

        return [
            DSMetric(title: "平均分", value: String(format: "%.1f", average),
                     detail: "\(points.count) 天", systemImage: "gauge.with.dots.needle.50percent"),
            DSMetric(title: "平均睡眠", value: averageSleepText,
                     detail: "\(sleepDays.count) 天有数据", systemImage: "moon.zzz.fill"),
            DSMetric(title: "平均入睡", value: averageBedtimeText,
                     detail: "\(bedtimeDays.count) 天有数据", systemImage: "bed.double.fill"),
            DSMetric(title: "出席率", value: percent(onTimeAttendance.count, attendance.count),
                     detail: "\(onTimeAttendance.count)/\(attendance.count) 次按时签到",
                     systemImage: "person.badge.clock"),
            DSMetric(title: "按时完成率", value: percent(onTimeDone.count, doneItems.count),
                     detail: "\(onTimeDone.count)/\(doneItems.count) 项", systemImage: "clock.badge.checkmark"),
            DSMetric(title: "计划地点完成率", value: percent(inPlace.count, located.count),
                     detail: "\(inPlace.count)/\(located.count) 项", systemImage: "mappin.and.ellipse"),
            DSMetric(title: "22 点后完成", value: "\(lateNight.count) 次",
                     detail: "只算 60% 的时间系数", systemImage: "moon.zzz.fill"),
            DSMetric(title: "累计专注", value: String(format: "%.1f 小时", focusHours),
                     detail: "计时累计", systemImage: "timer"),
            DSMetric(title: "当前连胜", value: "\(streak(points)) 天",
                     detail: "连续 ≥80 分", systemImage: "flame.fill"),
        ]
    }

    private func streak(_ points: [DSScorePoint]) -> Int {
        let sorted = points.sorted { $0.date > $1.date }
        var count = 0
        var expected: Date?
        for point in sorted {
            let day = calendar.startOfDay(for: point.date)
            if let expected, day != expected { break }
            guard point.total >= 80 else { break }
            count += 1
            expected = calendar.date(byAdding: .day, value: -1, to: day)
        }
        return count
    }

    private func percent(_ numerator: Int, _ denominator: Int) -> String {
        guard denominator > 0 else { return "—" }
        return "\(Int((Double(numerator) / Double(denominator) * 100).rounded()))%"
    }
}

// MARK: - 辅助类型

enum DSRange: String, CaseIterable, Identifiable {
    case week, month

    var id: String { rawValue }

    var title: String {
        switch self {
        case .week: return "近 7 天"
        case .month: return "近 30 天"
        }
    }

    var days: Int {
        switch self {
        case .week: return 7
        case .month: return 30
        }
    }
}

private struct DSScorePoint: Identifiable {
    let date: Date
    let total: Int
    let grade: String
    var id: Date { date }
}

private struct DSCategoryStat: Identifiable {
    let category: DSStatsCategory
    let done: Int
    let total: Int
    var id: String { category.id }

    var rate: Double? {
        total == 0 ? nil : Double(done) / Double(total)
    }

    var percentText: String {
        guard let rate else { return "—" }
        return "\(Int((rate * 100).rounded()))%"
    }

    var detail: String? {
        total == 0 ? nil : "\(done) / \(total) 项"
    }
}

private struct DSMetric: Identifiable {
    let title: String
    let value: String
    let detail: String?
    let systemImage: String
    var id: String { title }
}

private struct DSStatsSnapshot {
    let points: [DSScorePoint]
    let axisTicks: [Date]
    let categoryStats: [DSCategoryStat]
    let metrics: [DSMetric]
}

// MARK: - 预览

#Preview("统计") {
    NavigationStack {
        StatsView(calendar: PreviewData.calendar, now: DSStatsPreviewData.today)
    }
    .modelContainer(DSStatsPreviewData.container)
}

#Preview("统计 · 深色") {
    NavigationStack {
        StatsView(calendar: PreviewData.calendar, now: DSStatsPreviewData.today)
    }
    .modelContainer(DSStatsPreviewData.container)
    .preferredColorScheme(.dark)
}

@MainActor
private enum DSStatsPreviewData {
    static let calendar = PreviewData.calendar
    static let today: Date = calendar.startOfDay(for: Date.now)

    static let container: ModelContainer = {
        let configuration = ModelConfiguration(isStoredInMemoryOnly: true)
        let container: ModelContainer
        do {
            container = try ModelContainer(
                for: DayRecord.self, PlannedItem.self, SavedPlace.self,
                configurations: configuration
            )
        } catch {
            fatalError("统计预览容器创建失败：\(error)")
        }
        seed(container.mainContext)
        return container
    }()

    private static func seed(_ context: ModelContext) {
        let tracks = ["dk", "ip", "iw", "my"]
        for offset in 0..<14 {
            guard let date = calendar.date(byAdding: .day, value: -offset, to: today) else { continue }
            let score = 62 + (offset * 11) % 38
            let record = DayRecord(
                date: date,
                planLockedAt: calendar.date(bySettingHour: 8, minute: 5, second: 0, of: date),
                suggestedWeight: 10,
                finalScore: offset == 0 ? nil : score
            )
            var items: [PlannedItem] = []
            for index in 0..<3 {
                let track = tracks[(offset + index) % tracks.count]
                let done = (offset + index) % 4 != 0
                let start = calendar.date(bySettingHour: 14 + index, minute: 0, second: 0, of: date)
                let item = PlannedItem(
                    itemId: "preview-\(offset)-\(index)",
                    title: "\(DSTrack.title(track)) 练习 \(index + 1)",
                    kindRaw: ItemKind.studyTask.rawValue,
                    placeRaw: PlaceKind.school.rawValue,
                    start: start,
                    end: start?.addingTimeInterval(3600),
                    weight: 3,
                    estMinutes: 60,
                    track: track,
                    statusRaw: done ? ItemStatus.done.rawValue : ItemStatus.pending.rawValue,
                    completedAt: done ? start?.addingTimeInterval(3000) : nil,
                    locationMatchRaw: done ? LocationMatch.inPlace.rawValue : nil,
                    focusSeconds: done ? 3600 : 0
                )
                item.day = record
                items.append(item)
            }
            let words = PlannedItem(
                itemId: "preview-words-\(offset)",
                title: "英语单词",
                kindRaw: ItemKind.wordsTask.rawValue,
                placeRaw: PlaceKind.any.rawValue,
                weight: 3,
                statusRaw: offset % 2 == 0 ? ItemStatus.done.rawValue : ItemStatus.pending.rawValue
            )
            words.day = record
            items.append(words)
            record.items = items
            context.insert(record)
        }
        try? context.save()
    }
}
