// DailyScore/Views/TutorialOverlay.swift
// 使用导引的遮罩、镂空高亮（脉冲圈）和气泡。位置全部来自 anchorPreference，不写死坐标。
import SwiftUI

/// 需要高亮的元素位置：由 TodayView 用 anchorPreference 收集。
struct DSTutorialAnchorKey: PreferenceKey {
    static let defaultValue: [String: Anchor<CGRect>] = [:]

    static func reduce(value: inout [String: Anchor<CGRect>], nextValue: () -> [String: Anchor<CGRect>]) {
        value.merge(nextValue()) { _, new in new }
    }
}

enum DSTutorialAnchorID {
    static let addButton = "tutorial.addButton"
    static let sparkleButton = "tutorial.sparkleButton"
    static let guideCard = "tutorial.guideCard"
    static let ieltsCard = "tutorial.ieltsCard"
}

struct TutorialOverlay: View {
    /// 当前页。前面 6 页由 DSTutorialCoach 的步骤映射而来。
    let page: DSTutorialPage
    let pageIndex: Int
    let totalPages: Int
    /// 当前步骤要高亮的区域（屏幕坐标，.global）。
    let highlight: CGRect?
    let onStart: () -> Void
    let onNext: () -> Void
    let onFinish: () -> Void
    let onSkip: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var pulse = false

    var body: some View {
        GeometryReader { geo in
            // 屏幕坐标 → 遮罩自己的坐标
            let origin = geo.frame(in: .global).origin
            let highlight = self.highlight?.offsetBy(dx: -origin.x, dy: -origin.y)
            ZStack(alignment: .topLeading) {
                dim(highlight, geo: geo)
                if let highlight {
                    pulseRing(highlight)
                }
                content(geo: geo)
            }
            .onAppear { pulse = true }
        }
        .ignoresSafeArea()
        // 跳过按钮放在不忽略安全区的一层，才不会被状态栏 / 灵动岛挡住；放左上角，避开右上角的 ＋
        .overlay(alignment: .topLeading) { skipButton }
        .animation(.easeInOut(duration: 0.25), value: page)
        .transition(.opacity)
    }

    // MARK: 页面内容

    @ViewBuilder
    private func content(geo: GeometryProxy) -> some View {
        switch page {
        case .welcome:
            centeredCard(
                title: "用 1 分钟学会添加和删除项目。",
                body: "先一起加一个「背单词」。",
                actionTitle: "开始",
                action: onStart,
                geo: geo
            )
        case .tapAdd:
            bubble(text: "点 ＋ 添加项目", actionTitle: nil, action: nil,
                   near: highlight, geo: geo)
        case .editForm:
            EmptyView()
        case .card:
            bubble(
                text: "这是你的项目卡片。做完后点「完成」打卡（这次先不用点）；点卡片可以修改内容。向右滑可以编辑。",
                actionTitle: "下一步",
                action: onNext,
                near: highlight,
                geo: geo
            )
        case .delete:
            bubble(
                text: "把这张卡片向左滑：滑过一半会被吸过去，松手就删除；没过一半会弹回来。",
                actionTitle: nil,
                action: nil,
                near: highlight,
                geo: geo
            )
        case .rules:
            centeredCard(
                title: "记住：早上确认计划（锁定）之前，项目可以随便删；",
                body: "锁定后正式项目不能删，只能「放弃」，这一项计 0 分。",
                actionTitle: advanceTitle,
                action: advanceAction,
                geo: geo
            )
        case .calendar:
            bubble(
                text: "左上角的日历可以看周视图和月视图：绿色假日、蓝色有课、红色考试、橙色打工。",
                actionTitle: advanceTitle,
                action: advanceAction,
                near: highlight,
                geo: geo
            )
        case .sparkle:
            bubble(
                text: "点 ✨ 用一句话安排、删除或调整计划（需要先在 设置 → AI 填 DeepSeek Key）。",
                actionTitle: advanceTitle,
                action: advanceAction,
                near: highlight,
                geo: geo
            )
        case .ielts:
            bubble(
                text: "这里显示英语单词进度，可以在设置里改今天是第几天。",
                actionTitle: advanceTitle,
                action: advanceAction,
                near: highlight,
                geo: geo
            )
        }
    }

    private var isLastPage: Bool {
        pageIndex + 1 >= totalPages
    }

    private var advanceTitle: String {
        isLastPage ? "完成" : "下一步"
    }

    private var advanceAction: () -> Void {
        isLastPage ? onFinish : onNext
    }

    // MARK: 遮罩

    @ViewBuilder
    private func dim(_ highlight: CGRect?, geo: GeometryProxy) -> some View {
        if let highlight {
            let hole = highlight.insetBy(dx: -10, dy: -10)
            ZStack(alignment: .topLeading) {
                Rectangle().fill(dimColor).frame(width: geo.size.width, height: max(hole.minY, 0))
                    .offset(y: -geo.safeAreaInsets.top)
                Rectangle().fill(dimColor)
                    .frame(width: geo.size.width, height: max(geo.size.height - hole.maxY, 0))
                    .offset(y: hole.maxY)
                Rectangle().fill(dimColor)
                    .frame(width: max(hole.minX, 0), height: hole.height)
                    .offset(y: hole.minY)
                Rectangle().fill(dimColor)
                    .frame(width: max(geo.size.width - hole.maxX, 0), height: hole.height)
                    .offset(x: hole.maxX, y: hole.minY)
            }
            .allowsHitTesting(true)
        } else {
            Rectangle().fill(dimColor)
        }
    }

    private var dimColor: Color {
        colorScheme == .dark ? Color.black.opacity(0.62) : Color.black.opacity(0.5)
    }

    // MARK: 高亮脉冲

    private func pulseRing(_ rect: CGRect) -> some View {
        RoundedRectangle(cornerRadius: 20)
            .strokeBorder(DSTheme.accent, lineWidth: 3)
            .frame(width: rect.width + 20, height: rect.height + 20)
            .scaleEffect(pulse ? 1.06 : 0.98)
            .opacity(pulse ? 0.9 : 0.55)
            .offset(x: rect.midX - (rect.width + 20) / 2, y: rect.midY - (rect.height + 20) / 2)
            .animation(.easeInOut(duration: 1.0).repeatForever(autoreverses: true), value: pulse)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }

    // MARK: 气泡 / 卡片

    private func bubble(
        text: String,
        actionTitle: String?,
        action: (() -> Void)?,
        near rect: CGRect?,
        geo: GeometryProxy
    ) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            progressDots
            Text(text)
                .font(.callout)
                .fixedSize(horizontal: false, vertical: true)
            if let actionTitle, let action {
                Button(actionTitle, action: action)
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)
                    .controlSize(.regular)
                    .accessibilityLabel(actionTitle)
            }
        }
        .padding(16)
        .frame(width: min(300, geo.size.width - 48), alignment: .leading)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 18))
        .overlay(
            RoundedRectangle(cornerRadius: 18)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
        )
        .shadow(color: .black.opacity(0.18), radius: 16, y: 6)
        .position(bubbleCenter(rect: rect, geo: geo))
    }

    private func bubbleCenter(rect: CGRect?, geo: GeometryProxy) -> CGPoint {
        let width = min(300, geo.size.width - 48)
        let halfWidth = width / 2
        let x = min(max((rect?.midX ?? geo.size.width / 2), halfWidth + 16), geo.size.width - halfWidth - 16)
        guard let rect else { return CGPoint(x: geo.size.width / 2, y: geo.size.height / 2) }
        // 高亮在屏幕下半部分就放上方，避免被底部标签栏挡住；否则放下方
        let y = rect.midY > geo.size.height / 2 ? rect.minY - 110 : rect.maxY + 110
        return CGPoint(x: x, y: min(max(y, 120), geo.size.height - 160))
    }

    private func centeredCard(
        title: String,
        body: String,
        actionTitle: String,
        action: @escaping () -> Void,
        geo: GeometryProxy
    ) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            progressDots
            Text(title)
                .font(.headline)
            Text(body)
                .font(.callout)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            Button(actionTitle, action: action)
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .frame(maxWidth: .infinity, alignment: .trailing)
        }
        .padding(20)
        .frame(width: min(340, geo.size.width - 48), alignment: .leading)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 22))
        .shadow(color: .black.opacity(0.2), radius: 20, y: 8)
        .position(x: geo.size.width / 2, y: geo.size.height / 2)
        .accessibilityElement(children: .contain)
    }

    // MARK: 进度点

    /// 点数随页面总数变化（公开版少一页英语单词）。
    private var progressDots: some View {
        HStack(spacing: 5) {
            ForEach(0..<max(totalPages, 1), id: \.self) { index in
                Circle()
                    .fill(index == pageIndex ? DSTheme.accent : Color.primary.opacity(0.22))
                    .frame(width: index == pageIndex ? 7 : 5,
                           height: index == pageIndex ? 7 : 5)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("第 \(pageIndex + 1) 步，共 \(totalPages) 步")
    }

    // MARK: 跳过

    private var skipButton: some View {
        HStack {
            Button("跳过导引", action: onSkip)
                .font(.footnote.weight(.medium))
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .tint(.secondary)
                .accessibilityLabel("跳过使用导引")
        }
        .padding(.horizontal, 20)
        .padding(.top, 8)
    }
}

// MARK: - 预览

#Preview("导引遮罩 · 高亮＋") {
    TutorialPreview(page: .tapAdd)
}

#Preview("导引 · 左滑删除 · 深色") {
    TutorialPreview(page: .delete)
        .preferredColorScheme(.dark)
}

private struct TutorialPreview: View {
    let page: DSTutorialPage

    var body: some View {
        let pages = DSTutorialPages.pages(hasIelts: true)
        let index = pages.firstIndex(of: page) ?? 0
        ZStack {
            DSTheme.pageFill
            Text("今日页内容")
                .foregroundStyle(.secondary)
        }
        .overlay {
            TutorialOverlay(
                page: page,
                pageIndex: index,
                totalPages: pages.count,
                highlight: CGRect(x: 300, y: 60, width: 44, height: 44),
                onStart: {},
                onNext: {},
                onFinish: {},
                onSkip: {}
            )
        }
    }
}
