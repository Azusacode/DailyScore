// DailyScore/Views/SwipeActions.swift
// 和「邮件」一样的滑动操作：左滑删除，右滑编辑。
// 手感规则：
// - 手指没过卡片宽度的一半：有阻力（越拉越难拉），松手弹回到「露出按钮」或收起
// - 过了一半：卡片被「吸」向那一侧，按钮撑满，松手直接执行（删除 / 编辑），有震动提示
// - 甩一下也算：按松手时的速度预测落点，预测过了一半就执行
// - 手势被滚动视图中途抢走时也会复位，不会卡在半路
// 今天页用的是 ScrollView + LazyVStack（不是 List），系统的 swipeActions 用不了，所以自己做。
import SwiftUI

/// 滑动的纯计算（方便测试）
enum DSSwipeMath {
    /// 跟手位移：过半之前加阻力，过半之后直接贴到边上（被吸过去）
    static func displayed(translation x: CGFloat, width: CGFloat, reveal: CGFloat) -> CGFloat {
        let half = width / 2
        let sign: CGFloat = x < 0 ? -1 : 1
        let d = abs(x)
        if d >= half { return sign * width }                 // 吸附：卡片推到底
        if d <= reveal { return x }                          // 露出按钮之前完全跟手
        // 阻力：露出按钮以后，每多拉 1 点只走 0.45 点（越拉越沉）
        return sign * (reveal + (d - reveal) * 0.45)
    }

    /// 松手后去哪：执行 / 露出按钮 / 收起
    enum Outcome: Equatable { case commit, reveal, close }

    static func outcome(translation x: CGFloat, predicted: CGFloat, width: CGFloat, reveal: CGFloat) -> Outcome {
        let half = width / 2
        // 手指已过半，或按速度预测会甩过半（同方向）→ 执行
        if abs(x) >= half || (abs(predicted) >= half && predicted.sign == x.sign && abs(x) > 24) { return .commit }
        if abs(x) >= reveal * 0.6 { return .reveal }
        return .close
    }
}

struct DSSwipeActions: ViewModifier {
    var editTitle = "编辑"
    var deleteTitle = "删除"
    var onEdit: (() -> Void)?
    var onDelete: (() -> Void)?

    @State private var offset: CGFloat = 0
    @State private var restOffset: CGFloat = 0
    @State private var horizontal: Bool?
    @State private var width: CGFloat = 360
    @GestureState private var dragging = false

    private let revealWidth: CGFloat = 84

    func body(content: Content) -> some View {
        if onEdit == nil && onDelete == nil {
            content
        } else {
            content
                .offset(x: offset)
                .background(alignment: .leading) {
                    if offset > 0, onEdit != nil {
                        actionButton(editTitle, "pencil", .blue, width: offset, edge: .leading) { trigger(onEdit) }
                    }
                }
                .background(alignment: .trailing) {
                    if offset < 0, onDelete != nil {
                        actionButton(deleteTitle, "trash", .red, width: -offset, edge: .trailing) { trigger(onDelete) }
                    }
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = max($0, 200) }
                .simultaneousGesture(drag)
                .onChange(of: dragging) { _, isDragging in
                    guard !isDragging else { return }
                    // 手势被滚动视图抢走时没有 onEnded：等这一轮事件处理完，onEnded 没来过才兜底复位
                    DispatchQueue.main.async {
                        guard horizontal == true else { return }
                        horizontal = nil
                        withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                            if abs(offset) >= revealWidth * 0.6 && abs(offset) < width / 2 {
                                offset = offset < 0 ? -revealWidth : revealWidth
                                restOffset = offset
                            } else {
                                close()
                            }
                        }
                    }
                }
                .sensoryFeedback(.impact(weight: .medium), trigger: abs(offset) >= width / 2)
        }
    }

    private var drag: some Gesture {
        DragGesture(minimumDistance: 12)
            .updating($dragging) { _, state, _ in state = true }
            .onChanged { value in
                if horizontal == nil {
                    horizontal = abs(value.translation.width) > abs(value.translation.height) * 1.2
                }
                guard horizontal == true else { return }
                var x = restOffset + value.translation.width
                if onEdit == nil { x = min(x, 0) }
                if onDelete == nil { x = max(x, 0) }
                let target = DSSwipeMath.displayed(translation: x, width: width, reveal: revealWidth)
                // 跨过一半的那一下用弹簧动画「吸」过去，其余时间跟手
                if (abs(target) >= width) != (abs(offset) >= width) {
                    withAnimation(.spring(response: 0.25, dampingFraction: 0.8)) { offset = target }
                } else {
                    offset = target
                }
            }
            .onEnded { value in
                guard horizontal == true else { return }
                let raw = restOffset + value.translation.width
                let predicted = restOffset + value.predictedEndTranslation.width
                settle(translation: raw, predicted: predicted)
                horizontal = nil
            }
    }

    private func settle(translation raw: CGFloat, predicted: CGFloat) {
        var x = raw
        if onEdit == nil { x = min(x, 0) }
        if onDelete == nil { x = max(x, 0) }
        guard x != 0 else { close(); return }
        switch DSSwipeMath.outcome(translation: x, predicted: predicted, width: width, reveal: revealWidth) {
        case .commit:
            let action = x < 0 ? onDelete : onEdit
            if x < 0 {
                // 删除：卡片滑出屏幕再删
                withAnimation(.easeOut(duration: 0.18)) { offset = -width }
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                    action?()
                    offset = 0; restOffset = 0
                }
            } else {
                withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) { close() }
                action?()
            }
        case .reveal:
            withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                offset = x < 0 ? -revealWidth : revealWidth
                restOffset = offset
            }
        case .close:
            withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) { close() }
        }
    }

    private func close() {
        offset = 0
        restOffset = 0
    }

    private func trigger(_ action: (() -> Void)?) {
        withAnimation(.snappy) { close() }
        action?()
    }

    private func actionButton(_ title: String, _ icon: String, _ color: Color, width: CGFloat,
                              edge: HorizontalAlignment, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.title3)
                if width > 60 { Text(title).font(.caption.weight(.semibold)).lineLimit(1) }
            }
            .foregroundStyle(.white)
            .padding(.horizontal, width >= self.width ? 24 : 0)
            // 吸附到底时图标贴着手指那一侧，像邮件一样
            .frame(width: max(width - 6, 0), alignment: width >= self.width ? (edge == .trailing ? .leading : .trailing) : .center)
            .frame(maxHeight: .infinity)
            .background(color, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
    }
}

extension View {
    /// 邮件式滑动：左滑删除、右滑编辑。传 nil 表示这一项没有对应操作。
    func dsSwipeActions(deleteTitle: String = "删除", onEdit: (() -> Void)?, onDelete: (() -> Void)?) -> some View {
        modifier(DSSwipeActions(deleteTitle: deleteTitle, onEdit: onEdit, onDelete: onDelete))
    }
}
