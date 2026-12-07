// DailyScore/Services/DayEditing.swift
// 当天项目的增删改。规则（防止刷分）：
// - 锁定前：可以随意添加、修改、删除。删除就是从这一天删掉（网页排的项目记进 deletedItemIds，重排时不再加回来）。
// - 自建项目任何时候都能改、能删（完成后除外）；网页排的项目锁定后只能「放弃」。
//           权重：自建项目和网页排的项目一样，都可以在 1～5 之间调整。
// - 锁定后：可以添加临时项目；修改只限还没开始、还没完成的项目，且不能改权重；
//           不能删除，只能「放弃」（status = skipped，该项计 0 分，但仍在分母里）。
// - 防刷分靠「分母 ≥ 建议权重 × 80%」：建议权重按网页原始排程记下，调低网页项目的权重不会让分母变小。
import Foundation
import SwiftData

/// 新建或修改项目时的草稿。
struct DSItemDraft: Sendable, Equatable {
    var title: String
    var kind: ItemKind = .weekly
    var start: Date?
    var end: Date?
    var place: PlaceKind = .any
    var weight: Double = 2
    var estMinutes: Int?

    /// 所有项目（自建、网页排的）权重范围相同：1～5，整数
    static let weightRange: ClosedRange<Double> = 1...5
    static let maxCustomWeight: Double = weightRange.upperBound
    /// 自建项目只允许这几种类型
    static let allowedKinds: [ItemKind] = [.studyTask, .weekly, .gym, .wordsTask]

    init(title: String = "", kind: ItemKind = .weekly, start: Date? = nil, end: Date? = nil,
         place: PlaceKind = .any, weight: Double = 2, estMinutes: Int? = nil) {
        self.title = title; self.kind = kind; self.start = start; self.end = end
        self.place = place; self.weight = weight; self.estMinutes = estMinutes
    }

    init(from item: PlannedItem) {
        self.init(title: item.title, kind: item.kind, start: item.start, end: item.end,
                  place: item.place, weight: item.weight, estMinutes: item.estMinutes)
    }
}

enum DSEditError: Error, LocalizedError, Equatable {
    case emptyTitle
    case badTime
    case kindNotAllowed
    case alreadyDone
    case alreadyStarted
    case lockedDelete

    var errorDescription: String? {
        switch self {
        case .emptyTitle: return "请填写项目名称"
        case .badTime: return "结束时间必须晚于开始时间"
        case .kindNotAllowed: return "自建项目只能是学习任务、周固定事项、健身或随时任务"
        case .alreadyDone: return "已完成的项目不能修改"
        case .alreadyStarted: return "计划已锁定，已经开始的项目不能再改"
        case .lockedDelete: return "计划已锁定，不能删除；可以选择「放弃」（该项计 0 分）"
        }
    }
}

@MainActor
extension DayLifecycle {

    /// 自建项目的 itemId 前缀
    static let customPrefix = "u:"

    static func isCustom(_ item: PlannedItem) -> Bool { item.itemId.hasPrefix(customPrefix) }

    // MARK: 权限判断（界面用来决定显示哪些按钮）

    static func canEdit(_ item: PlannedItem, in record: DayRecord, now: Date = .now) -> Bool {
        guard item.status != .done, item.kind != .notice else { return false }
        guard record.planLockedAt != nil else { return true }
        if isCustom(item) { return true }          // 自己加的事项：锁定后也随时能改
        guard let start = item.start else { return true }
        return now < start
    }

    static func canDelete(_ item: PlannedItem, in record: DayRecord) -> Bool {
        if isTutorial(item) { return true }      // 导引项目不计分，任何时候都能删
        guard item.status != .done else { return false }
        if isCustom(item) { return true }        // 自己加的事项：锁定后也能删
        return record.planLockedAt == nil
    }

    /// 能不能改权重：锁定前的所有计分项目（导引项目固定 0，提示不计分）
    static func canEditWeight(_ item: PlannedItem, in record: DayRecord) -> Bool {
        record.planLockedAt == nil && item.kind != .notice && !isTutorial(item) && item.status != .done
    }

    static func canGiveUp(_ item: PlannedItem, in record: DayRecord) -> Bool {
        record.planLockedAt != nil && item.status != .done && item.status != .skipped && item.isScored
    }

    // MARK: 操作

    @discardableResult
    static func addItem(_ draft: DSItemDraft, to record: DayRecord, context: ModelContext,
                        calendar: Calendar) throws -> PlannedItem {
        let draft = try validated(draft, calendar: calendar)
        let plan = PlanItem(
            id: customPrefix + UUID().uuidString,
            title: draft.title, kind: draft.kind,
            start: draft.start, end: draft.end, place: draft.place,
            weight: clampWeight(draft.weight),
            estMinutes: draft.kind == .studyTask ? (draft.estMinutes ?? minutes(draft.start, draft.end) ?? 30) : nil,
            track: draft.kind == .studyTask ? "my" : nil,
            strongAlert: false
        )
        let item = PlannedItem(from: plan)
        record.items.append(item)
        try context.save()
        rescheduleLater(record, calendar: calendar)
        return item
    }

    static func updateItem(_ item: PlannedItem, with draft: DSItemDraft, in record: DayRecord,
                           context: ModelContext, calendar: Calendar, now: Date = .now) throws {
        if item.status == .done { throw DSEditError.alreadyDone }
        guard canEdit(item, in: record, now: now) else { throw DSEditError.alreadyStarted }
        let custom = isCustom(item) || isTutorial(item)
        let draft = try validated(draft, calendar: calendar, requireAllowedKind: custom)
        item.title = draft.title
        item.start = draft.start
        item.end = draft.end
        item.place = draft.place
        if canEditWeight(item, in: record) { item.weight = clampWeight(draft.weight) }
        if custom {
            item.kind = draft.kind
            if isTutorial(item) { item.weight = 0 }
            item.estMinutes = draft.kind == .studyTask ? (draft.estMinutes ?? item.estMinutes) : nil
        } else if item.kind == .studyTask, let est = draft.estMinutes {
            item.estMinutes = est
        }
        try context.save()
        rescheduleLater(record, calendar: calendar)
    }

    static func deleteItem(_ item: PlannedItem, from record: DayRecord, context: ModelContext,
                           calendar: Calendar) throws {
        guard canDelete(item, in: record) else { throw DSEditError.lockedDelete }
        // 直接从这一天删掉；网页排的项目记下 id，重新生成时不再加回来
        let id = item.itemId
        if !isCustom(item), !isTutorial(item), !record.deletedItemIds.contains(id) {
            record.deletedItemIds.append(id)
        }
        record.items.removeAll { $0.itemId == id }
        context.delete(item)
        Task { await ReminderService.cancel(itemId: id) }
        try context.save()
        rescheduleLater(record, calendar: calendar)
    }

    // MARK: 随手记

    /// 一句话变成某天的随手事项：「15:30 去邮局」→ 15:30 开始 30 分钟；没有时间就是「随时」。
    /// 纯函数，方便测试；标题为空返回 nil。
    nonisolated static func quickDraft(_ text: String, on day: Date, calendar: Calendar) -> DSItemDraft? {
        var title = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else { return nil }
        var start: Date?
        if let match = title.firstMatch(of: /^(\d{1,2})[:：](\d{2})\s*/),
           let h = Int(match.1), let m = Int(match.2), (0...23).contains(h), (0...59).contains(m) {
            start = calendar.date(bySettingHour: h, minute: m, second: 0, of: calendar.startOfDay(for: day))
            title = String(title[match.range.upperBound...]).trimmingCharacters(in: .whitespaces)
        }
        guard !title.isEmpty else { return nil }
        return DSItemDraft(title: String(title.prefix(40)), kind: .weekly, start: start,
                           end: start?.addingTimeInterval(30 * 60), place: .any, weight: 2)
    }

    /// 想到一件事就加进这一天（今天锁定后也能加）
    @discardableResult
    static func quickAdd(_ text: String, to record: DayRecord, context: ModelContext,
                         calendar: Calendar) throws -> PlannedItem? {
        guard let draft = quickDraft(text, on: record.date, calendar: calendar) else { return nil }
        return try addItem(draft, to: record, context: context, calendar: calendar)
    }

    /// 锁定后不想做了：计 0 分，不再提醒。
    static func giveUp(_ item: PlannedItem, in record: DayRecord, context: ModelContext) async {
        guard canGiveUp(item, in: record) else { return }
        if item.focusStartedAt != nil { stopFocus(item, context: context) }
        item.status = .skipped
        try? context.save()
        didChange(record)
        await ReminderService.cancel(itemId: item.itemId)
    }

    // MARK: 内部

    static func clampWeight(_ w: Double) -> Double {
        min(max(w.rounded(), DSItemDraft.weightRange.lowerBound), DSItemDraft.weightRange.upperBound)
    }

    static func validated(_ draft: DSItemDraft, calendar: Calendar,
                                  requireAllowedKind: Bool = true) throws -> DSItemDraft {
        var draft = draft
        draft.title = draft.title.trimmingCharacters(in: .whitespacesAndNewlines)
        if draft.title.isEmpty { throw DSEditError.emptyTitle }
        if requireAllowedKind, !DSItemDraft.allowedKinds.contains(draft.kind) { throw DSEditError.kindNotAllowed }
        if draft.kind == .wordsTask { draft.start = nil; draft.end = nil }
        if let start = draft.start, let end = draft.end, end <= start { throw DSEditError.badTime }
        if let start = draft.start, draft.end == nil {
            draft.end = start.addingTimeInterval(TimeInterval((draft.estMinutes ?? 60) * 60))
        }
        return draft
    }

    private static func minutes(_ start: Date?, _ end: Date?) -> Int? {
        guard let start, let end else { return nil }
        return Int(end.timeIntervalSince(start) / 60)
    }

    private static func rescheduleLater(_ record: DayRecord, calendar: Calendar) {
        didChange(record, calendar: calendar)
        let items = reminderItems(record)
        let day = record.date
        Task { await ReminderService.reschedule(items: items, day: day, calendar: calendar) }
    }
}
