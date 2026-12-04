// DailyScore/Views/SwipeActions.swift
// 和「邮件」一样的滑动操作：左滑露出「删除」，右滑露出「编辑」；滑过一大半直接执行。
// 今天页用的是 ScrollView + LazyVStack（不是 List），系统的 swipeActions 用不了，所以自己做。
// 只在横向拖动明显多于纵向时接管手势，不影响上下滚动。
import SwiftUI

struct DSSwipeActions: ViewModifier {
    var editTitle = "编辑"
    var deleteTitle = "删除"
    var onEdit: (() -> Void)?
    var onDelete: (() -> Void)?

    @State private var offset: CGFloat = 0
    @State private var restOffset: CGFloat = 0
    @State private var horizontal: Bool?
    @State private var width: CGFloat = 320

    private let revealWidth: CGFloat = 84
    private var fullSwipe: CGFloat { max(width * 0.55, 180) }

    func body(content: Content) -> some View {
        if onEdit == nil && onDelete == nil {
            content
        } else {
            content
                .offset(x: offset)
                .background(alignment: .leading) {
                    if offset > 0, onEdit != nil {
                        actionButton(editTitle, "pencil", .blue, width: offset) { trigger(onEdit) }
                    }
                }
                .background(alignment: .trailing) {
                    if offset < 0, onDelete != nil {
                        actionButton(deleteTitle, "trash", .red, width: -offset) { trigger(onDelete) }
                    }
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
                .simultaneousGesture(drag)
                .sensoryFeedback(.impact(weight: .medium), trigger: abs(offset) >= fullSwipe)
        }
    }

    private var drag: some Gesture {
        DragGesture(minimumDistance: 16)
            .onChanged { value in
                if horizontal == nil {
                    horizontal = abs(value.translation.width) > abs(value.translation.height) * 1.4
                }
                guard horizontal == true else { return }
                var x = restOffset + value.translation.width
                if onEdit == nil { x = min(x, 0) }
                if onDelete == nil { x = max(x, 0) }
                offset = x
            }
            .onEnded { value in
                defer { horizontal = nil }
                guard horizontal == true else { return }
                let x = offset
                withAnimation(.snappy) {
                    if x >= fullSwipe, onEdit != nil {
                        close(); onEdit?()
                    } else if x <= -fullSwipe, onDelete != nil {
                        close(); onDelete?()
                    } else if x > revealWidth * 0.6 {
                        offset = revealWidth; restOffset = revealWidth
                    } else if x < -revealWidth * 0.6 {
                        offset = -revealWidth; restOffset = -revealWidth
                    } else {
                        close()
                    }
                }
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
                              action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.title3)
                if width > 60 { Text(title).font(.caption.weight(.semibold)).lineLimit(1) }
            }
            .foregroundStyle(.white)
            .frame(width: max(width - 6, 0))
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
