// DailyScoreWidget/NowNextWidget.swift
// 2×2 小组件：「现在」在做什么（进度条 + 剩余时间）+「下一项」。倒计时和进度条由系统自动走动。
import WidgetKit
import SwiftUI

/// 从快照里挑出某一时刻的「现在」和「下一项」。
struct DSNowNext {
    var now: WidgetSnapshot.Item?
    var next: WidgetSnapshot.Item?
    var anytimeLeft: Int          // 还没完成的「随时」项目数

    init(_ s: WidgetSnapshot, at date: Date) {
        let timed = s.items.filter { $0.start != nil && $0.end != nil }
        // 正在进行：自习时段里同时有具体学习任务时，优先显示具体任务
        let running = timed.filter { $0.start! <= date && date < $0.end! && !$0.skipped }
        now = running.first { $0.kind != "studySlot" && !$0.done }
            ?? running.first { !$0.done }
            ?? running.first { $0.kind != "studySlot" }
            ?? running.first
        let later = timed.filter { $0.start! > date && !$0.done && !$0.skipped }
            .sorted { ($0.start!, $0.kind == "studySlot" ? 1 : 0) < ($1.start!, $1.kind == "studySlot" ? 1 : 0) }
        next = later.first
        anytimeLeft = s.items.filter { $0.start == nil && !$0.done && !$0.skipped }.count
    }
}

struct NowNextView: View {
    let entry: DSEntry

    var body: some View {
        Group {
            if let s = entry.snapshot, Calendar.current.isDate(s.day, inSameDayAs: entry.date) {
                content(s, DSNowNext(s, at: entry.date))
            } else {
                VStack(spacing: 6) {
                    Image(systemName: "sunrise.fill").font(.title2)
                    Text("打开 DailyScore\n生成今天的计划").font(.caption).multilineTextAlignment(.center)
                }
                .foregroundStyle(.white)
            }
        }
        .containerBackground(for: .widget) {
            LinearGradient(colors: [Color(red: 0.17, green: 0.21, blue: 0.55), Color(red: 0.07, green: 0.08, blue: 0.24)],
                           startPoint: .top, endPoint: .bottom)
        }
    }

    private func content(_ s: WidgetSnapshot, _ nn: DSNowNext) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            // —— 现在 ——
            HStack(spacing: 4) {
                Text("现在").font(.caption2.weight(.heavy)).foregroundStyle(.yellow)
                Spacer(minLength: 0)
                if !s.locked {
                    Image(systemName: "exclamationmark.circle.fill").font(.caption2).foregroundStyle(.yellow)
                }
                Text("\(s.total)分").font(.caption2.weight(.semibold).monospacedDigit()).foregroundStyle(.white.opacity(0.7))
            }
            if let now = nn.now, let start = now.start, let end = now.end {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    if now.done { Image(systemName: "checkmark.circle.fill").foregroundStyle(.green) }
                    Text(shortTitle(now.title))
                        .font(.subheadline.weight(.bold))
                        .lineLimit(2)
                        .minimumScaleFactor(0.85)
                }
                .padding(.top, 2)
                ProgressView(timerInterval: start...end, countsDown: false) { EmptyView() } currentValueLabel: { EmptyView() }
                    .tint(color(now))
                    .padding(.top, 4)
                HStack(spacing: 2) {
                    Text("还剩")
                    Text(timerInterval: entry.date...end, countsDown: true)
                        .monospacedDigit()
                        .frame(maxWidth: 52, alignment: .leading)
                }
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.white.opacity(0.85))
                .padding(.top, 2)
            } else if let next = nn.next, let start = next.start {
                Text("空闲").font(.subheadline.weight(.bold)).padding(.top, 2)
                HStack(spacing: 2) {
                    Text("距下一项")
                    Text(start, style: .timer).monospacedDigit().frame(maxWidth: 56, alignment: .leading)
                }
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.white.opacity(0.85))
                .padding(.top, 2)
            } else {
                Text(nn.anytimeLeft > 0 ? "还有 \(nn.anytimeLeft) 项随时任务" : "今天都结束了 🎉")
                    .font(.subheadline.weight(.bold))
                    .padding(.top, 2)
            }

            Spacer(minLength: 4)
            Rectangle().fill(.white.opacity(0.18)).frame(height: 1)
            Spacer(minLength: 4)

            // —— 下一项 ——
            if let next = nn.next, let start = next.start, nn.now != nil {
                HStack(spacing: 4) {
                    Text("下一项").font(.caption2.weight(.heavy)).foregroundStyle(.white.opacity(0.6))
                    Text(start, format: .dateTime.hour().minute())
                        .font(.caption2.weight(.bold).monospacedDigit())
                        .foregroundStyle(color(next))
                }
                Text(shortTitle(next.title))
                    .font(.caption.weight(.medium))
                    .lineLimit(2)
                    .padding(.top, 1)
            } else if let next = nn.next, nn.now == nil {
                // 空闲时上半部分已显示倒计时，这里显示下一项内容
                HStack(spacing: 4) {
                    Text("下一项").font(.caption2.weight(.heavy)).foregroundStyle(.white.opacity(0.6))
                    if let start = next.start {
                        Text(start, format: .dateTime.hour().minute())
                            .font(.caption2.weight(.bold).monospacedDigit())
                            .foregroundStyle(color(next))
                    }
                }
                Text(shortTitle(next.title)).font(.caption.weight(.medium)).lineLimit(2).padding(.top, 1)
            } else {
                Text("之后没有安排").font(.caption2).foregroundStyle(.white.opacity(0.6))
            }
        }
        .foregroundStyle(.white)
    }

    /// 网页任务标题常带「考试A｜」等前缀和很长的说明，小组件里只留关键部分
    private func shortTitle(_ title: String) -> String {
        let trimmed = title.replacingOccurrences(of: "\n", with: " ")
        if let range = trimmed.range(of: "：") ?? trimmed.range(of: ":"),
           trimmed.distance(from: trimmed.startIndex, to: range.lowerBound) <= 24 {
            return String(trimmed[..<range.lowerBound])
        }
        return trimmed
    }

    private func color(_ item: WidgetSnapshot.Item) -> Color {
        switch item.track {
        case "jt": return Color(red: 1, green: 0.45, blue: 0.40)
        case "dk": return Color(red: 1, green: 0.76, blue: 0.20)
        case "ip", "iw": return Color(red: 0.40, green: 0.78, blue: 1)
        case "my": return Color(red: 0.40, green: 0.90, blue: 0.70)
        default:
            switch item.kind {
            case "gym": return Color(red: 0.75, green: 0.55, blue: 1)
            case "exam": return Color(red: 1, green: 0.35, blue: 0.35)
            default: return Color(red: 1, green: 0.84, blue: 0.40)
            }
        }
    }
}

struct NowNextWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "DailyScoreNowNext", provider: DSProvider()) { entry in
            NowNextView(entry: entry)
        }
        .configurationDisplayName("现在 / 下一项")
        .description("正在进行的任务、剩余时间和下一项任务。")
        .supportedFamilies([.systemSmall])
    }
}

#Preview(as: .systemSmall) {
    NowNextWidget()
} timeline: {
    let s = WidgetSnapshot.sample
    DSEntry(date: Calendar.current.date(bySettingHour: 14, minute: 50, second: 0, of: s.day)!, snapshot: s)
    DSEntry(date: Calendar.current.date(bySettingHour: 15, minute: 10, second: 0, of: s.day)!, snapshot: s)
}
