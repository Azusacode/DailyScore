// DailyScoreTests/PlannerSnapshotTests.swift
import Testing
import Foundation
@testable import DailyScore

struct PlannerSnapshotTests {
    @Test func minimalSnapshotDecodes() throws {
        let snapshot = try PlannerSnapshot.load(from: Data(#"{"version":4}"#.utf8))
        #expect(snapshot.version == 4)
        #expect(snapshot.weeks.isEmpty)
        #expect(snapshot.events.isEmpty)
        #expect(snapshot.reviews == .null)
        #expect(snapshot.validate().isEmpty)
    }

    @Test func missingFieldsUseDefaults() throws {
        let json = #"""
        {
          "version": 4,
          "weeks": {
            "2026-11-30": {
              "rows": [
                { "id": "r-1", "start": "09:00", "cells": ["数学"], "tags": ["blue"] }
              ]
            }
          },
          "customTasks": [ { "title": "写报告" } ]
        }
        """#
        let snapshot = try PlannerSnapshot.load(from: Data(json.utf8))
        let week = try #require(snapshot.weeks["2026-11-30"])
        #expect(week.note.isEmpty)
        let row = try #require(week.rows.first)
        #expect(row.id == "r-1")
        #expect(row.end.isEmpty)
        #expect(row.done.isEmpty)
        let task = try #require(snapshot.customTasks.first)
        #expect(task.id.isEmpty)
        #expect(task.est == 0)
        #expect(task.weight == 0)
        #expect(task.start == nil)
        #expect(task.goal == false)
        #expect(snapshot.template == nil)
        #expect(snapshot.ielts == nil)
    }

    @Test func unsupportedVersionThrows() {
        #expect(throws: DSSnapshotError.unsupportedVersion(3)) {
            try PlannerSnapshot.load(from: Data(#"{"version":3}"#.utf8))
        }
    }

    @Test func shortCellsAreReported() throws {
        let json = #"""
        {
          "version": 4,
          "weeks": {
            "2026-12-07": {
              "rows": [
                { "id": "r-bad", "start": "09:00", "end": "10:30",
                  "cells": ["A", "B", "C"], "tags": ["", "", ""],
                  "done": [false, false, false] }
              ]
            }
          }
        }
        """#
        let snapshot = try PlannerSnapshot.load(from: Data(json.utf8))
        let issues = snapshot.validate()
        #expect(issues.contains { $0.contains("cells 有 3 个，应为 7 个") })
        #expect(issues.contains { $0.contains("tags 有 3 个，应为 7 个") })
        #expect(issues.contains { $0.contains("done 有 3 个，应为 7 个") })
    }

    @Test func badDateAndTimeAreReported() throws {
        let json = #"""
        {
          "version": 4,
          "events": [ { "id": "e1", "date": "2026-13-40", "time": "9:00", "title": "考试" } ],
          "checkins": { "2026/12/03": true }
        }
        """#
        let snapshot = try PlannerSnapshot.load(from: Data(json.utf8))
        let issues = snapshot.validate()
        #expect(issues.contains { $0.contains("date「2026-13-40」格式不对") })
        #expect(issues.contains { $0.contains("time「9:00」格式不对") })
        #expect(issues.contains { $0.contains("checkins 的日期「2026/12/03」格式不对") })
    }

    @Test func bundledSnapshotDecodesAndValidates() throws {
        let bridge = try PlannerBridge.load()
        let snapshot = try PlannerSnapshot.load(from: bridge.snapshot)
        #expect(snapshot.version == 4)
        #expect(snapshot.weeks.isEmpty)
        #expect(snapshot.rules.isEmpty)
        #expect(snapshot.validate().isEmpty, "内置快照不应有校验问题：\(snapshot.validate())")
    }
}
