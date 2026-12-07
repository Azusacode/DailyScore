// DailyScore/Services/NotificationActions.swift
// 提醒通知上的「签到 / 完成」按钮。iPhone 的通知会转到配对的 Apple Watch，所以在手表上也能直接点。
// 点按钮不打开 App：系统在后台唤醒手机 App，按手机的规则打卡（和手表 App、手机上点按钮走同一条路），
// 不在可操作时间内（开始前 15 分钟以前、签到已过结束时间）就不处理，并发一条说明。
import Foundation
import UserNotifications

enum DSNotificationActions {
    static let checkInCategory = "ds.item.checkin"
    static let completeCategory = "ds.item.complete"
    static let checkInAction = "ds.action.checkin"
    static let completeAction = "ds.action.complete"
    static let itemKey = "itemId"

    /// 课程 / 考试 / 自习要到场签到，其他是完成
    static func category(for kind: ItemKind) -> String {
        switch kind {
        case .classSession, .exam, .studySlot: return checkInCategory
        default: return completeCategory
        }
    }

    static var categories: Set<UNNotificationCategory> {
        [
            UNNotificationCategory(
                identifier: checkInCategory,
                actions: [UNNotificationAction(identifier: checkInAction, title: "签到",
                                               options: [], icon: UNNotificationActionIcon(systemImageName: "checkmark.circle"))],
                intentIdentifiers: []),
            UNNotificationCategory(
                identifier: completeCategory,
                actions: [UNNotificationAction(identifier: completeAction, title: "完成",
                                               options: [], icon: UNNotificationActionIcon(systemImageName: "checkmark"))],
                intentIdentifiers: []),
        ]
    }
}

/// 通知代理：App 启动时（App.init）设置，后台被按钮唤醒时也能处理。
@MainActor
final class NotificationActionHandler: NSObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationActionHandler()

    func activate() {
        let center = UNUserNotificationCenter.current()
        center.setNotificationCategories(DSNotificationActions.categories)
        center.delegate = self
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                            didReceive response: UNNotificationResponse) async {
        let action = response.actionIdentifier
        guard action == DSNotificationActions.checkInAction || action == DSNotificationActions.completeAction,
              let itemId = response.notification.request.content.userInfo[DSNotificationActions.itemKey] as? String
        else { return }
        await handle(itemId: itemId)
    }

    /// App 在前台时也照常显示提醒（之前前台不显示）；免打扰期间只进通知列表，不弹横幅、不出声
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter,
                                            willPresent notification: UNNotification)
        async -> UNNotificationPresentationOptions {
        DSQuietMode.isQuietNow() ? [.list] : [.banner, .list, .sound]
    }

    private func handle(itemId: String) async {
        guard let data = await WatchSync.shared.handle(action: .complete, itemId: itemId, location: nil),
              let payload = try? WatchPayload.decode(data),
              let item = payload.items.first(where: { $0.id == itemId }) else { return }
        guard !item.done else { return }   // 成功：打卡本身会取消这一项剩下的提醒
        // 没有打上：告诉用户原因（例如还没到时间、签到已截止）
        let reason: String
        switch item.actionState(now: .now) {
        case .notYet(let from): reason = "\(from.formatted(date: .omitted, time: .shortened)) 起才能\(item.actionTitle)。"
        case .closed: reason = "签到已截止。"
        case .skipped: reason = "这一项已放弃。"
        default: reason = "请打开 DailyScore 再试一次。"
        }
        let content = UNMutableNotificationContent()
        content.title = "「\(item.title)」没有\(item.actionTitle)"
        content.body = reason
        if DSQuietMode.isQuietNow() { content.interruptionLevel = .passive }
        try? await UNUserNotificationCenter.current()
            .add(UNNotificationRequest(identifier: "ds.actionResult.\(itemId)", content: content, trigger: nil))
    }
}
