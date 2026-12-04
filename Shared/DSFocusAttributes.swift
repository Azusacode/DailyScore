// Shared/DSFocusAttributes.swift
// 专注计时的实时活动数据（App 与小组件共用）。
@preconcurrency import ActivityKit
import Foundation

struct DSFocusAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        /// 本次计时开始的那一刻（用于倒计时与进度条）。
        var startedAt: Date
        /// 预计结束的时刻。
        var targetEnd: Date
        /// 之前累计的秒数（重新开始时带入）。
        var accumulatedSeconds: Int
    }

    /// 任务名。
    var title: String
    /// 学习线，例如 "jt"；非学习任务为 nil。
    var track: String?
}
