// DailyScoreWidget/DailyScoreWidget.swift
// 桌面与锁屏小组件：今日得分圆环 + 正在进行 / 接下来的项目。点小组件打开 App。
import WidgetKit
import SwiftUI

struct DSEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

struct DSProvider: TimelineProvider {
    func placeholder(in context: Context) -> DSEntry { DSEntry(date: .now, snapshot: .sample) }

    func getSnapshot(in context: Context, completion: @escaping (DSEntry) -> Void) {
        completion(DSEntry(date: .now, snapshot: context.isPreview ? .sample : WidgetSnapshot.load()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<DSEntry>) -> Void) {
        let now = Date.now
        let snapshot = WidgetSnapshot.load()
        var dates = [now] + (snapshot?.refreshDates(after: now) ?? [])
        dates = Array(dates.prefix(40))
        let entries = dates.map { DSEntry(date: $0, snapshot: snapshot) }
        // 过了午夜需要 App 生成新的一天；到时显示提示
        let midnight = Calendar.current.startOfDay(for: now).addingTimeInterval(86_400 + 60)
        completion(Timeline(entries: entries, policy: .after(min(dates.last ?? midnight, midnight))))
    }
}

// MARK: - 视图

struct DSWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: DSEntry

    private var isToday: Bool {
        guard let s = entry.snapshot else { return false }
        return Calendar.current.isDate(s.day, inSameDayAs: entry.date)
    }

    var body: some View {
        Group {
            if let s = entry.snapshot, isToday {
                switch family {
                case .systemSmall: small(s)
                case .systemMedium: medium(s)
                case .accessoryCircular: circular(s)
                case .accessoryRectangular: rectangular(s)
                default: small(s)
                }
            } else {
                empty
            }
        }
        .containerBackground(for: .widget) { background }
    }

    @ViewBuilder private var background: some View {
        if family == .accessoryCircular || family == .accessoryRectangular {
            Color.clear
        } else {
            LinearGradient(colors: [Color(red: 0.24, green: 0.31, blue: 0.77), Color(red: 0.11, green: 0.13, blue: 0.40)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
        }
    }

    private var empty: some View {
        VStack(spacing: 6) {
            Image(systemName: "sunrise.fill").font(.title2)
            Text("打开 DailyScore\n生成今天的计划").font(.caption).multilineTextAlignment(.center)
        }
        .foregroundStyle(.white)
    }

    // 小：圆环 + 下一项
    private func small(_ s: WidgetSnapshot) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                ring(s, size: 56, line: 7)
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text(s.grade).font(.title2.weight(.heavy)).foregroundStyle(gradeColor(s.grade))
                    Text("\(s.doneCount)/\(s.scoredCount)").font(.caption2.monospacedDigit()).foregroundStyle(.white.opacity(0.75))
                }
            }
            Spacer(minLength: 0)
            if !s.locked {
                Label("待确认计划", systemImage: "exclamationmark.circle.fill")
                    .font(.caption2.weight(.semibold)).foregroundStyle(.yellow)
            }
            if let item = s.current(at: entry.date) ?? s.upcoming(after: entry.date, limit: 1).first {
                itemLine(item, now: entry.date, compact: true)
            } else {
                Text("今天的项目都过去了").font(.caption).foregroundStyle(.white.opacity(0.8))
            }
        }
        .foregroundStyle(.white)
    }

    // 中：圆环 + 当前 + 接下来 3 项
    private func medium(_ s: WidgetSnapshot) -> some View {
        HStack(spacing: 14) {
            VStack(spacing: 6) {
                ring(s, size: 84, line: 9)
                Text(s.locked ? "\(s.doneCount)/\(s.scoredCount) 项" : "待确认计划")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(s.locked ? .white.opacity(0.8) : .yellow)
            }
            VStack(alignment: .leading, spacing: 6) {
                let current = s.current(at: entry.date)
                if let current { itemLine(current, now: entry.date, compact: false) }
                ForEach(s.upcoming(after: entry.date, limit: current == nil ? 4 : 3)) { item in
                    itemLine(item, now: entry.date, compact: false)
                }
                if current == nil && s.upcoming(after: entry.date, limit: 1).isEmpty {
                    Text("今天的项目都过去了").font(.caption).foregroundStyle(.white.opacity(0.8))
                }
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .foregroundStyle(.white)
    }

    // 锁屏圆形
    private func circular(_ s: WidgetSnapshot) -> some View {
        Gauge(value: Double(s.total), in: 0...100) {
            Text("分")
        } currentValueLabel: {
            Text("\(s.total)").font(.system(.title3, design: .rounded).weight(.bold))
        }
        .gaugeStyle(.accessoryCircularCapacity)
    }

    // 锁屏长条
    private func rectangular(_ s: WidgetSnapshot) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text("今日 \(s.total) 分 · \(s.grade)").font(.headline)
            if let item = s.current(at: entry.date) {
                Text("进行中：\(item.title)").lineLimit(1)
            } else if let next = s.upcoming(after: entry.date, limit: 1).first, let start = next.start {
                Text("\(start, format: .dateTime.hour().minute()) \(next.title)").lineLimit(1)
            } else {
                Text("已完成 \(s.doneCount)/\(s.scoredCount) 项")
            }
        }
    }

    private func ring(_ s: WidgetSnapshot, size: CGFloat, line: CGFloat) -> some View {
        ZStack {
            Circle().stroke(.white.opacity(0.15), lineWidth: line)
            Circle()
                .trim(from: 0, to: CGFloat(s.total) / 100)
                .stroke(AngularGradient(colors: [Color(red: 1, green: 0.88, blue: 0.48), .orange], center: .center),
                        style: StrokeStyle(lineWidth: line, lineCap: .round))
                .rotationEffect(.degrees(-90))
            Text("\(s.total)")
                .font(.system(size: size * 0.36, weight: .bold, design: .rounded))
                .monospacedDigit()
        }
        .frame(width: size, height: size)
    }

    private func itemLine(_ item: WidgetSnapshot.Item, now: Date, compact: Bool) -> some View {
        let running = item.start.map { $0 <= now } ?? false
        return HStack(alignment: .firstTextBaseline, spacing: 6) {
            Circle().fill(trackColor(item.track)).frame(width: 6, height: 6)
            if let start = item.start {
                Text(start, format: .dateTime.hour().minute())
                    .font(.caption2.monospacedDigit().weight(running ? .bold : .regular))
                    .foregroundStyle(running ? .yellow : .white.opacity(0.75))
            }
            Text(item.title)
                .font(compact ? .caption2 : .caption)
                .lineLimit(compact ? 2 : 1)
        }
    }

    private func trackColor(_ track: String?) -> Color {
        switch track {
        case "jt": return Color(red: 1, green: 0.45, blue: 0.40)
        case "dk": return Color(red: 1, green: 0.76, blue: 0.20)
        case "ip", "iw": return Color(red: 0.40, green: 0.78, blue: 1)
        case "my": return Color(red: 0.40, green: 0.90, blue: 0.70)
        default: return .white.opacity(0.6)
        }
    }

    private func gradeColor(_ grade: String) -> Color {
        switch grade {
        case "S": return Color(red: 0.96, green: 0.72, blue: 0)
        case "A": return .green
        case "B": return Color(red: 0.4, green: 0.75, blue: 1)
        case "C": return .orange
        default: return Color(red: 1, green: 0.45, blue: 0.40)
        }
    }
}

// MARK: - 小组件定义

struct DailyScoreWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "DailyScoreToday", provider: DSProvider()) { entry in
            DSWidgetView(entry: entry)
        }
        .configurationDisplayName("今日得分")
        .description("今天的得分和接下来的计划。")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular, .accessoryRectangular])
    }
}

@main
struct DailyScoreWidgetBundle: WidgetBundle {
    var body: some Widget {
        NowNextWidget()
        DailyScoreWidget()
        FocusLiveActivity()
    }
}

extension WidgetSnapshot {
    static var sample: WidgetSnapshot {
        let cal = Calendar.current
        let day = cal.startOfDay(for: .now)
        func at(_ h: Int, _ m: Int) -> Date { cal.date(bySettingHour: h, minute: m, second: 0, of: day)! }
        return WidgetSnapshot(
            day: day, total: 72, grade: "B", locked: true, doneCount: 4, scoredCount: 9,
            items: [
                .init(id: "1", title: "示例课程", kind: "classSession", start: at(13, 0), end: at(14, 30), done: true, skipped: false, track: nil),
                .init(id: "2", title: "考试A｜第 1 课练习", kind: "studyTask", start: at(14, 40), end: at(15, 5), done: false, skipped: false, track: "jt"),
                .init(id: "3", title: "考试B｜练习题", kind: "studyTask", start: at(15, 30), end: at(16, 30), done: false, skipped: false, track: "dk"),
                .init(id: "4", title: "健身", kind: "gym", start: at(16, 30), end: at(18, 0), done: false, skipped: false, track: nil)
            ],
            updatedAt: .now)
    }
}

#Preview(as: .systemMedium) {
    DailyScoreWidget()
} timeline: {
    DSEntry(date: .now, snapshot: .sample)
}

#Preview(as: .systemSmall) {
    DailyScoreWidget()
} timeline: {
    DSEntry(date: .now, snapshot: .sample)
}
