// DailyScore/Views/HealthCardView.swift
// 今日页的作息与健康卡片：睡眠、日常指标、体能训练、健身自动核验。
import SwiftData
import SwiftUI

struct HealthCardView: View {
    let record: DayRecord
    var calendar: Calendar = .current
    /// TodayView 下拉刷新后 +1，触发重新读取。
    var refreshToken: Int = 0
    /// 预览用：给了就不再访问 HealthKit。
    var previewHealth: DSHealthDay? = nil

    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme

    @State private var health: DSHealthDay?
    /// 上一次真正读「健康」用的 refreshToken（下拉刷新会 +1，强制重读）
    @State private var loadedToken: Int?
    @State private var candidates: [(item: PlannedItem, workout: DSHealthDay.Workout)] = []
    @State private var showManual = false
    @State private var completingGym = false

    var body: some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
            header
            sleepSection
            metricsSection
            workoutsSection
            candidateSection
        }
        .padding(DSTheme.Spacing.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .dsCard(colorScheme)
        .task(id: refreshToken) { await load() }
        .sheet(isPresented: $showManual) {
            NavigationStack {
                ManualSleepView(record: record, calendar: calendar)
            }
        }
    }

    // MARK: 头部

    private var header: some View {
        HStack {
            Label("作息", systemImage: "moon.zzz.fill")
                .font(.headline)
            if let source {
                Text(source)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(DSTheme.accent)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(DSTheme.accent.opacity(0.14), in: Capsule())
            }
            Spacer()
            if record.sleepStart != nil {
                Button("修改") { showManual = true }
                    .font(.footnote)
            }
        }
    }

    private var source: String? {
        switch record.sleepSource {
        case "manual": return "手动"
        case "health": return "健康"
        default: return nil
        }
    }

    // MARK: 睡眠

    @ViewBuilder
    private var sleepSection: some View {
        if let start = record.sleepStart, let end = record.sleepEnd {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .firstTextBaseline) {
                    Text("\(DSFormat.time(start, calendar: calendar)) – \(DSFormat.time(end, calendar: calendar))")
                        .font(.system(.title3, design: .rounded, weight: .semibold))
                        .monospacedDigit()
                    Spacer()
                    Text("作息分 \(DSFormat.points(sleepScore)) / 10")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(sleepScore < 5 ? Color.orange : Color.secondary)
                }
                Text(sleepDurationText)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                if let detail = sleepDetail {
                    Text(detail)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Text("目标 \(DSSleepGoal.current.bedtimeText) 入睡 · 睡 \(goalDurationText)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        } else {
            HStack(spacing: DSTheme.Spacing.sm) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("没有睡眠数据")
                        .font(.subheadline)
                    Text("戴手表睡，或在设置里打开健康读取")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button {
                    showManual = true
                } label: {
                    Label("手动填写", systemImage: "square.and.pencil")
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .controlSize(.small)
            }
        }
    }

    private var goalDurationText: String {
        let minutes = DSSleepGoal.current.durationMinutes
        let hours = minutes / 60, rest = minutes % 60
        return rest == 0 ? "\(hours) 小时" : "\(hours) 小时 \(rest) 分"
    }

    private var sleepDurationText: String {
        let minutes: Int?
        if let asleep = record.asleepMinutes {
            minutes = asleep
        } else if let start = record.sleepStart, let end = record.sleepEnd {
            minutes = Int(end.timeIntervalSince(start) / 60)
        } else {
            minutes = nil
        }
        guard let minutes else { return "时长未知" }
        let hours = minutes / 60
        let rest = minutes % 60
        return rest == 0 ? "睡了 \(hours) 小时" : "睡了 \(hours) 小时 \(rest) 分"
    }

    private var sleepDetail: String? {
        guard let health else { return nil }
        var parts: [String] = []
        if let deep = health.deepMinutes { parts.append("深睡 \(deep) 分") }
        if let rem = health.remMinutes { parts.append("REM \(rem) 分") }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private var sleepScore: Double {
        ScoringEngine.sleepPoints(
            day: ScoringDayInput(
                date: record.date,
                planLockedAt: nil,
                suggestedWeight: 0,
                items: [],
                screenTimePenalty: 0,
                sleepStart: record.sleepStart,
                asleepMinutes: record.asleepMinutes
            ),
            dayStart: calendar.startOfDay(for: record.date),
            rules: .default
        )
    }

    // MARK: 日常指标

    @ViewBuilder
    private var metricsSection: some View {
        let metrics = dailyMetrics
        if !metrics.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: DSTheme.Spacing.sm) {
                    ForEach(metrics, id: \.label) { metric in
                        HStack(spacing: 4) {
                            Image(systemName: metric.icon)
                                .font(.caption2)
                                .foregroundStyle(DSTheme.accent)
                            Text(metric.label)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text(metric.value)
                                .font(.caption.monospacedDigit().weight(.medium))
                        }
                    }
                }
            }
        }
    }

    private var dailyMetrics: [(icon: String, label: String, value: String)] {
        guard let health else { return [] }
        var metrics: [(String, String, String)] = []
        if let steps = health.steps { metrics.append(("shoeprints.fill", "步数", "\(steps)")) }
        if let kcal = health.activeKcal { metrics.append(("flame.fill", "千卡", "\(kcal)")) }
        if let exercise = health.exerciseMinutes { metrics.append(("figure.walk", "锻炼", "\(exercise) 分")) }
        if let heart = health.restingHeartRate { metrics.append(("heart.fill", "静息心率", "\(heart)")) }
        if let hrv = health.hrvMs { metrics.append(("waveform.path.ecg", "HRV", "\(hrv) ms")) }
        return metrics
    }

    // MARK: 体能训练

    @ViewBuilder
    private var workoutsSection: some View {
        if let workouts = health?.workouts, !workouts.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                Divider()
                Text("体能训练")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                ForEach(Array(workouts.enumerated()), id: \.offset) { _, workout in
                    HStack(spacing: DSTheme.Spacing.xs) {
                        Image(systemName: "figure.strengthtraining.traditional")
                            .font(.caption)
                            .foregroundStyle(DSTheme.accent)
                        Text(workout.type)
                            .font(.caption)
                        Text("\(DSFormat.time(workout.start, calendar: calendar))–\(DSFormat.time(workout.end, calendar: calendar))")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                        Spacer()
                        if let kcal = workout.kcal {
                            Text("\(Int(kcal.rounded())) 千卡")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }
        }
    }

    // MARK: 健身候选

    @ViewBuilder
    private var candidateSection: some View {
        if let first = candidates.first {
            Button {
                complete(first)
            } label: {
                HStack(spacing: DSTheme.Spacing.xs) {
                    if completingGym {
                        ProgressView()
                    } else {
                        Image(systemName: "figure.strengthtraining.traditional")
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("检测到 \(DSFormat.time(first.workout.start, calendar: calendar))–\(DSFormat.time(first.workout.end, calendar: calendar)) \(first.workout.type)")
                            .font(.subheadline.weight(.semibold))
                        Text("一键完成健身")
                            .font(.caption)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "checkmark.circle.fill")
                }
                .padding(DSTheme.Spacing.sm)
                .frame(maxWidth: .infinity, alignment: .leading)
                .foregroundStyle(.white)
                .background(Color.green, in: RoundedRectangle(cornerRadius: 14))
            }
            .buttonStyle(.plain)
            .disabled(completingGym)
        }
    }

    // MARK: 数据

    private func load() async {
        if let previewHealth {
            health = previewHealth
            candidates = DayLifecycle.gymCandidates(record, health: previewHealth)
            return
        }
        guard HealthService.isEnabled else {
            health = nil
            candidates = []
            return
        }
        // 5 分钟内读过、也没有下拉刷新：用缓存，不再查「健康」（查询要几百毫秒，查完还会改写当天记录）
        if loadedToken == nil || loadedToken == refreshToken, let cached = DSHealthCache.fresh(for: record.date) {
            loadedToken = refreshToken
            health = cached
            candidates = DayLifecycle.gymCandidates(record, health: cached)
            return
        }
        let day = await DayLifecycle.refreshHealth(record, context: context, calendar: calendar)
        DSHealthCache.store(day, for: record.date)
        loadedToken = refreshToken
        health = day
        candidates = DayLifecycle.gymCandidates(record, health: day)
    }

    private func complete(_ candidate: (item: PlannedItem, workout: DSHealthDay.Workout)) {
        completingGym = true
        Task {
            await DayLifecycle.completeGym(candidate.item, with: candidate.workout, context: context)
            completingGym = false
            await load()
        }
    }
}

// MARK: - 预览

#Preview("健康卡") {
    HealthCardPreview()
}

#Preview("健康卡 · 深色") {
    HealthCardPreview()
        .preferredColorScheme(.dark)
}

private struct HealthCardPreview: View {
    private let calendar = PreviewData.calendar

    private var day: Date {
        calendar.startOfDay(for: PreviewData.day.date)
    }

    private func at(_ hour: Int, _ minute: Int) -> Date {
        calendar.date(bySettingHour: hour, minute: minute, second: 0, of: day) ?? day
    }

    private var health: DSHealthDay {
        DSHealthDay(
            date: day,
            sleepStart: calendar.date(byAdding: .hour, value: -1, to: day),
            sleepEnd: at(7, 10),
            asleepMinutes: 455,
            deepMinutes: 82,
            remMinutes: 96,
            awakeMinutes: 12,
            steps: 8421,
            activeKcal: 486,
            exerciseMinutes: 42,
            restingHeartRate: 57,
            hrvMs: 48,
            workouts: [
                .init(type: "力量训练", start: at(17, 2), end: at(17, 55), kcal: 312)
            ]
        )
    }

    var body: some View {
        HealthCardView(
            record: PreviewData.day,
            calendar: calendar,
            previewHealth: health
        )
        .padding(DSTheme.Spacing.md)
        .background(DSTheme.pageFill)
    }
}

/// 当天健康数据的内存缓存（5 分钟），避免卡片重建、回到前台时反复查询 HealthKit
@MainActor
enum DSHealthCache {
    private static var entries: [Date: (day: DSHealthDay, at: Date)] = [:]
    static let lifetime: TimeInterval = 5 * 60

    static func fresh(for date: Date, now: Date = .now) -> DSHealthDay? {
        guard let entry = entries[date], now.timeIntervalSince(entry.at) < lifetime else { return nil }
        return entry.day
    }

    static func store(_ day: DSHealthDay, for date: Date, now: Date = .now) {
        entries[date] = (day, now)
    }
}
