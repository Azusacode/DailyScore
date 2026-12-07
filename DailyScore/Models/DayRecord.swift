// DailyScore/Models/DayRecord.swift
import Foundation
import SwiftData

/// 某一天的计划与得分记录。
@Model
final class DayRecord {
    /// 当天 00:00。
    @Attribute(.unique) var date: Date
    /// 早间确认计划的时间；nil 表示当天没有确认过。
    var planLockedAt: Date?
    /// 系统建议计划的总权重（不含 notice）。
    var suggestedWeight: Double
    var screenTimePenalty: Int
    var finalScore: Int?
    /// 作息：当天早上醒来那一觉（来自「健康」或手动填写）
    var sleepStart: Date? = nil
    var sleepEnd: Date? = nil
    var asleepMinutes: Int? = nil
    var sleepSource: String? = nil       // "health" | "manual"
    /// 这一天删掉的网页排程项目（itemId）。重新生成时跳过，删掉的不会再出现。
    var deletedItemIds: [String] = []
    @Relationship(deleteRule: .cascade, inverse: \PlannedItem.day) var items: [PlannedItem]

    init(
        date: Date,
        planLockedAt: Date? = nil,
        suggestedWeight: Double = 0,
        screenTimePenalty: Int = 0,
        finalScore: Int? = nil,
        items: [PlannedItem] = []
    ) {
        self.date = date
        self.planLockedAt = planLockedAt
        self.suggestedWeight = suggestedWeight
        self.screenTimePenalty = screenTimePenalty
        self.finalScore = finalScore
        self.items = items
    }
}

extension DayRecord {
    /// 交给 ScoringEngine 的当天输入。
    var scoringInput: ScoringDayInput {
        ScoringDayInput(
            date: date,
            planLockedAt: planLockedAt,
            suggestedWeight: suggestedWeight,
            items: items.map(\.scoringInput),
            screenTimePenalty: screenTimePenalty,
            sleepStart: sleepStart,
            asleepMinutes: asleepMinutes
        )
    }

    /// 按排程结果建一天：suggestedWeight 为所有非 notice 项的权重之和。
    static func make(date: Date, plan: [PlanItem], calendar: Calendar) -> DayRecord {
        let day = calendar.startOfDay(for: date)
        let record = DayRecord(date: day)
        record.suggestedWeight = plan
            .filter { $0.kind != .notice }
            .reduce(0) { $0 + $1.weight }
        record.items = plan.map { PlannedItem(from: $0) }
        return record
    }
}
