// DailyScore/Scoring/ScoringEngine.swift
// 每日得分：早间分 + 任务分 - 屏幕惩罚，满分 100。所有常数取自 ScoringRules。
import Foundation

enum ScoringEngine {
    /// 计算一天的得分；`breakdown` 与 `day.items` 顺序一一对应。
    static func score(
        _ day: ScoringDayInput,
        rules: ScoringRules = .default,
        calendar: Calendar
    ) -> DayScore {
        let dayStart = calendar.startOfDay(for: day.date)
        let nightCutoff = makeDate(dayStart, hour: rules.nightCutoffHour, minute: 0, calendar)

        let scored = day.items.filter { $0.kind != .notice && $0.weight > 0 }
        let planned = scored.reduce(0.0) { $0 + ($1.included ? $1.weight : 0) }
        let denominator = max(planned, day.suggestedWeight * rules.minPlanRatio)

        var breakdown: [ItemScore] = []
        breakdown.reserveCapacity(day.items.count)
        var earnedSum = 0.0

        for item in day.items {
            guard item.kind != .notice, item.weight > 0, item.included, denominator > 0 else {
                breakdown.append(ItemScore(maxPoints: 0, earned: 0, completion: 0, timeFactor: 0, placeFactor: 0))
                continue
            }

            let maxPoints = rules.tasksMax * item.weight / denominator
            let completion = completionRatio(item, rules: rules)
            let time = timeFactor(item, completion: completion, nightCutoff: nightCutoff, rules: rules)
            let place = placeFactor(item, completion: completion, rules: rules)
            let earned = maxPoints * completion * time * place

            earnedSum += earned
            breakdown.append(
                ItemScore(
                    maxPoints: maxPoints,
                    earned: earned,
                    completion: completion,
                    timeFactor: time,
                    placeFactor: place
                )
            )
        }

        // 没有任何可计分项目时，任务分直接给满。
        let taskPoints = denominator == 0 ? rules.tasksMax : earnedSum
        let morning = morningPoints(
            day: day,
            planned: planned,
            dayStart: dayStart,
            rules: rules,
            calendar: calendar
        )
        let sleep = sleepPoints(day: day, dayStart: dayStart, rules: rules)
        let penalty = min(day.screenTimePenalty, rules.screenPenaltyCap)
        let raw = morning + sleep + taskPoints - Double(penalty)
        let total = Int(min(max(raw.rounded(), 0), 100))

        return DayScore(
            morning: morning,
            sleep: sleep,
            taskPoints: taskPoints,
            penalty: penalty,
            total: total,
            grade: grade(for: total),
            breakdown: breakdown
        )
    }
}

// MARK: - 早间分

private extension ScoringEngine {
    static func morningPoints(
        day: ScoringDayInput,
        planned: Double,
        dayStart: Date,
        rules: ScoringRules,
        calendar: Calendar
    ) -> Double {
        guard let lockedAt = day.planLockedAt else { return 0 }
        guard planned >= day.suggestedWeight * rules.minPlanRatio else { return 0 }

        let fullBefore = makeDate(
            dayStart,
            hour: rules.morningFullBefore.hour,
            minute: rules.morningFullBefore.minute,
            calendar
        )
        if lockedAt < fullBefore { return rules.morningMax }

        let partialBefore = makeDate(
            dayStart,
            hour: rules.morningPartialBefore.hour,
            minute: rules.morningPartialBefore.minute,
            calendar
        )
        if lockedAt < partialBefore { return rules.morningPartialPoints }

        return 0
    }
}

// MARK: - 作息分

extension ScoringEngine {
    /// 入睡时间分 + 睡眠时长分；没有数据的一项记 0。
    static func sleepPoints(day: ScoringDayInput, dayStart: Date, rules: ScoringRules) -> Double {
        var points = 0.0
        if let start = day.sleepStart {
            let after = Int(start.timeIntervalSince(dayStart) / 60)
            points += rules.bedtimeTiers.first { after <= $0.minutesAfterMidnight }?.points ?? 0
        }
        if let minutes = day.asleepMinutes {
            points += rules.durationTiers.first { minutes >= $0.minutes }?.points ?? 0
        }
        return points
    }
}

// MARK: - 完成度

private extension ScoringEngine {
    static func completionRatio(_ item: ScoringItemInput, rules: ScoringRules) -> Double {
        guard item.status == .done else { return 0 }

        switch item.kind {
        case .studyTask:
            guard item.focusSeconds > 0 else { return rules.studyNoTimerCompletion }
            let estimatedMinutes = Double(item.estMinutes ?? 1)
            let target = max(estimatedMinutes * 60, 1)
            let ratio = Double(item.focusSeconds) / target
            return ratio >= rules.studyFullRatio ? 1 : ratio

        case .classSession, .exam, .studySlot:
            guard let completedAt = item.completedAt else { return 0 }
            guard let start = item.plannedStart else {
                guard let end = item.plannedEnd else { return 1 }
                return completedAt <= end ? rules.lateAttendanceCompletion : 0
            }
            let checkInDeadline = start.addingTimeInterval(Double(rules.checkInMinutes) * 60)
            if completedAt <= checkInDeadline { return 1 }
            if let end = item.plannedEnd, completedAt <= end {
                return rules.lateAttendanceCompletion
            }
            return 0

        default:
            return 1
        }
    }
}

// MARK: - 时间 / 地点系数

private extension ScoringEngine {
    static func timeFactor(
        _ item: ScoringItemInput,
        completion: Double,
        nightCutoff: Date,
        rules: ScoringRules
    ) -> Double {
        guard completion > 0 else { return 0 }

        switch item.kind {
        case .classSession, .exam, .studySlot:
            // 出席类的时间问题已经在 completion 里处理（迟到只拿一半）。
            return 1
        default:
            break
        }

        guard let completedAt = item.completedAt else { return 1 }

        let end = item.plannedEnd ?? nightCutoff
        if let plannedEnd = item.plannedEnd {
            let graceDeadline = plannedEnd.addingTimeInterval(Double(rules.graceMinutes) * 60)
            if completedAt <= graceDeadline { return 1 }
        } else if completedAt <= end {
            // 随时类以 22:00 为界，宽限不越过这条线。
            return 1
        }

        let endBeforeCutoff = item.plannedEnd.map { $0 < nightCutoff } ?? true
        if completedAt >= nightCutoff && endBeforeCutoff {
            return rules.afterNightFactor
        }
        return rules.lateFactor
    }

    static func placeFactor(_ item: ScoringItemInput, completion: Double, rules: ScoringRules) -> Double {
        guard completion > 0 else { return 0 }
        switch item.locationMatch {
        case .inPlace, .notRequired, .none:
            return 1
        case .outside:
            return rules.outsideFactor
        case .unknown:
            return rules.unknownLocationFactor
        }
    }
}

// MARK: - 工具

private extension ScoringEngine {
    static func makeDate(_ dayStart: Date, hour: Int, minute: Int, _ calendar: Calendar) -> Date {
        calendar.date(bySettingHour: hour, minute: minute, second: 0, of: dayStart)
            ?? dayStart.addingTimeInterval(Double(hour * 3600 + minute * 60))
    }

    static func grade(for total: Int) -> String {
        switch total {
        case 90...: return "S"
        case 80..<90: return "A"
        case 65..<80: return "B"
        case 50..<65: return "C"
        default: return "D"
        }
    }
}
