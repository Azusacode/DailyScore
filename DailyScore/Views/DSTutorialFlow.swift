// DailyScore/Views/DSTutorialFlow.swift
// 使用导引的页面顺序。DSTutorialCoach（Services）保持原来 6 步的状态机不动，
// 「评分规则」之后的说明页由这里管理：
// 欢迎 → 点＋ → 填表 → 认识卡片 → 左滑删除 → 评分规则 → 日历 → ✨ →（有英语计划时）英语单词。
// 进度点数按页面总数计算，公开版（DSIeltsWords.hasPlan == false）少一页。
import Foundation
import Observation

/// 导引实际展示的一页。前 6 页与 `DSTutorialCoach.Step` 一一对应。
enum DSTutorialPage: Int, CaseIterable, Sendable {
    case welcome
    case tapAdd
    case editForm
    case card
    case delete
    case rules
    case calendar
    case sparkle
    case ielts
}

enum DSTutorialPages {
    /// 和 DSTutorialCoach.Step 对应的前 6 页。
    static let core: [DSTutorialPage] = [.welcome, .tapAdd, .editForm, .card, .delete, .rules]

    /// 评分规则之后的说明页。
    static func extras(hasIelts: Bool) -> [DSTutorialPage] {
        hasIelts ? [.calendar, .sparkle, .ielts] : [.calendar, .sparkle]
    }

    static func pages(hasIelts: Bool) -> [DSTutorialPage] {
        core + extras(hasIelts: hasIelts)
    }
}

/// 评分规则之后的翻页状态。前面的 6 步仍由 `DSTutorialCoach` 驱动。
@Observable
@MainActor
final class DSTutorialGuide {
    private(set) var extraIndex = 0

    func pages(hasIelts: Bool) -> [DSTutorialPage] {
        DSTutorialPages.pages(hasIelts: hasIelts)
    }

    func extras(hasIelts: Bool) -> [DSTutorialPage] {
        DSTutorialPages.extras(hasIelts: hasIelts)
    }

    func totalPages(hasIelts: Bool) -> Int {
        DSTutorialPages.pages(hasIelts: hasIelts).count
    }

    /// 当前步骤对应哪一页。`.rules` 先显示评分规则，再由 extraIndex 往后翻。
    func page(for step: DSTutorialCoach.Step, hasIelts: Bool) -> DSTutorialPage {
        switch step {
        case .welcome: return .welcome
        case .tapAdd: return .tapAdd
        case .editForm: return .editForm
        case .card: return .card
        case .delete: return .delete
        case .rules:
            guard extraIndex > 0 else { return .rules }
            let extras = extras(hasIelts: hasIelts)
            guard !extras.isEmpty else { return .rules }
            return extras[min(extraIndex - 1, extras.count - 1)]
        }
    }

    func pageIndex(of page: DSTutorialPage, hasIelts: Bool) -> Int {
        pages(hasIelts: hasIelts).firstIndex(of: page) ?? 0
    }

    /// 在评分规则之后的页面里前进一页。已经是最后一页时返回 false（调用方收尾）。
    @discardableResult
    func advanceFromRules(hasIelts: Bool) -> Bool {
        let extras = extras(hasIelts: hasIelts)
        guard extraIndex < extras.count else { return false }
        extraIndex += 1
        return true
    }

    /// 重新开始导引时回到评分规则这一页。
    func reset() {
        extraIndex = 0
    }
}
