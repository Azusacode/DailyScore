// DailyScore/Services/HealthService.swift
// 从「健康」读取每日生理与睡眠数据（只读，不写入）。数据只在本机使用；是否发给 AI 由单独开关决定。
// 「某一天的睡眠」= 前一天 18:00 到当天 14:00 之间的睡眠（即当天早上醒来的那一觉）。
import Foundation
import HealthKit

/// 一天的健康概览（纯数据，便于测试、显示、导出）。缺失的项为 nil。
struct DSHealthDay: Sendable, Codable, Equatable {
    struct Workout: Sendable, Codable, Equatable {
        var type: String          // 中文名，如「力量训练」
        var start: Date
        var end: Date
        var kcal: Double?
    }
    var date: Date                // 当天 00:00
    var sleepStart: Date?         // 入睡
    var sleepEnd: Date?           // 醒来
    var asleepMinutes: Int?       // 实际睡着的分钟（不含清醒）
    var deepMinutes: Int?
    var remMinutes: Int?
    var awakeMinutes: Int?
    var steps: Int?
    var activeKcal: Int?
    var exerciseMinutes: Int?
    var restingHeartRate: Int?
    var hrvMs: Int?               // 心率变异性 SDNN
    var workouts: [Workout] = []

    var hasSleep: Bool { asleepMinutes != nil }
}

enum DSHealthError: Error, LocalizedError {
    case unavailable
    var errorDescription: String? { "这台设备不支持「健康」数据" }
}

enum HealthService {
    static let enabledKey = "ds.health.enabled"
    static let shareWithAIKey = "ds.health.shareWithAI"
    private static let store = HKHealthStore()

    /// 用户在设置里打开后才读取
    static var isEnabled: Bool {
        get { UserDefaults.standard.bool(forKey: enabledKey) }
        set { UserDefaults.standard.set(newValue, forKey: enabledKey) }
    }
    /// 是否把健康摘要附在 AI 点评里（默认开，设置里可关）
    static var shareWithAI: Bool {
        get { UserDefaults.standard.object(forKey: shareWithAIKey) as? Bool ?? true }   // 默认发送（用户选择）
        set { UserDefaults.standard.set(newValue, forKey: shareWithAIKey) }
    }

    static var isAvailable: Bool { HKHealthStore.isHealthDataAvailable() }

    static let readTypes: Set<HKObjectType> = {
        var set: Set<HKObjectType> = [HKObjectType.categoryType(forIdentifier: .sleepAnalysis)!, HKObjectType.workoutType()]
        for id in [HKQuantityTypeIdentifier.stepCount, .activeEnergyBurned, .appleExerciseTime,
                   .restingHeartRate, .heartRateVariabilitySDNN] {
            set.insert(HKObjectType.quantityType(forIdentifier: id)!)
        }
        return set
    }()

    /// 请求读取权限。注意：出于隐私，iOS 不告诉 App 用户是否拒绝了「读取」，拒绝时只是读不到数据。
    static func requestAuthorization() async throws {
        guard isAvailable else { throw DSHealthError.unavailable }
        try await store.requestAuthorization(toShare: [], read: readTypes)
        isEnabled = true
    }

    // MARK: - 读取一天

    static func day(_ date: Date, calendar: Calendar) async -> DSHealthDay {
        let dayStart = calendar.startOfDay(for: date)
        let dayEnd = calendar.date(byAdding: .day, value: 1, to: dayStart)!
        var result = DSHealthDay(date: dayStart)
        guard isAvailable, isEnabled else { return result }

        // 睡眠窗口：前一天 18:00 ～ 当天 14:00
        let sleepFrom = calendar.date(byAdding: .hour, value: -6, to: dayStart)!
        let sleepTo = calendar.date(byAdding: .hour, value: 14, to: dayStart)!
        let sleep = await sleepSamples(from: sleepFrom, to: sleepTo)
        apply(sleep: sleep, to: &result)

        async let steps = sum(.stepCount, unit: .count(), from: dayStart, to: dayEnd)
        async let kcal = sum(.activeEnergyBurned, unit: .kilocalorie(), from: dayStart, to: dayEnd)
        async let exercise = sum(.appleExerciseTime, unit: .minute(), from: dayStart, to: dayEnd)
        async let resting = average(.restingHeartRate, unit: HKUnit.count().unitDivided(by: .minute()), from: dayStart, to: dayEnd)
        async let hrv = average(.heartRateVariabilitySDNN, unit: .secondUnit(with: .milli), from: sleepFrom, to: dayEnd)
        async let workouts = workoutList(from: dayStart, to: dayEnd)

        result.steps = await steps.map { Int($0) }
        result.activeKcal = await kcal.map { Int($0.rounded()) }
        result.exerciseMinutes = await exercise.map { Int($0) }
        result.restingHeartRate = await resting.map { Int($0.rounded()) }
        result.hrvMs = await hrv.map { Int($0.rounded()) }
        result.workouts = await workouts
        return result
    }

    /// 与计划时段重叠的体能训练（用于「健身」自动核验）
    static func workout(overlapping start: Date, _ end: Date, in day: DSHealthDay, minMinutes: Int = 20) -> DSHealthDay.Workout? {
        day.workouts.first { w in
            let overlap = min(w.end, end).timeIntervalSince(max(w.start, start))
            return overlap >= Double(minMinutes * 60)
        }
    }

    // MARK: - 睡眠合并（纯函数，可测试）

    struct SleepSlice: Sendable { var start: Date; var end: Date; var stage: Int }   // stage = HKCategoryValueSleepAnalysis.rawValue

    static func apply(sleep slices: [SleepSlice], to day: inout DSHealthDay) {
        let asleepStages: Set<Int> = [
            HKCategoryValueSleepAnalysis.asleepUnspecified.rawValue,
            HKCategoryValueSleepAnalysis.asleepCore.rawValue,
            HKCategoryValueSleepAnalysis.asleepDeep.rawValue,
            HKCategoryValueSleepAnalysis.asleepREM.rawValue
        ]
        let asleep = merged(slices.filter { asleepStages.contains($0.stage) })
        guard !asleep.isEmpty else { return }
        // 取最长的一段主睡眠（间隔 < 90 分钟的片段视为同一觉）
        var blocks: [[SleepSlice]] = []
        for s in asleep {
            if let last = blocks.last?.last, s.start.timeIntervalSince(last.end) < 90 * 60 {
                blocks[blocks.count - 1].append(s)
            } else {
                blocks.append([s])
            }
        }
        let main = blocks.max { total($0) < total($1) }!
        let mainStart = main.first!.start, mainEnd = main.last!.end
        day.sleepStart = mainStart
        day.sleepEnd = mainEnd
        day.asleepMinutes = Int(total(main) / 60)
        func minutes(_ stage: HKCategoryValueSleepAnalysis) -> Int? {
            let parts = merged(slices.filter { $0.stage == stage.rawValue && $0.end > mainStart && $0.start < mainEnd })
            return parts.isEmpty ? nil : Int(total(parts) / 60)
        }
        day.deepMinutes = minutes(.asleepDeep)
        day.remMinutes = minutes(.asleepREM)
        day.awakeMinutes = minutes(.awake)
    }

    /// 多个来源（iPhone + Watch）的片段会重叠，先合并再计时
    static func merged(_ slices: [SleepSlice]) -> [SleepSlice] {
        var out: [SleepSlice] = []
        for s in slices.sorted(by: { $0.start < $1.start }) {
            if let last = out.last, s.start <= last.end {
                out[out.count - 1].end = max(last.end, s.end)
            } else {
                out.append(s)
            }
        }
        return out
    }

    private static func total(_ slices: [SleepSlice]) -> TimeInterval {
        slices.reduce(0) { $0 + $1.end.timeIntervalSince($1.start) }
    }

    // MARK: - HealthKit 查询

    private static func sleepSamples(from: Date, to: Date) async -> [SleepSlice] {
        let type = HKCategoryType(.sleepAnalysis)
        let predicate = HKQuery.predicateForSamples(withStart: from, end: to)
        let descriptor = HKSampleQueryDescriptor(predicates: [.categorySample(type: type, predicate: predicate)],
                                                 sortDescriptors: [SortDescriptor(\.startDate)])
        let samples = (try? await descriptor.result(for: store)) ?? []
        return samples.map { SleepSlice(start: $0.startDate, end: $0.endDate, stage: $0.value) }
    }

    private static func sum(_ id: HKQuantityTypeIdentifier, unit: HKUnit, from: Date, to: Date) async -> Double? {
        let predicate = HKQuery.predicateForSamples(withStart: from, end: to)
        let descriptor = HKStatisticsQueryDescriptor(
            predicate: .quantitySample(type: HKQuantityType(id), predicate: predicate), options: .cumulativeSum)
        return try? await descriptor.result(for: store)?.sumQuantity()?.doubleValue(for: unit)
    }

    private static func average(_ id: HKQuantityTypeIdentifier, unit: HKUnit, from: Date, to: Date) async -> Double? {
        let predicate = HKQuery.predicateForSamples(withStart: from, end: to)
        let descriptor = HKStatisticsQueryDescriptor(
            predicate: .quantitySample(type: HKQuantityType(id), predicate: predicate), options: .discreteAverage)
        return try? await descriptor.result(for: store)?.averageQuantity()?.doubleValue(for: unit)
    }

    private static func workoutList(from: Date, to: Date) async -> [DSHealthDay.Workout] {
        let predicate = HKQuery.predicateForSamples(withStart: from, end: to)
        let descriptor = HKSampleQueryDescriptor(predicates: [.workout(predicate)], sortDescriptors: [SortDescriptor(\.startDate)])
        let items = (try? await descriptor.result(for: store)) ?? []
        return items.map { w in
            let kcal = w.statistics(for: HKQuantityType(.activeEnergyBurned))?.sumQuantity()?.doubleValue(for: .kilocalorie())
            return .init(type: name(of: w.workoutActivityType), start: w.startDate, end: w.endDate, kcal: kcal)
        }
    }

    static func name(of type: HKWorkoutActivityType) -> String {
        switch type {
        case .traditionalStrengthTraining, .functionalStrengthTraining: return "力量训练"
        case .running: return "跑步"
        case .walking: return "步行"
        case .cycling: return "骑行"
        case .swimming: return "游泳"
        case .highIntensityIntervalTraining: return "HIIT"
        case .elliptical: return "椭圆机"
        case .rowing: return "划船"
        case .yoga: return "瑜伽"
        case .coreTraining: return "核心训练"
        case .stairClimbing, .stairs: return "爬楼"
        case .basketball: return "篮球"
        case .badminton: return "羽毛球"
        case .tableTennis: return "乒乓球"
        default: return "运动"
        }
    }
}
