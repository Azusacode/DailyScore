// DailyScore/Models/Contracts.swift
import Foundation

// MARK: - 枚举

enum ItemKind: String, Codable, CaseIterable, Sendable {
    case classSession  // 课程出席，权重 2
    case exam          // 考试（课表里带【考试】的格子），权重 4
    case gym           // 健身，权重 3
    case studySlot     // 自习时段到场签到，权重 2
    case studyTask     // 学习任务（考试A/考试B/英语练习/自定义），权重沿用数据里的 1~5，需专注计时
    case wordsTask     // 英语单词（随时完成），权重 3
    case weekly        // 周固定事项（报告、每周检查等），权重 3
    case notice        // 提示类（出席警告、报名截止、垃圾等），权重 0，只显示
}

enum PlaceKind: String, Codable, CaseIterable, Sendable {
    case school   // 学校（含图书馆、健身房）
    case home     // 家
    case any      // 任意地点
    case office   // 办公室 / 打工的地方
    case library  // 图书馆（校外）
    case cafe     // 咖啡馆
    case gym      // 健身房（校外）
    case outdoor  // 户外（跑步、散步等，不定位）

    var title: String {
        switch self {
        case .school: return "学校"
        case .home: return "家"
        case .any: return "任意地点"
        case .office: return "办公室"
        case .library: return "图书馆"
        case .cafe: return "咖啡馆"
        case .gym: return "健身房"
        case .outdoor: return "户外"
        }
    }

    var icon: String {
        switch self {
        case .school: return "building.columns"
        case .home: return "house"
        case .any: return "mappin.slash"
        case .office: return "briefcase"
        case .library: return "books.vertical"
        case .cafe: return "cup.and.saucer"
        case .gym: return "figure.strengthtraining.traditional"
        case .outdoor: return "tree"
        }
    }

    /// 任意地点、户外不需要定位核对
    var needsCheck: Bool { self != .any && self != .outdoor }

    /// 可以在设置里保存坐标的地点（编辑器里按这个顺序列出）
    static let savable: [PlaceKind] = [.school, .home, .office, .library, .cafe, .gym]
}

enum ItemStatus: String, Codable, Sendable {
    case pending, inProgress, done, skipped
}

enum LocationMatch: String, Codable, Sendable {
    case inPlace, outside, unknown, notRequired
}

// MARK: - 排程输出（由 Claude 的 PlannerBridge 生成，DeepSeek 只读使用）

struct PlanItem: Codable, Hashable, Sendable, Identifiable {
    var id: String            // 稳定 ID，例如 "t:jt:5"、"c:2026-12-03:09:00"、"r:rt-gym"
    var title: String
    var kind: ItemKind
    var start: Date?          // 随时类（wordsTask）为 nil
    var end: Date?
    var place: PlaceKind
    var weight: Double
    var estMinutes: Int?      // 学习任务的预计用时
    var track: String?        // "jt" "dk" "ip" "iw" "my"，非学习任务为 nil
    var strongAlert: Bool     // 开始时走强提醒（闹钟）
}

// MARK: - 评分输入输出（D3 实现 ScoringEngine）

struct ScoringItemInput: Sendable {
    var kind: ItemKind
    var weight: Double
    var plannedStart: Date?
    var plannedEnd: Date?
    var estMinutes: Int?
    var included: Bool        // 早间确认时被删掉的项目为 false
    var status: ItemStatus
    var completedAt: Date?    // 出席类为签到时间
    var locationMatch: LocationMatch?
    var focusSeconds: Int
}

struct ScoringDayInput: Sendable {
    var date: Date                  // 当天 00:00
    var planLockedAt: Date?
    var suggestedWeight: Double     // 系统建议计划的总权重（不含 notice）
    var items: [ScoringItemInput]
    var screenTimePenalty: Int      // v2 预留，现在恒为 0
    var sleepStart: Date? = nil     // 当天早上醒来那一觉的入睡时间（健康数据或手动填写）
    var asleepMinutes: Int? = nil   // 实际睡着的分钟
}

struct ScoringRules: Sendable {
    var morningMax: Double = 10
    var tasksMax: Double = 80
    // 作息 10 分 = 入睡时间 5 + 睡眠时长 5；阈值为「当天 00:00 之后多少分钟」与「睡着的分钟」
    var bedtimeTiers: [(minutesAfterMidnight: Int, points: Double)] = [(0, 5), (30, 3), (60, 1)]
    var durationTiers: [(minutes: Int, points: Double)] = [(420, 5), (360, 3), (300, 1)]
    var sleepMax: Double { (bedtimeTiers.first?.points ?? 0) + (durationTiers.first?.points ?? 0) }
    var morningFullBefore = (hour: 8, minute: 30)
    var morningPartialBefore = (hour: 9, minute: 0)
    var morningPartialPoints: Double = 6
    var minPlanRatio: Double = 0.8           // 锁定计划权重 ≥ 建议的 80% 才给早间分；分母下限也用它
    var graceMinutes: Int = 30               // 普通项目：计划结束后宽限
    var checkInMinutes: Int = 15             // 出席类：开始后多少分钟内签到算准时
    var lateAttendanceCompletion: Double = 0.5
    var nightCutoffHour: Int = 22
    var lateFactor: Double = 0.8
    var afterNightFactor: Double = 0.6
    var outsideFactor: Double = 0.7
    var unknownLocationFactor: Double = 0.8
    var studyFullRatio: Double = 0.8
    var studyNoTimerCompletion: Double = 0.5
    var screenPenaltyCap: Int = 20
    /// 出厂规则（作息目标 24:00 入睡、睡 7 小时）
    static let standard = ScoringRules()
    /// 实际使用的规则：作息部分按用户在设置里定的目标（DSSleepGoal）
    static var `default`: ScoringRules { standard.with(sleepGoal: .current) }

    /// 按作息目标生成档位：按时入睡 5 / 晚 30 分 3 / 晚 60 分 1；睡够目标 5 / 少 1 小时 3 / 少 2 小时 1
    func with(sleepGoal goal: DSSleepGoal) -> ScoringRules {
        var rules = self
        let b = goal.bedtimeMinutes, d = goal.durationMinutes
        rules.bedtimeTiers = [(b, 5), (b + 30, 3), (b + 60, 1)]
        rules.durationTiers = [(d, 5), (d - 60, 3), (d - 120, 1)]
        return rules
    }
}

/// 用户自己定的作息目标（设置 → 作息）。
struct DSSleepGoal: Sendable, Equatable {
    /// 目标入睡时间：相对当天 00:00 的分钟数，23:00 = -60，00:30 = 30；范围 -180（21:00）…120（02:00）
    var bedtimeMinutes: Int = 0
    /// 目标睡眠时长（分钟），范围 300…600
    var durationMinutes: Int = 420

    static let bedtimeRange = -180...120
    static let durationRange = 300...600
    static let bedtimeKey = "ds.sleep.bedtime"
    static let durationKey = "ds.sleep.duration"

    /// 当前设置（没设置过就是 24:00 / 7 小时）
    static var current: DSSleepGoal {
        get {
            let d = UserDefaults.standard
            let b = d.object(forKey: bedtimeKey) as? Int ?? 0
            let m = d.object(forKey: durationKey) as? Int ?? 420
            return DSSleepGoal(bedtimeMinutes: min(max(b, bedtimeRange.lowerBound), bedtimeRange.upperBound),
                               durationMinutes: min(max(m, durationRange.lowerBound), durationRange.upperBound))
        }
        set {
            UserDefaults.standard.set(newValue.bedtimeMinutes, forKey: bedtimeKey)
            UserDefaults.standard.set(newValue.durationMinutes, forKey: durationKey)
        }
    }

    /// 「23:30」这样的显示文字
    var bedtimeText: String {
        let m = (bedtimeMinutes + 1440) % 1440
        return String(format: "%02d:%02d", m / 60, m % 60)
    }
}

struct ItemScore: Sendable {
    var maxPoints: Double
    var earned: Double
    var completion: Double
    var timeFactor: Double
    var placeFactor: Double
}

struct DayScore: Sendable {
    var morning: Double
    var sleep: Double = 0        // 作息分（0～10），在 morning 之后、taskPoints 之前计入
    var taskPoints: Double
    var penalty: Int
    var total: Int               // 0...100
    var grade: String            // "S" "A" "B" "C" "D"
    var breakdown: [ItemScore]   // 与输入 items 顺序一一对应
}

// 由 D3 实现：
// enum ScoringEngine {
//     static func score(_ day: ScoringDayInput, rules: ScoringRules = .default, calendar: Calendar) -> DayScore
// }

// MARK: - SwiftData 模型（D2 实现，属性不得增删改名）
//
// @Model final class DayRecord
//   @Attribute(.unique) var date: Date      // 当天 00:00
//   var planLockedAt: Date?
//   var suggestedWeight: Double
//   var screenTimePenalty: Int              // 默认 0
//   var finalScore: Int?
//   @Relationship(deleteRule: .cascade, inverse: \PlannedItem.day) var items: [PlannedItem]
//
// @Model final class PlannedItem
//   var itemId: String                      // = PlanItem.id
//   var title: String
//   var kindRaw: String
//   var placeRaw: String
//   var start: Date?
//   var end: Date?
//   var weight: Double
//   var estMinutes: Int?
//   var track: String?
//   var strongAlert: Bool
//   var included: Bool                      // 默认 true
//   var statusRaw: String
//   var completedAt: Date?
//   var locationMatchRaw: String?
//   var focusSeconds: Int
//   var focusStartedAt: Date?
//   var day: DayRecord?
//   + 计算属性 kind / place / status / locationMatch
//
// @Model final class SavedPlace
//   @Attribute(.unique) var kindRaw: String
//   var name: String
//   var latitude: Double
//   var longitude: Double
//   var radius: Double                      // 米，默认 300
//   + 计算属性 kind
