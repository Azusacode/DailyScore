// DailyScoreWatch/TodayWatchView.swift
// 手表主界面：今日得分 → 现在 / 下一项 → 今天全部项目（签到 / 完成）。
import SwiftUI
import WatchKit

struct TodayWatchView: View {
    @Environment(WatchStore.self) private var store

    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { context in
            content(now: context.date)
        }
        .navigationTitle("今日")
        .onAppear { store.refresh() }
    }

    @ViewBuilder
    private func content(now: Date) -> some View {
        if let payload = store.payload {
            List {
                Section { ScoreHeader(payload: payload) }
                if !payload.isToday(now: now) {
                    Section {
                        Label("等待 iPhone 同步今天的计划", systemImage: "iphone.and.arrow.forward")
                            .font(.footnote)
                            .foregroundStyle(.orange)
                    }
                } else {
                    if !payload.locked {
                        Section {
                            Label("今日计划还没确认，请在 iPhone 上确认", systemImage: "exclamationmark.triangle.fill")
                                .font(.footnote)
                                .foregroundStyle(.yellow)
                        }
                    }
                    if let current = payload.current(now: now) {
                        Section("现在") { ItemRow(item: current, now: now, highlighted: true) }
                    }
                    if let next = payload.next(now: now) {
                        Section("下一项") { ItemRow(item: next, now: now, highlighted: false) }
                    }
                    Section("今天全部（\(payload.doneCount)/\(payload.scoredCount)）") {
                        ForEach(payload.items) { item in
                            ItemRow(item: item, now: now, highlighted: false)
                        }
                    }
                }
                if let error = store.lastError {
                    Section { Text(error).font(.footnote).foregroundStyle(.red) }
                }
            }
            .refreshable { store.refresh() }
        } else {
            ContentUnavailableView {
                Label("等待 iPhone", systemImage: "iphone")
            } description: {
                Text("在 iPhone 上打开一次 DailyScore，今天的计划会同步过来。")
            }
        }
    }
}

// MARK: - 得分

private struct ScoreHeader: View {
    let payload: WatchPayload

    var body: some View {
        HStack(spacing: 10) {
            ZStack {
                Circle().stroke(.quaternary, lineWidth: 6)
                Circle()
                    .trim(from: 0, to: CGFloat(payload.total) / 100)
                    .stroke(gradeColor, style: StrokeStyle(lineWidth: 6, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                Text("\(payload.total)")
                    .font(.system(.title3, design: .rounded, weight: .bold))
                    .monospacedDigit()
            }
            .frame(width: 52, height: 52)
            VStack(alignment: .leading, spacing: 2) {
                Text("\(payload.grade) 级")
                    .font(.headline)
                    .foregroundStyle(gradeColor)
                Text("早间 \(Int(payload.morning)) · 作息 \(Int(payload.sleep)) · 任务 \(Int(payload.tasks.rounded()))")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                Text("已完成 \(payload.doneCount)/\(payload.scoredCount)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var gradeColor: Color {
        switch payload.grade {
        case "S": return Color(red: 0.96, green: 0.72, blue: 0)
        case "A": return .green
        case "B": return .blue
        case "C": return .orange
        default: return .red
        }
    }
}

// MARK: - 项目

private struct ItemRow: View {
    @Environment(WatchStore.self) private var store
    let item: WatchPayload.Item
    let now: Date
    let highlighted: Bool

    var body: some View {
        NavigationLink {
            ItemDetail(item: item)
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Text(timeText)
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(highlighted ? Color.accentColor : .secondary)
                Text(item.title)
                    .font(.footnote.weight(.semibold))
                    .lineLimit(2)
                    .strikethrough(item.done)
                    .foregroundStyle(item.done || item.skipped ? .secondary : .primary)
                StatusLine(item: item, now: now, pending: store.pending.contains(item.id))
            }
            .padding(.vertical, 2)
        }
    }

    private var timeText: String {
        guard let start = item.start else { return "随时" }
        let f = start.formatted(date: .omitted, time: .shortened)
        guard let end = item.end else { return f }
        return f + "–" + end.formatted(date: .omitted, time: .shortened)
    }
}

private struct StatusLine: View {
    let item: WatchPayload.Item
    let now: Date
    let pending: Bool

    var body: some View {
        if pending {
            Label("已提交，等待 iPhone", systemImage: "clock.arrow.circlepath")
                .font(.caption2).foregroundStyle(.orange)
        } else {
            switch item.actionState(now: now) {
            case .done:
                Label(item.completedAt.map { "完成于 " + $0.formatted(date: .omitted, time: .shortened) } ?? "已完成",
                      systemImage: "checkmark.circle.fill")
                    .font(.caption2).foregroundStyle(.green)
            case .skipped:
                Label("已放弃", systemImage: "xmark.circle").font(.caption2).foregroundStyle(.secondary)
            case .closed:
                Label("签到已截止", systemImage: "clock.badge.xmark").font(.caption2).foregroundStyle(.secondary)
            case .notYet(let from):
                Text("\(from.formatted(date: .omitted, time: .shortened)) 起可\(item.actionTitle)")
                    .font(.caption2).foregroundStyle(.secondary)
            case .available:
                Label("可以\(item.actionTitle)", systemImage: "hand.tap").font(.caption2).foregroundStyle(Color.accentColor)
            }
        }
    }
}

// MARK: - 详情（大按钮）

private struct ItemDetail: View {
    @Environment(WatchStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    let item: WatchPayload.Item
    @State private var sending = false

    var body: some View {
        TimelineView(.periodic(from: .now, by: 15)) { context in
            let latest = store.payload?.items.first { $0.id == item.id } ?? item
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    Text(latest.title).font(.headline)
                    if let start = latest.start {
                        Text(start.formatted(date: .omitted, time: .shortened)
                             + (latest.end.map { "–" + $0.formatted(date: .omitted, time: .shortened) } ?? ""))
                            .font(.footnote.monospacedDigit())
                            .foregroundStyle(.secondary)
                    } else {
                        Text("随时完成（22:00 前满分）").font(.footnote).foregroundStyle(.secondary)
                    }
                    Text("权重 \(Int(latest.weight))").font(.caption2).foregroundStyle(.secondary)
                    StatusLine(item: latest, now: context.date, pending: store.pending.contains(latest.id))
                    if case .available = latest.actionState(now: context.date), !store.pending.contains(latest.id) {
                        Button {
                            sending = true
                            Task {
                                await store.complete(latest)
                                WKInterfaceDevice.current().play(.success)
                                sending = false
                                dismiss()
                            }
                        } label: {
                            if sending {
                                ProgressView()
                            } else {
                                Label(latest.actionTitle, systemImage: latest.attendance ? "checkmark.circle" : "checkmark")
                                    .frame(maxWidth: .infinity)
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(sending)
                        .padding(.top, 4)
                    }
                }
            }
        }
        .navigationTitle(latest(item).actionTitle)
    }

    private func latest(_ item: WatchPayload.Item) -> WatchPayload.Item {
        store.payload?.items.first { $0.id == item.id } ?? item
    }
}
