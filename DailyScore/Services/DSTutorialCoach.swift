// DailyScore/Services/DSTutorialCoach.swift
// 使用导引的状态机：欢迎 → 点＋ → 填写 → 认识卡片 → 删除 → 规则。
// 通过 .environment 注入；App 入口负责创建、启动清理和挂载。
import Foundation
import Observation

@Observable
@MainActor
final class DSTutorialCoach {
    enum Step: Int, CaseIterable {
        case welcome
        case tapAdd
        case editForm
        case card
        case delete
        case rules
    }

    private(set) var step: Step = .welcome
    private(set) var isActive = false

    /// 清理导引项目的回调（App 入口用 ModelContext 实现；测试里换成计数器）。
    var onCleanup: (() -> Int)?

    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var isDone: Bool {
        defaults.bool(forKey: DSTutorial.doneKey)
    }

    var totalPages: Int { Step.allCases.count }

    var pageIndex: Int { step.rawValue }

    // MARK: 生命周期

    /// 首次启动 / 旧用户升级后：完成过就不再出现。
    @discardableResult
    func startIfNeeded() -> Bool {
        guard !isDone, !isActive else { return false }
        isActive = true
        step = .welcome
        return true
    }

    /// 设置页「重新查看」：清掉完成标记，从第 1 步开始。
    func restart() {
        defaults.set(false, forKey: DSTutorial.doneKey)
        isActive = true
        step = .welcome
    }

    /// App 启动时调用：导引没在进行就清掉上次闪退/跳过留下的导引项目。
    func cleanupOnLaunch() {
        guard !isActive else { return }
        _ = onCleanup?()
    }

    // MARK: 步骤

    /// 第 1 步「开始」。
    func welcomeAcknowledged() {
        guard isActive, step == .welcome else { return }
        step = .tapAdd
    }

    /// 第 2 步：用户点了右上角 ＋。
    func tapAddButton() {
        guard isActive, step == .tapAdd else { return }
        step = .editForm
    }

    /// 第 3 步：保存成功。
    func formSaved() {
        guard isActive, step == .editForm else { return }
        step = .card
    }

    /// 第 3 步：用户点了取消，回到第 2 步继续。
    func formCancelled() {
        guard isActive, step == .editForm else { return }
        step = .tapAdd
    }

    /// 第 4 步：看完卡片说明，进入删除教学。
    func cardAcknowledged() {
        guard isActive, step == .card else { return }
        step = .delete
    }

    /// 第 5 步：用户真的把导引项目删掉了。
    func didDeleteGuideItem() {
        guard isActive, step == .delete else { return }
        step = .rules
    }

    /// 第 6 步：完成，写入 tutorialDone。
    func finish() {
        defaults.set(true, forKey: DSTutorial.doneKey)
        isActive = false
    }

    /// 右上角「跳过导引」：清理并标记完成。
    func skip() {
        _ = onCleanup?()
        defaults.set(true, forKey: DSTutorial.doneKey)
        isActive = false
    }
}
