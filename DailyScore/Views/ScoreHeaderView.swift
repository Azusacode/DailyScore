// DailyScore/Views/ScoreHeaderView.swift
import SwiftUI

/// 顶部得分卡：大圆环 + 分数、等级徽章、早间分与完成进度。
struct ScoreHeaderView: View {
    let score: DayScore
    let isPlanLocked: Bool
    var completedCount: Int = 0
    var totalCount: Int = 0
    var calendar: Calendar = .current

    @Environment(\.colorScheme) private var colorScheme
    @ScaledMetric(relativeTo: .largeTitle) private var scoreFontSize: CGFloat = 56

    var body: some View {
        HStack(alignment: .center, spacing: DSTheme.Spacing.md) {
            ring
            VStack(alignment: .leading, spacing: 5) {
                gradeBadge
                statLine("早间", score.morning, of: 10, tint: .secondary)
                statLine("作息", score.sleep, of: 10, tint: score.sleep < 5 ? .orange : .secondary)
                statLine("任务", score.taskPoints, of: 80, tint: .secondary)
            }
            Spacer(minLength: 0)
        }
        .padding(DSTheme.Spacing.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .dsCard(colorScheme)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilityText)
    }

    // MARK: 圆环

    private var ring: some View {
        ZStack {
            if score.grade == "S" {
                Circle()
                    .stroke(gradeColor.opacity(0.45), lineWidth: 8)
                    .blur(radius: 10)
                    .scaleEffect(1.04)
            }
            Circle()
                .stroke(Color.primary.opacity(0.08), lineWidth: 14)
            Circle()
                .trim(from: 0, to: progress)
                .stroke(
                    LinearGradient(
                        colors: [gradeColor, gradeColor.opacity(0.55)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    style: StrokeStyle(lineWidth: 14, lineCap: .round)
                )
                .rotationEffect(.degrees(-90))
            VStack(spacing: 0) {
                Text("\(score.total)")
                    .font(.system(size: scoreFontSize, weight: .bold, design: .rounded))
                    .monospacedDigit()
                    .foregroundStyle(gradeColor)
                    .contentTransition(.numericText())
                Text("/ 100")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(width: 136, height: 136)
        .animation(.spring(response: 0.55, dampingFraction: 0.75), value: score.total)
        .accessibilityHidden(true)
    }

    private var gradeBadge: some View {
        Text("\(score.grade) 级")
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(gradeColor)
            .padding(.horizontal, 10)
            .padding(.vertical, 3)
            .background(gradeColor.opacity(0.15), in: Capsule())
    }

    // MARK: 计算

    private var gradeColor: Color {
        DSTheme.gradeColor(score.grade)
    }

    private var progress: Double {
        min(max(Double(score.total) / 100, 0), 1)
    }

    private func statLine(_ title: String, _ value: Double, of max: Double, tint: Color) -> some View {
        HStack(spacing: 6) {
            Text(title)
                .foregroundStyle(.secondary)
            Text("\(DSFormat.points(value))/\(Int(max))")
                .monospacedDigit()
                .foregroundStyle(tint)
        }
        .font(.footnote)
    }

    private var accessibilityText: String {
        var text = "当前得分 \(score.total) 分，满分 100 分，等级 \(score.grade)"
        text += "，早间分 \(DSFormat.points(score.morning)) 分，作息分 \(DSFormat.points(score.sleep)) 分，任务分 \(DSFormat.points(score.taskPoints)) 分"
        if !isPlanLocked {
            text += "，今日计划还未确认"
        }
        if totalCount > 0 {
            text += "，已完成 \(completedCount) 项，共 \(totalCount) 项"
        }
        return text
    }
}

// MARK: - 预览

#Preview("得分卡") {
    ScoreHeaderPreview(isLocked: true)
}

#Preview("得分卡 · 深色") {
    ScoreHeaderPreview(isLocked: false)
        .preferredColorScheme(.dark)
}

private struct ScoreHeaderPreview: View {
    let isLocked: Bool

    var body: some View {
        let calendar = PreviewData.calendar
        let score = DayLifecycle.score(PreviewData.day, calendar: calendar).score
        VStack(spacing: DSTheme.Spacing.md) {
            ScoreHeaderView(
                score: score,
                isPlanLocked: isLocked,
                completedCount: 4,
                totalCount: 9,
                calendar: calendar
            )
            ScoreHeaderView(
                score: DayScore(morning: 0, taskPoints: 72.4, penalty: 0, total: 72, grade: "B", breakdown: []),
                isPlanLocked: false,
                completedCount: 0,
                totalCount: 6,
                calendar: calendar
            )
        }
        .padding(DSTheme.Spacing.md)
        .background(DSTheme.pageFill)
    }
}
