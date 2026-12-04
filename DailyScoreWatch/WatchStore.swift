// DailyScoreWatch/WatchStore.swift
// 手表端数据：显示手机推来的今天摘要；签到 / 完成发给手机处理。
// - 手机在身边（reachable）：sendMessage，手机处理完立刻回传新摘要
// - 不在身边：transferUserInfo 排队，连上后手机再处理；手表上先显示「已提交，等待手机」
// - 最近一次摘要存在本地，离线也能看
import Foundation
import Observation
import WatchConnectivity
import CoreLocation

@MainActor
@Observable
final class WatchStore: NSObject {
    private(set) var payload: WatchPayload?
    /// 已在手表上点过、还没收到手机确认的项目
    private(set) var pending: Set<String> = []
    private(set) var lastError: String?
    private(set) var reachable = false

    private let cacheKey = "watch.payload"
    private var session: WCSession? { WCSession.isSupported() ? WCSession.default : nil }
    private let locator = WatchLocator()

    override init() {
        super.init()
        if let data = UserDefaults.standard.data(forKey: cacheKey) {
            payload = try? WatchPayload.decode(data)
        }
    }

    func activate() {
        guard let session, session.delegate == nil else { return }
        session.delegate = self
        session.activate()
    }

    // MARK: 动作

    /// 签到或完成。先拿一次手表定位（最多 8 秒），再发给手机。
    func complete(_ item: WatchPayload.Item) async {
        guard case .available = item.actionState(now: .now), !pending.contains(item.id) else { return }
        pending.insert(item.id)
        lastError = nil
        var message: [String: Any] = [
            WatchPayload.actionKey: WatchPayload.Action.complete.rawValue,
            WatchPayload.itemKey: item.id,
            WatchPayload.sentAtKey: Date.now.timeIntervalSince1970,
        ]
        if let location = await locator.oneShot() {
            message[WatchPayload.latKey] = location.coordinate.latitude
            message[WatchPayload.lonKey] = location.coordinate.longitude
            message[WatchPayload.accuracyKey] = location.horizontalAccuracy
        }
        send(message)
    }

    /// 请求手机发最新摘要（打开 App、下拉时）
    func refresh() {
        guard let session, session.activationState == .activated else { return }
        if let data = session.receivedApplicationContext[WatchPayload.contextKey] as? Data { apply(data) }
        guard session.isReachable else { return }
        send([WatchPayload.actionKey: WatchPayload.Action.refresh.rawValue])
    }

    private func send(_ message: [String: Any]) {
        guard let session, session.activationState == .activated else {
            lastError = "还没连上 iPhone"
            return
        }
        guard session.isReachable else {
            if message[WatchPayload.actionKey] as? String == WatchPayload.Action.complete.rawValue {
                session.transferUserInfo(message)   // 排队，手机连上后处理
            }
            return
        }
        let box = MessageBox(value: message)
        let isComplete = message[WatchPayload.actionKey] as? String == WatchPayload.Action.complete.rawValue
        session.sendMessage(message, replyHandler: { reply in
            let data = reply[WatchPayload.contextKey] as? Data
            Task { @MainActor in if let data { self.apply(data) } }
        }, errorHandler: { error in
            let text = error.localizedDescription
            Task { @MainActor in
                // 即时消息失败就改成排队发送，不丢掉这次打卡
                if isComplete {
                    self.session?.transferUserInfo(box.value)
                } else {
                    self.lastError = text
                }
            }
        })
    }

    private func apply(_ data: Data) {
        guard let new = try? WatchPayload.decode(data) else { return }
        if let old = payload, old.updatedAt > new.updatedAt { return }   // 旧消息晚到，忽略
        payload = new
        pending.subtract(new.items.filter { $0.done || $0.skipped }.map(\.id))
        UserDefaults.standard.set(data, forKey: cacheKey)
    }
}

extension WatchStore: WCSessionDelegate {
    nonisolated func session(_ session: WCSession, activationDidCompleteWith state: WCSessionActivationState,
                             error: Error?) {
        let reachable = session.isReachable
        Task { @MainActor in
            self.reachable = reachable
            self.refresh()
        }
    }

    nonisolated func sessionReachabilityDidChange(_ session: WCSession) {
        let reachable = session.isReachable
        Task { @MainActor in
            self.reachable = reachable
            if reachable { self.refresh() }
        }
    }

    nonisolated func session(_ session: WCSession, didReceiveApplicationContext context: [String: Any]) {
        let data = context[WatchPayload.contextKey] as? Data
        Task { @MainActor in if let data { self.apply(data) } }
    }
}

/// [String: Any] 不是 Sendable，包一层带进回调（只读）
private struct MessageBox: @unchecked Sendable {
    let value: [String: Any]
}

// MARK: - 一次性定位

/// 手表打卡时取一次位置（手机 App 在后台拿不到定位，用手表的 GPS）。拿不到就返回 nil，由手机自己再试。
@MainActor
final class WatchLocator {
    func oneShot(timeout: Duration = .seconds(8)) async -> CLLocation? {
        let manager = CLLocationManager()
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        let session = CLServiceSession(authorization: .whenInUse)
        defer { session.invalidate() }
        return await withTaskGroup(of: CLLocation?.self) { group in
            group.addTask {
                do {
                    for try await update in CLLocationUpdate.liveUpdates() {
                        if let location = update.location, location.horizontalAccuracy >= 0,
                           location.horizontalAccuracy < 200 { return location }
                        if update.authorizationDenied || update.authorizationRestricted { return nil }
                    }
                } catch {}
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
}
