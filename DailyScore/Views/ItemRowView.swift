// DailyScore/Views/ItemRowView.swift
import SwiftUI

/// 时间轴上的一个项目：时间、标题、类型、地点、得分与操作。
struct ItemRowView: View {
    let item: PlannedItem
    let entry: ItemScore?
    let now: Date
    var calendar: Calendar = .current
    /// 归在自习时段下面时缩进。
    var indent: Bool = false
    /// 未来的天 / 过去的天不显示签到、计时、完成按钮。
    var allowsActions: Bool = true

    var onCheckIn: (PlannedItem) -> Void
    var onStartFocus: (PlannedItem) -> Void
    var onStopFocus: (PlannedItem) -> Void
    var onComplete: (PlannedItem) -> Void
    /// 点卡片空白处打开编辑；nil 表示不可编辑。
    var onOpenEditor: (() -> Void)?

    @State private var expanded = false
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        HStack(alignment: .top, spacing: 0) {
            bar
            VStack(alignment: .leading, spacing: 8) {
                VStack(alignment: .leading, spacing: 8) {
                    header
                    titleRow
                    meta
                }
                .contentShape(Rectangle())
                .onTapGesture { onOpenEditor?() }

                if item.kind == .studyTask {
                    focusProgress
                }
                if isDone {
                    completionRow
                } else if !isSkipped, allowsActions {
                    actions
                }
            }
            .padding(.leading, 10)
            .padding(.trailing, 12)
            .padding(.vertical, 12)
        }
        .background(
            // 阴影只画在背景形状上：加在整张卡片上会按文字、按钮的轮廓每帧重算，滚动时卡顿
            RoundedRectangle(cornerRadius: 16)
                .fill(isCurrent ? DSTheme.accent.opacity(0.08) : DSTheme.cardFill)
                .shadow(color: DSTheme.cardShadow(colorScheme), radius: 6, x: 0, y: 2)
        )
        .padding(.leading, indent ? 12 : 0)
        .opacity(item.status == .done ? 0.6 : (isSkipped ? 0.55 : 1))
        .contentShape(Rectangle())
        .accessibilityElement(children: .contain)
        .accessibilityLabel(accessibilityText)
    }

    // MARK: 左侧竖条

    @ViewBuilder
    private var bar: some View {
        if showsBar {
            RoundedRectangle(cornerRadius: 2)
                .fill(barColor)
                .frame(width: 4)
                .padding(.vertical, 10)
                .accessibilityHidden(true)
        }
    }

    private var showsBar: Bool {
        isCurrent || isOverdue || isSkipped || item.kind == .studyTask
    }

    private var barColor: Color {
        if isSkipped { return .gray }
        if isOverdue { return DSTheme.overdueColor(kind: item.kind, strongAlert: item.strongAlert) }
        if isCurrent { return DSTheme.accent }
        return DSTrack.color(item.track)
    }

    // MARK: 行内容

    private var header: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(DSFormat.range(start: item.start, end: item.end, calendar: calendar))
                .font(.system(.footnote, design: .rounded).monospacedDigit())
                .foregroundStyle(isOverdue ? AnyShapeStyle(overdueColor) : AnyShapeStyle(isDone ? .secondary : .primary))

            if isOverdue {
                tag("已过时", color: overdueColor)
            }
            if isSkipped {
                tag("已放弃", color: .secondary)
            }
            if DayLifecycle.isTutorial(item) {
                tag("导引 · 不计分", color: DSTheme.accent)
            }

            Spacer(minLength: 0)

            if item.isScored, item.included, let entry {
                Text("\(DSFormat.points(entry.earned)) / \(DSFormat.points(entry.maxPoints))")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var titleRow: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            if isDone {
                Image(systemName: "checkmark.circle.fill")
                    .font(.subheadline)
                    .foregroundStyle(.green)
                    .accessibilityHidden(true)
            }
            Button {
                withAnimation(.snappy(duration: 0.2)) { expanded.toggle() }
            } label: {
                Text(item.title)
                    .font(.body.weight(.medium))
                    .multilineTextAlignment(.leading)
                    .lineLimit(expanded ? nil : 2)
                    .strikethrough(isSkipped, color: .secondary)
                    .foregroundStyle(isSkipped || isDone ? Color.secondary : Color.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(.plain)
            .accessibilityHint(expanded ? "点按收起标题" : "点按展开完整标题")
        }
    }

    private var meta: some View {
        HStack(spacing: 6) {
            Label(kindTitle, systemImage: DSItemIcon.name(item.kind))
            if let placeText {
                Text("·")
                Label(placeText, systemImage: "mappin.and.ellipse")
            }
            if item.kind == .studyTask {
                Text("·")
                Circle()
                    .fill(DSTrack.color(item.track))
                    .frame(width: 6, height: 6)
                Text(DSTrack.title(item.track))
            }
            Spacer(minLength: 0)
        }
        .font(.caption)
        .foregroundStyle(.secondary)
        .lineLimit(1)
    }

    @ViewBuilder
    private var focusProgress: some View {
        let estimated = max(item.estMinutes ?? 30, 1)
        let seconds = focusedSeconds
        VStack(alignment: .leading, spacing: 4) {
            ProgressView(value: min(1, Double(seconds) / Double(estimated * 60)))
                .tint(DSTrack.color(item.track))
            Text(isFocusing
                 ? "计时中 · 已专注 \(DSFormat.minutes(seconds)) 分钟"
                 : "已专注 \(DSFormat.minutes(seconds)) / 预计 \(estimated) 分钟")
                .font(.caption2)
                .foregroundStyle(isFocusing ? AnyShapeStyle(DSTheme.accent) : AnyShapeStyle(.secondary))
                .monospacedDigit()
        }
    }

    private var completionRow: some View {
        HStack(spacing: 10) {
            if let completedAt = item.completedAt {
                Label("完成于 \(DSFormat.time(completedAt, calendar: calendar))", systemImage: "clock")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            locationResult
            Spacer(minLength: 0)
        }
    }

    @ViewBuilder
    private var locationResult: some View {
        switch item.locationMatch {
        case .inPlace:
            Label("在计划地点", systemImage: "checkmark.seal.fill")
                .font(.caption)
                .foregroundStyle(.green)
        case .outside:
            Label("不在计划地点", systemImage: "exclamationmark.triangle.fill")
                .font(.caption)
                .foregroundStyle(.orange)
        case .unknown:
            Label("定位失败", systemImage: "questionmark.circle")
                .font(.caption)
                .foregroundStyle(.secondary)
        case .notRequired, .none:
            EmptyView()
        }
    }

    private var actions: some View {
        HStack(spacing: DSTheme.Spacing.xs) {
            if item.isAttendance {
                Button {
                    onCheckIn(item)
                } label: {
                    Label("签到", systemImage: "checkmark.circle")
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .controlSize(.regular)
                .disabled(!canCheckIn)
            } else {
                if item.kind == .studyTask {
                    if isFocusing {
                        Button {
                            onStopFocus(item)
                        } label: {
                            Label("结束专注", systemImage: "stop.circle")
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .controlSize(.regular)
                    } else {
                        Button {
                            onStartFocus(item)
                        } label: {
                            Label("开始专注", systemImage: "play.circle")
                        }
                        .buttonStyle(.bordered)
                        .buttonBorderShape(.capsule)
                        .controlSize(.regular)
                    }
                }
                Button {
                    onComplete(item)
                } label: {
                    Label("完成", systemImage: "checkmark")
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .controlSize(.regular)
                .disabled(!canComplete)
            }
            Spacer(minLength: 0)
        }
    }

    private func tag(_ text: String, color: Color) -> some View {
        Text(text)
            .font(.caption2.weight(.semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(color.opacity(0.14), in: Capsule())
    }

    // MARK: 计算

    private var isDone: Bool { item.status == .done }
    private var isSkipped: Bool { item.status == .skipped }
    private var isFocusing: Bool { item.focusStartedAt != nil }

    private var isCurrent: Bool {
        guard let start = item.start, let end = item.end else { return false }
        return start <= now && now <= end && !isDone && !isSkipped
    }

    private var isOverdue: Bool {
        guard let end = item.end, !isDone, !isSkipped, item.kind != .notice else { return false }
        return now > end
    }

    private var overdueColor: Color {
        DSTheme.overdueColor(kind: item.kind, strongAlert: item.strongAlert)
    }

    private var placeText: String? {
        item.place == .any ? nil : item.place.title
    }

    private var kindTitle: String {
        switch item.kind {
        case .classSession: return "课程"
        case .exam: return "考试"
        case .gym: return "健身"
        case .studySlot: return "自习"
        case .studyTask: return "学习"
        case .wordsTask: return "英语单词"
        case .weekly: return "周常"
        case .notice: return "提示"
        }
    }

    private var focusedSeconds: Int {
        let running = item.focusStartedAt.map { max(0, Int(now.timeIntervalSince($0))) } ?? 0
        return item.focusSeconds + running
    }

    private var canCheckIn: Bool {
        guard let start = item.start else { return false }
        let earliest = start.addingTimeInterval(-15 * 60)
        guard now >= earliest else { return false }
        if let end = item.end { return now <= end }
        return true
    }

    private var canComplete: Bool {
        guard let start = item.start else { return true }
        return now >= start.addingTimeInterval(-15 * 60)
    }

    private var accessibilityText: String {
        var parts = [DSFormat.range(start: item.start, end: item.end, calendar: calendar), item.title, kindTitle]
        if isDone { parts.append("已完成") }
        if isSkipped { parts.append("已放弃") }
        if isOverdue { parts.append("已过时") }
        if item.isScored, item.included, let entry {
            parts.append("得分 \(DSFormat.points(entry.earned))，满分 \(DSFormat.points(entry.maxPoints))")
        }
        return parts.joined(separator: "，")
    }
}

// MARK: - 预览

#Preview("项目行") {
    ItemRowPreview()
}

#Preview("项目行 · 深色") {
    ItemRowPreview()
        .preferredColorScheme(.dark)
}

private struct ItemRowPreview: View {
    var body: some View {
        let calendar = PreviewData.calendar
        let source = PreviewData.day
        let items = DayLifecycle.orderedItems(source).filter { $0.kind != .notice }
        let entry = ItemScore(maxPoints: 18, earned: 12.5, completion: 0.8, timeFactor: 1, placeFactor: 1)
        VStack(spacing: 10) {
            ForEach(Array(items.prefix(6))) { item in
                ItemRowView(
                    item: item,
                    entry: item.isScored ? entry : nil,
                    now: Date.now,
                    calendar: calendar,
                    onCheckIn: { _ in },
                    onStartFocus: { _ in },
                    onStopFocus: { _ in },
                    onComplete: { _ in }
                )
            }
            Text("点标题展开；长按出现编辑菜单")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(DSTheme.Spacing.md)
        .background(DSTheme.pageFill)
    }
}
