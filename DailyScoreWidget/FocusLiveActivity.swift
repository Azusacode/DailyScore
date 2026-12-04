// DailyScoreWidget/FocusLiveActivity.swift
// 专注计时的实时活动：锁屏卡片 + 灵动岛。倒计时由系统按 targetEnd 自动走动。
@preconcurrency import ActivityKit
import SwiftUI
import WidgetKit

struct FocusLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: DSFocusAttributes.self) { context in
            FocusLockScreenView(context: context)
                .activityBackgroundTint(Color.black.opacity(0.55))
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            let range = context.state.startedAt...context.state.targetEnd
            let color = focusColor(context.attributes.track)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    HStack(spacing: 8) {
                        Circle()
                            .fill(color)
                            .frame(width: 10, height: 10)
                        Text(context.attributes.title)
                            .font(.caption.weight(.semibold))
                            .lineLimit(2)
                            .frame(maxWidth: 150, alignment: .leading)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    Text(timerInterval: range, countsDown: true)
                        .font(.title3.monospacedDigit().weight(.semibold))
                        .frame(maxWidth: 78, alignment: .trailing)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    ProgressView(timerInterval: range, countsDown: false)
                        .tint(color)
                }
            } compactLeading: {
                Circle()
                    .fill(color)
                    .frame(width: 10, height: 10)
            } compactTrailing: {
                Text(timerInterval: range, countsDown: true)
                    .monospacedDigit()
                    .font(.caption)
                    .frame(maxWidth: 48)
            } minimal: {
                Circle()
                    .fill(color)
                    .frame(width: 10, height: 10)
            }
            .keylineTint(color)
        }
    }
}

private struct FocusLockScreenView: View {
    let context: ActivityViewContext<DSFocusAttributes>

    private var range: ClosedRange<Date> {
        context.state.startedAt...context.state.targetEnd
    }

    private var color: Color {
        focusColor(context.attributes.track)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("专注中")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.7))
                    Text(context.attributes.title)
                        .font(.headline)
                        .lineLimit(2)
                }
                Spacer(minLength: 0)
                Text(timerInterval: range, countsDown: true)
                    .font(.system(.title, design: .rounded).weight(.semibold))
                    .monospacedDigit()
                    .frame(maxWidth: 110, alignment: .trailing)
            }

            ProgressView(timerInterval: range, countsDown: false)
                .tint(color)
        }
        .padding(16)
        .foregroundStyle(.white)
    }
}

/// 与 NowNextWidget 里的 color(_:) 保持一致。
private func focusColor(_ track: String?) -> Color {
    switch track {
    case "jt": return Color(red: 1, green: 0.45, blue: 0.40)
    case "dk": return Color(red: 1, green: 0.76, blue: 0.20)
    case "ip", "iw": return Color(red: 0.40, green: 0.78, blue: 1)
    case "my": return Color(red: 0.40, green: 0.90, blue: 0.70)
    default: return Color(red: 1, green: 0.84, blue: 0.40)
    }
}
