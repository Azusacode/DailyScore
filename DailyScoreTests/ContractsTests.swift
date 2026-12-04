// DailyScoreTests/ContractsTests.swift
import Testing
import Foundation
@testable import DailyScore

struct ContractsTests {
    @Test func defaultRulesSumTo100() {
        let rules = ScoringRules.default
        #expect(rules.morningMax + rules.sleepMax + rules.tasksMax == 100)
    }

    @Test func itemKindsStable() {
        #expect(ItemKind.allCases.count == 8)
    }
}
