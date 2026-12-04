// DailyScore/Services/DSFocusActivity.swift
// 专注计时的实时活动：开始 / 更新 / 结束。锁屏与灵动岛由小组件渲染。
@preconcurrency import ActivityKit
import Foundation

@MainActor
enum DSFocusActivity {
    private static var current: Activity<DSFocusAttributes>?

    /// 开始专注：预计结束 = 现在 + (预计分钟×60 − 已专注秒数)。
    static func start(item: PlannedItem, now: Date = .now) async {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return }

        // 同时只保留一个专注活动。
        if let existing = current {
            await existing.end(nil, dismissalPolicy: .immediate)
            current = nil
        }
        for activity in Activity<DSFocusAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }

        let estimatedSeconds = max(item.estMinutes ?? 60, 1) * 60
        let remaining = max(estimatedSeconds - item.focusSeconds, 60)
        let state = DSFocusAttributes.ContentState(
            startedAt: now,
            targetEnd: now.addingTimeInterval(TimeInterval(remaining)),
            accumulatedSeconds: item.focusSeconds
        )
        let attributes = DSFocusAttributes(title: item.title, track: item.track)

        do {
            current = try Activity.request(
                attributes: attributes,
                content: ActivityContent(state: state, staleDate: state.targetEnd),
                pushType: nil
            )
        } catch {
            current = nil
        }
    }

    /// 计时进行中刷新（例如调整预计时长后）。
    static func update(item: PlannedItem, now: Date = .now) async {
        guard let current else { return }
        let estimatedSeconds = max(item.estMinutes ?? 60, 1) * 60
        let remaining = max(estimatedSeconds - item.focusSeconds, 60)
        let state = DSFocusAttributes.ContentState(
            startedAt: now,
            targetEnd: now.addingTimeInterval(TimeInterval(remaining)),
            accumulatedSeconds: item.focusSeconds
        )
        await current.update(ActivityContent(state: state, staleDate: state.targetEnd))
    }

    /// 结束专注：立即从锁屏/灵动岛移除。
    static func end(item: PlannedItem) async {
        if let current {
            await current.end(nil, dismissalPolicy: .immediate)
            self.current = nil
        }
        for activity in Activity<DSFocusAttributes>.activities {
            await activity.end(nil, dismissalPolicy: .immediate)
        }
    }
}
