// DailyScore/Services/LocationService.swift
// 打卡时取一次定位，并判断是否在计划地点。只申请「使用 App 期间」权限，坐标只存本机。
import Foundation
import CoreLocation

/// 与 SwiftData 无关的地点值，便于跨 actor 传递和测试。
struct DSPlaceValue: Sendable, Hashable {
    var kind: PlaceKind
    var latitude: Double
    var longitude: Double
    var radius: Double
}

enum LocationService {

    /// 取一次当前位置；超时、被拒绝或失败时返回 nil。
    static func currentLocation(timeout: Duration = .seconds(10)) async -> CLLocation? {
        await withTaskGroup(of: CLLocation?.self) { group in
            group.addTask {
                let session = CLServiceSession(authorization: .whenInUse)
                defer { session.invalidate() }
                do {
                    for try await update in CLLocationUpdate.liveUpdates() {
                        if let location = update.location, location.horizontalAccuracy >= 0,
                           location.horizontalAccuracy < 200 {
                            return location
                        }
                        if update.authorizationDenied || update.authorizationDeniedGlobally
                            || update.authorizationRestricted {
                            return nil
                        }
                        if Task.isCancelled { return nil }
                    }
                } catch {
                    return nil
                }
                return nil
            }
            group.addTask {
                try? await Task.sleep(for: timeout)
                return nil
            }
            let first = await group.next() ?? nil
            group.cancelAll()
            return first
        }
    }

    /// 任意地点 / 户外不需要定位；学校和家没设置坐标按「定位失败」处理（0.8）；
    /// 新加的地点（办公室、咖啡馆等）没设置坐标就不核对，免得白白扣分。
    static func match(_ location: CLLocation?, planned: PlaceKind, places: [DSPlaceValue]) -> LocationMatch {
        if !planned.needsCheck { return .notRequired }
        guard let place = places.first(where: { $0.kind == planned }) else {
            return planned == .school || planned == .home ? .unknown : .notRequired
        }
        guard let location else { return .unknown }
        let center = CLLocation(latitude: place.latitude, longitude: place.longitude)
        // 把定位误差算进去，避免在图书馆边上被判成「不在学校」
        let slack = min(max(location.horizontalAccuracy, 0), 100)
        return location.distance(from: center) <= place.radius + slack ? .inPlace : .outside
    }

    /// 打卡用：定位 + 判定一步完成。
    static func checkPlace(planned: PlaceKind, places: [DSPlaceValue]) async -> LocationMatch {
        if !planned.needsCheck || (planned != .school && planned != .home && !places.contains { $0.kind == planned }) {
            return .notRequired
        }
        return match(await currentLocation(), planned: planned, places: places)
    }
}
