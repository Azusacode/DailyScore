// DailyScore/Models/PlannedItem.swift
import Foundation
import SwiftData

/// 计划中的一个项目：排程结果在当天的持久化副本，加上打卡、计时、地点状态。
@Model
final class PlannedItem {
    /// 等于 `PlanItem.id`，跨天稳定。
    var itemId: String
    var title: String
    var kindRaw: String
    var placeRaw: String
    var start: Date?
    var end: Date?
    var weight: Double
    var estMinutes: Int?
    var track: String?
    var strongAlert: Bool
    /// 早间确认时被删掉的项目为 false。
    var included: Bool
    var statusRaw: String
    var completedAt: Date?
    var locationMatchRaw: String?
    var focusSeconds: Int
    /// 正在计时时非 nil。
    var focusStartedAt: Date?
    var day: DayRecord?

    init(
        itemId: String,
        title: String,
        kindRaw: String = ItemKind.notice.rawValue,
        placeRaw: String = PlaceKind.any.rawValue,
        start: Date? = nil,
        end: Date? = nil,
        weight: Double = 0,
        estMinutes: Int? = nil,
        track: String? = nil,
        strongAlert: Bool = false,
        included: Bool = true,
        statusRaw: String = ItemStatus.pending.rawValue,
        completedAt: Date? = nil,
        locationMatchRaw: String? = nil,
        focusSeconds: Int = 0,
        focusStartedAt: Date? = nil,
        day: DayRecord? = nil
    ) {
        self.itemId = itemId
        self.title = title
        self.kindRaw = kindRaw
        self.placeRaw = placeRaw
        self.start = start
        self.end = end
        self.weight = weight
        self.estMinutes = estMinutes
        self.track = track
        self.strongAlert = strongAlert
        self.included = included
        self.statusRaw = statusRaw
        self.completedAt = completedAt
        self.locationMatchRaw = locationMatchRaw
        self.focusSeconds = focusSeconds
        self.focusStartedAt = focusStartedAt
        self.day = day
    }

    /// 从排程结果建立当天项目。
    convenience init(from item: PlanItem) {
        self.init(
            itemId: item.id,
            title: item.title,
            kindRaw: item.kind.rawValue,
            placeRaw: item.place.rawValue,
            start: item.start,
            end: item.end,
            weight: item.weight,
            estMinutes: item.estMinutes,
            track: item.track,
            strongAlert: item.strongAlert
        )
    }
}

// MARK: - 计算属性

extension PlannedItem {
    var kind: ItemKind {
        get { ItemKind(rawValue: kindRaw) ?? .notice }
        set { kindRaw = newValue.rawValue }
    }

    var place: PlaceKind {
        get { PlaceKind(rawValue: placeRaw) ?? .any }
        set { placeRaw = newValue.rawValue }
    }

    var status: ItemStatus {
        get { ItemStatus(rawValue: statusRaw) ?? .pending }
        set { statusRaw = newValue.rawValue }
    }

    var locationMatch: LocationMatch? {
        get {
            guard let locationMatchRaw else { return nil }
            return LocationMatch(rawValue: locationMatchRaw)
        }
        set { locationMatchRaw = newValue?.rawValue }
    }

    /// 是否参与计分：提示类与零权重项目不计分。
    var isScored: Bool {
        kind != .notice && weight > 0
    }

    /// 需要到场签到的项目。
    var isAttendance: Bool {
        kind == .classSession || kind == .exam || kind == .studySlot
    }

    /// 随时类（没有计划开始时间）。
    var isAnytime: Bool {
        start == nil
    }
}

// MARK: - 交给他人的输入

extension PlannedItem {
    var scoringInput: ScoringItemInput {
        ScoringItemInput(
            kind: kind,
            weight: weight,
            plannedStart: start,
            plannedEnd: end,
            estMinutes: estMinutes,
            included: included,
            status: status,
            completedAt: completedAt,
            locationMatch: locationMatch,
            focusSeconds: focusSeconds
        )
    }
}
