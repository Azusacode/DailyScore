// DailyScore/Services/WatchSync.swift
// 手机端的手表同步：把今天的摘要推给手表；接收手表上的「签到 / 完成」，按手机的规则打卡后再推回去。
// 手表发消息时系统可能在后台唤醒手机 App（不会创建界面），所以在 App 启动时就激活，不依赖界面。
import Foundation
import SwiftData
import WatchConnectivity
import CoreLocation

@MainActor
final class WatchSync: NSObject {
    static let shared = WatchSync()

    private var container: ModelContainer?
    private var calendar = Calendar.current
    private var session: WCSession? { WCSession.isSupported() ? WCSession.default : nil }

    /// App 启动时调用一次
    func activate(container: ModelContainer, calendar: Calendar = .current) {
        self.container = container
        self.calendar = calendar
        guard let session, session.delegate == nil else { return }
        session.delegate = self
        session.activate()
    }

    // MARK: 推送

    /// 计划或打卡变化后调用（DayLifecycle.didChange 里，只推今天）
    func publish(_ record: DayRecord) {
        guard let session, session.activationState == .activated,
              session.isPaired, session.isWatchAppInstalled,
              let data = try? Self.payload(for: record, calendar: calendar).encoded() else { return }
        try? session.updateApplicationContext([WatchPayload.contextKey: data])
    }

    static func payload(for record: DayRecord, calendar: Calendar, now: Date = .now) -> WatchPayload {
        let result = DayLifecycle.score(record, calendar: calendar)
        let items = result.items.filter { $0.included && $0.kind != .notice && !DayLifecycle.isTutorial($0) }
        let scored = items.filter(\.isScored)
        return WatchPayload(
            day: record.date,
            total: result.score.total,
            grade: result.score.grade,
            locked: record.planLockedAt != nil,
            morning: result.score.morning,
            sleep: result.score.sleep,
            tasks: result.score.taskPoints,
            doneCount: scored.filter { $0.status == .done }.count,
            scoredCount: scored.count,
            items: items.map {
                WatchPayload.Item(id: $0.itemId, title: $0.title, kind: $0.kindRaw, start: $0.start, end: $0.end,
                                  done: $0.status == .done, skipped: $0.status == .skipped,
                                  attendance: $0.isAttendance, weight: $0.weight, completedAt: $0.completedAt)
            },
            updatedAt: now)
    }

    // MARK: 处理手表发来的动作

    /// 返回处理后的最新摘要（编码好的）。通知上的「签到 / 完成」按钮也走这里（location 为 nil）
    func handle(action: WatchPayload.Action, itemId: String?, location: CLLocation?) async -> Data? {
        guard let container else { return nil }
        let context = container.mainContext
        let today = calendar.startOfDay(for: .now)
        guard let record = try? DayLifecycle.ensureDay(today, context: context, calendar: calendar) else { return nil }
        if action == .complete, let itemId,
           let item = record.items.first(where: { $0.itemId == itemId }),
           Self.payload(for: record, calendar: calendar).items.first(where: { $0.id == itemId })?
               .actionState(now: .now) == .available {
            // 和手机上点按钮完全一样（评分、取消提醒），地点优先用手表测到的位置
            await DayLifecycle.complete(item, reportedLocation: location, context: context)
        }
        let data = try? Self.payload(for: record, calendar: calendar).encoded()
        if let data { try? session?.updateApplicationContext([WatchPayload.contextKey: data]) }
        return data
    }

    private func publishToday() {
        guard let container,
              let record = try? DayLifecycle.fetchDay(calendar.startOfDay(for: .now), context: container.mainContext)
        else { return }
        publish(record)
    }
}

// MARK: - WCSessionDelegate（回调在后台线程，取出普通值后回到主线程处理）

/// replyHandler 不是 Sendable，包一层带回主线程（只调用一次）
private struct ReplyBox: @unchecked Sendable {
    let reply: ([String: Any]) -> Void
}

extension WatchSync: WCSessionDelegate {
    nonisolated func session(_ session: WCSession, activationDidCompleteWith state: WCSessionActivationState,
                             error: Error?) {
        guard state == .activated else { return }
        Task { @MainActor in self.publishToday() }
    }

    nonisolated func sessionDidBecomeInactive(_ session: WCSession) {}

    nonisolated func sessionDidDeactivate(_ session: WCSession) {
        session.activate()   // 换了配对的手表后重新激活
    }

    nonisolated func sessionWatchStateDidChange(_ session: WCSession) {
        Task { @MainActor in self.publishToday() }
    }

    /// 手表在线时的即时消息（手机 App 不在前台也会被唤醒）
    nonisolated func session(_ session: WCSession, didReceiveMessage message: [String: Any],
                             replyHandler: @escaping ([String: Any]) -> Void) {
        let action = WatchPayload.Action(rawValue: message[WatchPayload.actionKey] as? String ?? "") ?? .refresh
        let itemId = message[WatchPayload.itemKey] as? String
        let location = Self.location(from: message)
        let box = ReplyBox(reply: replyHandler)
        Task { @MainActor in
            let data = await self.handle(action: action, itemId: itemId, location: location)
            box.reply(data.map { [WatchPayload.contextKey: $0] } ?? [:])
        }
    }

    /// 手表离线时排队的动作（连上后送达）
    nonisolated func session(_ session: WCSession, didReceiveUserInfo userInfo: [String: Any] = [:]) {
        let action = WatchPayload.Action(rawValue: userInfo[WatchPayload.actionKey] as? String ?? "") ?? .refresh
        let itemId = userInfo[WatchPayload.itemKey] as? String
        let location = Self.location(from: userInfo)
        Task { @MainActor in _ = await self.handle(action: action, itemId: itemId, location: location) }
    }

    /// 手表带来的位置（精度差于 200 米就不用）
    nonisolated static func location(from message: [String: Any]) -> CLLocation? {
        guard let lat = message[WatchPayload.latKey] as? Double, let lon = message[WatchPayload.lonKey] as? Double,
              let acc = message[WatchPayload.accuracyKey] as? Double, acc >= 0, acc < 200 else { return nil }
        return CLLocation(coordinate: CLLocationCoordinate2D(latitude: lat, longitude: lon), altitude: 0,
                          horizontalAccuracy: acc, verticalAccuracy: -1, timestamp: .now)
    }
}
