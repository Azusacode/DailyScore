// DailyScoreTests/MonthCellStyleTests.swift
// 月视图格子底色：考试 > 假日 > 课程，有打工就拼橙色；只有打工整格橙色。
import Testing
import Foundation
@testable import DailyScore

struct MonthCellStyleTests {
    @Test func emptyDayHasNoBackground() {
        let style = DSMonthCellStyle.style(for: DSDayMark())
        #expect(style.colors.isEmpty)
        #expect(!style.isSplit)
    }

    @Test func examBeatsHolidayAndClasses() {
        var mark = DSDayMark()
        mark.classes = true
        #expect(DSMonthCellStyle.style(for: mark).colors == [.classes])

        mark.holiday = true
        #expect(DSMonthCellStyle.style(for: mark).colors == [.holiday])

        mark.exam = true
        #expect(DSMonthCellStyle.style(for: mark).colors == [.exam])
    }

    @Test func workSplitsWithMainColor() {
        var mark = DSDayMark()
        mark.holiday = true
        mark.work = true
        let style = DSMonthCellStyle.style(for: mark)
        #expect(style.colors == [.holiday, .work])
        #expect(style.isSplit)
    }

    @Test func workOnlyFillsWholeCell() {
        var mark = DSDayMark()
        mark.work = true
        let style = DSMonthCellStyle.style(for: mark)
        #expect(style.colors == [.work])
        #expect(!style.isSplit)
    }

    @Test func examAndWorkStillExamsColorFirst() {
        var mark = DSDayMark()
        mark.exam = true
        mark.holiday = true
        mark.classes = true
        mark.work = true
        #expect(DSMonthCellStyle.style(for: mark).colors == [.exam, .work])
    }

    @Test func legendHasFourColorsInOrder() {
        #expect(DSMonthColor.allCases == [.holiday, .classes, .exam, .work])
    }
}
