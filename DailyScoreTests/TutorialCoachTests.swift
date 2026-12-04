// DailyScoreTests/TutorialCoachTests.swift
import Testing
import Foundation
@testable import DailyScore

@MainActor
struct TutorialCoachTests {
    private func makeDefaults() -> UserDefaults {
        let suite = "DSTutorialCoachTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        return defaults
    }

    @Test func followsStepOrder() {
        let defaults = makeDefaults()
        let coach = DSTutorialCoach(defaults: defaults)

        #expect(coach.startIfNeeded())
        #expect(coach.step == .welcome)
        #expect(coach.isActive)

        coach.welcomeAcknowledged()
        #expect(coach.step == .tapAdd)

        coach.tapAddButton()
        #expect(coach.step == .editForm)

        coach.formSaved()
        #expect(coach.step == .card)

        coach.cardAcknowledged()
        #expect(coach.step == .delete)

        coach.didDeleteGuideItem()
        #expect(coach.step == .rules)

        coach.finish()
        #expect(!coach.isActive)
        #expect(coach.isDone)
        #expect(defaults.bool(forKey: DSTutorial.doneKey))
    }

    @Test func secondStartDoesNothingWhenDone() {
        let defaults = makeDefaults()
        defaults.set(true, forKey: DSTutorial.doneKey)
        let coach = DSTutorialCoach(defaults: defaults)
        #expect(!coach.startIfNeeded())
        #expect(!coach.isActive)
    }

    @Test func cancelReturnsToAddStep() {
        let defaults = makeDefaults()
        let coach = DSTutorialCoach(defaults: defaults)
        coach.startIfNeeded()
        coach.welcomeAcknowledged()
        coach.tapAddButton()
        coach.formCancelled()
        #expect(coach.step == .tapAdd)
        #expect(coach.isActive)
    }

    @Test func skipCleansUpAndWritesDone() {
        let defaults = makeDefaults()
        let coach = DSTutorialCoach(defaults: defaults)
        var cleaned = 0
        coach.onCleanup = {
            cleaned += 1
            return 1
        }
        coach.startIfNeeded()
        coach.skip()

        #expect(cleaned == 1)
        #expect(!coach.isActive)
        #expect(defaults.bool(forKey: DSTutorial.doneKey))
    }

    @Test func restartReturnsToWelcome() {
        let defaults = makeDefaults()
        defaults.set(true, forKey: DSTutorial.doneKey)
        let coach = DSTutorialCoach(defaults: defaults)

        coach.restart()
        #expect(coach.isActive)
        #expect(coach.step == .welcome)
        #expect(!defaults.bool(forKey: DSTutorial.doneKey))
    }

    @Test func launchCleanupOnlyWhenInactive() {
        let defaults = makeDefaults()
        let coach = DSTutorialCoach(defaults: defaults)
        var cleaned = 0
        coach.onCleanup = {
            cleaned += 1
            return 0
        }

        coach.cleanupOnLaunch()
        #expect(cleaned == 1)

        coach.startIfNeeded()
        coach.cleanupOnLaunch()
        #expect(cleaned == 1)
    }
}

// MARK: - 评分规则之后的说明页

@MainActor
struct TutorialGuideTests {
    @Test func guideOrderWithIELTS() {
        let guide = DSTutorialGuide()
        let pages = DSTutorialPages.pages(hasIelts: true)

        #expect(pages == [
            .welcome, .tapAdd, .editForm, .card, .delete, .rules,
            .calendar, .sparkle, .ielts
        ])
        #expect(guide.totalPages(hasIelts: true) == 9)
        #expect(guide.pageIndex(of: .rules, hasIelts: true) == 5)
        #expect(guide.pageIndex(of: .ielts, hasIelts: true) == 8)

        // 前 6 步仍和 DSTutorialCoach 一一对应
        #expect(guide.page(for: .welcome, hasIelts: true) == .welcome)
        #expect(guide.page(for: .tapAdd, hasIelts: true) == .tapAdd)
        #expect(guide.page(for: .editForm, hasIelts: true) == .editForm)
        #expect(guide.page(for: .card, hasIelts: true) == .card)
        #expect(guide.page(for: .delete, hasIelts: true) == .delete)

        // 评分规则 → 日历 → ✨ → 英语单词 → 结束
        #expect(guide.page(for: .rules, hasIelts: true) == .rules)
        #expect(guide.advanceFromRules(hasIelts: true))
        #expect(guide.page(for: .rules, hasIelts: true) == .calendar)
        #expect(guide.advanceFromRules(hasIelts: true))
        #expect(guide.page(for: .rules, hasIelts: true) == .sparkle)
        #expect(guide.advanceFromRules(hasIelts: true))
        #expect(guide.page(for: .rules, hasIelts: true) == .ielts)
        #expect(!guide.advanceFromRules(hasIelts: true))
        #expect(guide.page(for: .rules, hasIelts: true) == .ielts)
    }

    @Test func guideHidesIELTSPageWhenNoPlan() {
        let guide = DSTutorialGuide()
        #expect(DSTutorialPages.pages(hasIelts: false) == [
            .welcome, .tapAdd, .editForm, .card, .delete, .rules,
            .calendar, .sparkle
        ])
        #expect(guide.totalPages(hasIelts: false) == 8)

        #expect(guide.page(for: .rules, hasIelts: false) == .rules)
        #expect(guide.advanceFromRules(hasIelts: false))
        #expect(guide.page(for: .rules, hasIelts: false) == .calendar)
        #expect(guide.advanceFromRules(hasIelts: false))
        #expect(guide.page(for: .rules, hasIelts: false) == .sparkle)
        #expect(!guide.advanceFromRules(hasIelts: false))
        #expect(guide.page(for: .rules, hasIelts: false) == .sparkle)
    }

    @Test func guideResetReturnsToRulesPage() {
        let guide = DSTutorialGuide()
        #expect(guide.advanceFromRules(hasIelts: true))
        #expect(guide.advanceFromRules(hasIelts: true))
        #expect(guide.advanceFromRules(hasIelts: true))
        #expect(guide.page(for: .rules, hasIelts: true) == .ielts)

        guide.reset()
        #expect(guide.page(for: .rules, hasIelts: true) == .rules)
        #expect(guide.pageIndex(of: .rules, hasIelts: true) == 5)
    }
}
