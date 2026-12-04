// DailyScoreTests/SwipeMathTests.swift
// 滑动手感：过半吸附、过半前有阻力、甩动按速度执行。
import Testing
import CoreGraphics
@testable import DailyScore

struct SwipeMathTests {
    let w: CGFloat = 400, r: CGFloat = 84

    @Test func resistanceBeforeHalfAndSnapAfter() {
        #expect(DSSwipeMath.displayed(translation: -50, width: w, reveal: r) == -50)          // 露出按钮前跟手
        let pulled = DSSwipeMath.displayed(translation: -180, width: w, reveal: r)
        #expect(pulled > -180 && pulled < -r)                                                 // 有阻力
        #expect(DSSwipeMath.displayed(translation: -200, width: w, reveal: r) == -w)          // 过半吸到底
        #expect(DSSwipeMath.displayed(translation: 260, width: w, reveal: r) == w)
    }

    @Test func outcomes() {
        #expect(DSSwipeMath.outcome(translation: -210, predicted: -210, width: w, reveal: r) == .commit)
        #expect(DSSwipeMath.outcome(translation: -120, predicted: -600, width: w, reveal: r) == .commit)  // 快速一甩
        #expect(DSSwipeMath.outcome(translation: -120, predicted: -130, width: w, reveal: r) == .reveal)
        #expect(DSSwipeMath.outcome(translation: -20, predicted: -30, width: w, reveal: r) == .close)
        #expect(DSSwipeMath.outcome(translation: -120, predicted: 300, width: w, reveal: r) == .reveal)    // 反方向甩不执行
    }
}
