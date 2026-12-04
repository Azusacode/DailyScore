// DailyScore/Services/ReminderLab.swift
// 第 0 天验证用：免费账号下三层强提醒分别能否工作。验证完后保留为设置页里的「提醒自检」。
import Foundation
import UserNotifications
import AlarmKit
import SwiftUI

struct DSLabMetadata: AlarmMetadata {}

@MainActor
enum ReminderLab {

    // MARK: ① AlarmKit

    static func alarmAuthorization() async -> String {
        let manager = AlarmManager.shared
        do {
            let state = try await manager.requestAuthorization()
            return describe(state)
        } catch {
            return "授权失败：\(error.localizedDescription)"
        }
    }

    static func describe(_ state: AlarmManager.AuthorizationState) -> String {
        switch state {
        case .authorized: return "已授权"
        case .denied: return "已拒绝（去 设置 → DailyScore 打开）"
        case .notDetermined: return "未决定"
        @unknown default: return "未知状态"
        }
    }

    static func scheduleAlarm(after seconds: TimeInterval) async -> String {
        let fire = Date.now.addingTimeInterval(seconds)
        let alert = AlarmPresentation.Alert(
            title: "DailyScore 测试闹钟",
            stopButton: AlarmButton(text: "停止", textColor: .white, systemImageName: "stop.fill")
        )
        let attributes = AlarmAttributes<DSLabMetadata>(
            presentation: AlarmPresentation(alert: alert),
            tintColor: .red
        )
        let config = AlarmManager.AlarmConfiguration<DSLabMetadata>(
            schedule: .fixed(fire),
            attributes: attributes
        )
        do {
            _ = try await AlarmManager.shared.schedule(id: UUID(), configuration: config)
            return "已预约闹钟：\(fire.formatted(date: .omitted, time: .standard))"
        } catch {
            return "闹钟预约失败：\(error.localizedDescription)"
        }
    }

    // MARK: ②③ 通知

    static func notificationAuthorization() async -> String {
        let center = UNUserNotificationCenter.current()
        do {
            let ok = try await center.requestAuthorization(options: [.alert, .sound, .badge])
            let settings = await center.notificationSettings()
            let ts = settings.timeSensitiveSetting == .enabled ? "可用" : "不可用（缺少权限或被关闭）"
            return (ok ? "通知已授权" : "通知被拒绝") + "；时效性通知：\(ts)"
        } catch {
            return "通知授权失败：\(error.localizedDescription)"
        }
    }

    static func scheduleNotification(after seconds: TimeInterval, timeSensitive: Bool) async -> String {
        let content = UNMutableNotificationContent()
        content.title = timeSensitive ? "时效性通知测试" : "普通通知测试"
        content.body = "如果开着勿扰模式也看到了这条，说明这一层可用。"
        content.sound = .default
        content.interruptionLevel = timeSensitive ? .timeSensitive : .active
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: seconds, repeats: false)
        let request = UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: trigger)
        do {
            try await UNUserNotificationCenter.current().add(request)
            return "已预约\(timeSensitive ? "时效性" : "普通")通知（\(Int(seconds)) 秒后）"
        } catch {
            return "通知预约失败：\(error.localizedDescription)"
        }
    }
}
