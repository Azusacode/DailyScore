// DailyScore/Models/SavedPlace.swift
import Foundation
import SwiftData

/// 保存过的地点：学校、家各自一条。
@Model
final class SavedPlace {
    /// 对应的 `PlaceKind.rawValue`，唯一。
    @Attribute(.unique) var kindRaw: String
    var name: String
    var latitude: Double
    var longitude: Double
    /// 判定半径，单位米。
    var radius: Double

    init(
        kindRaw: String,
        name: String,
        latitude: Double = 0,
        longitude: Double = 0,
        radius: Double = 300
    ) {
        self.kindRaw = kindRaw
        self.name = name
        self.latitude = latitude
        self.longitude = longitude
        self.radius = radius
    }
}

extension SavedPlace {
    var kind: PlaceKind {
        get { PlaceKind(rawValue: kindRaw) ?? .any }
        set { kindRaw = newValue.rawValue }
    }
}
