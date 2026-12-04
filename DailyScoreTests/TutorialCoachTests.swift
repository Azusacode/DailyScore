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
