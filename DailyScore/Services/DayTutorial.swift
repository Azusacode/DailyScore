// DailyScore/Services/DayTutorial.swift
// 使用导引的数据部分：导引里用户亲手添加的「背单词」项目，最后再教用户删掉它。
// 导引项目 itemId 以 "guide:" 开头、权重固定为 0：不计分、不进分母、不提醒，锁定后也能删除。
// 导引中途退出（跳过、崩溃）时由 removeTutorialItems 清理，保证不会留在计划里。
import Foundation
import SwiftData

enum DSTutorial {
    /// 导引是否已完成（个人版与公开版都只自动出现一次；设置里可以重新查看）
    static let doneKey = "ds.tutorialDone"
    /// 导引里预填的项目
    static let suggestedDraft = DSItemDraft(title: "背单词", kind: .wordsTask, weight: 1)
}

@MainActor
extension DayLifecycle {
    static let tutorialPrefix = "guide:"   // 不能用 t:（排程的学习任务已占用）

    static func isTutorial(_ item: PlannedItem) -> Bool { item.itemId.hasPrefix(tutorialPrefix) }

    /// 导引第 2 步：按用户在编辑页填好的草稿添加导引项目（类型限制与自建项目相同，权重强制为 0）。
    @discardableResult
    static func addTutorialItem(_ draft: DSItemDraft, to record: DayRecord, context: ModelContext,
                                calendar: Calendar) throws -> PlannedItem {
        let draft = try validated(draft, calendar: calendar)
        let plan = PlanItem(
            id: tutorialPrefix + UUID().uuidString,
            title: draft.title, kind: draft.kind,
            start: draft.start, end: draft.end, place: draft.place,
            weight: 0,
            estMinutes: draft.kind == .studyTask ? (draft.estMinutes ?? 30) : nil,
            track: nil,
            strongAlert: false
        )
        let item = PlannedItem(from: plan)
        record.items.append(item)
        try context.save()
        didChange(record, calendar: calendar)
        return item
    }

    /// 跳过导引、导引结束、或启动时发现残留时调用：删掉所有天里的导引项目。返回删除个数。
    @discardableResult
    static func removeTutorialItems(context: ModelContext, calendar: Calendar) -> Int {
        let records = (try? context.fetch(FetchDescriptor<DayRecord>())) ?? []
        var removed = 0
        for record in records {
            let leftovers = record.items.filter(isTutorial)
            guard !leftovers.isEmpty else { continue }
            record.items.removeAll(where: isTutorial)
            leftovers.forEach(context.delete)
            removed += leftovers.count
            didChange(record, calendar: calendar)
        }
        if removed > 0 { try? context.save() }
        return removed
    }
}
