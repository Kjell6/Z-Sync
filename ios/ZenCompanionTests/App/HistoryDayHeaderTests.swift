import XCTest

@testable import ZenCompanion

/// The day headers above the archive's history groups. The app is English-only,
/// so the days are too, whatever the device's language — a German device was
/// printing "Wednesday, 2. December 2026".
@MainActor
final class HistoryDayHeaderTests: XCTestCase {
    private var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Berlin")!
        return calendar
    }

    /// A Wednesday, like the day the device test caught.
    private var now: Date {
        calendar.date(from: DateComponents(year: 2026, month: 12, day: 2, hour: 12))!
    }

    private func day(_ offset: Int, hour: Int = 9) -> Date {
        let base = calendar.date(byAdding: .day, value: offset, to: calendar.startOfDay(for: now))!
        return calendar.date(byAdding: .hour, value: hour, to: base)!
    }

    func testTodayAndYesterdayAreNamed() {
        XCTAssertEqual(HistoryDayHeader.text(for: day(0), now: now, calendar: calendar), "Today")
        XCTAssertEqual(HistoryDayHeader.text(for: day(-1), now: now, calendar: calendar), "Yesterday")
        // Any hour of those days, not only the one the clock reads.
        XCTAssertEqual(HistoryDayHeader.text(for: day(0, hour: 23), now: now, calendar: calendar), "Today")
        XCTAssertEqual(HistoryDayHeader.text(for: day(-1, hour: 1), now: now, calendar: calendar), "Yesterday")
    }

    func testTheRestOfTheWeekKeepsItsWeekday() {
        XCTAssertEqual(HistoryDayHeader.text(for: day(-2), now: now, calendar: calendar), "Monday")
        XCTAssertEqual(HistoryDayHeader.text(for: day(-6), now: now, calendar: calendar), "Thursday")
    }

    func testOlderDaysCarryAnEnglishDate() {
        let older = HistoryDayHeader.text(for: day(-7), now: now, calendar: calendar)
        XCTAssertEqual(older, "Wednesday, November 25, 2026")
        // No German ordinal dot between the day and the month.
        XCTAssertFalse(older.contains(". "))
    }
}
