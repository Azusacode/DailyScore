// DailyScore/Views/FocusTimerView.swift
import SwiftUI

/// 专注计时全屏页：按 focusStartedAt 每秒重算，不用 Timer。
struct FocusTimerView: View {
    let item: PlannedItem
    var onStop: () -> Void
    var calendar: Calendar = .current

    @Environment(\.dismiss) private var dismiss
    @ScaledMetric(relativeTo: .title) private var timerFontSize: CGFloat = 34

    private var estimatedSeconds: Int { max(item.estMinutes ?? 30, 1) * 60 }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            let elapsed = elapsedSeconds(at: context.date)
            VStack(spacing: 28) {
                VStack(spacing: 6) {
                    Text(item.title)
                        .font(.title2.weight(.bold))
                        .multilineTextAlignment(.center)
                    Text(DSTrack.title(item.track))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

                ring(elapsed: elapsed)

                VStack(spacing: 4) {
                    Text("已专注 \(DSFormat.duration(elapsed))")
                        .font(.headline.monospacedDigit())
                    Text("预计 \(estimatedSeconds / 60) 分钟")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }

                if elapsed >= estimatedSeconds {
                    Label("已达成预计时长", systemImage: "checkmark.circle.fill")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.green)
                }

                Button {
                    Task { await DSFocusActivity.end(item: item) }
                    onStop()
                    dismiss()
                } label: {
                    Text("结束专注")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)

                Spacer(minLength: 0)
            }
            .padding(28)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemBackground))
        .overlay(alignment: .topTrailing) {
            Button {
                dismiss()
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.title2)
                    .symbolRenderingMode(.hierarchical)
                    .foregroundStyle(.secondary)
            }
            .padding(20)
            .accessibilityLabel("收起计时页，计时继续")
        }
        .accessibilityElement(children: .contain)
    }

    private func ring(elapsed: Int) -> some View {
        let progress = min(Double(elapsed) / Double(estimatedSeconds), 1)
        return ZStack {
            Circle()
                .stroke(Color(.systemGray5), lineWidth: 14)
            Circle()
                .trim(from: 0, to: progress)
                .stroke(
                    DSTrack.color(item.track),
                    style: StrokeStyle(lineWidth: 14, lineCap: .round)
                )
                .rotationEffect(.degrees(-90))
                .animation(.linear(duration: 0.25), value: progress)
            VStack(spacing: 2) {
                Text(DSFormat.duration(elapsed))
                    .font(.system(size: timerFontSize, weight: .semibold, design: .rounded))
                    .monospacedDigit()
                Text("\(Int((progress * 100).rounded()))%")
                    .font(.footnote.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
        .frame(width: 240, height: 240)
        .accessibilityHidden(true)
    }

    private func elapsedSeconds(at date: Date) -> Int {
        guard let startedAt = item.focusStartedAt else { return item.focusSeconds }
        return item.focusSeconds + max(0, Int(date.timeIntervalSince(startedAt)))
    }
}

// MARK: - 预览

#Preview("专注计时") {
    FocusTimerPreview()
}

#Preview("专注计时 · 深色") {
    FocusTimerPreview()
        .preferredColorScheme(.dark)
}

private struct FocusTimerPreview: View {
    var body: some View {
        let items = DayLifecycle.orderedItems(PreviewData.day)
        if let item = items.first(where: { $0.kind == .studyTask }) ?? items.first {
            FocusTimerView(item: item, onStop: {}, calendar: PreviewData.calendar)
        } else {
            Text("没有示例项目")
        }
    }
}
