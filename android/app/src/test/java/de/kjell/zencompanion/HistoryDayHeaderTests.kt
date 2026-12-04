package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.HistoryDayHeader
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The day headers above the archive's history groups. The app is English-only,
 * so the days are too, whatever the device's language — a German device would
 * otherwise print "Mittwoch, 2. Dezember 2026".
 */
class HistoryDayHeaderTests {
    private val calendar: Calendar = Calendar.getInstance(
        TimeZone.getTimeZone("Europe/Berlin"),
        Locale.ENGLISH,
    )

    /** A Wednesday, like the day the iOS device test caught. */
    private val now: Long
        get() = at(year = 2026, month = 12, day = 2, hour = 12)

    private fun at(year: Int, month: Int, day: Int, hour: Int): Long {
        calendar.clear()
        calendar.set(year, month - 1, day, hour, 0, 0)
        return calendar.timeInMillis
    }

    private fun day(offset: Int, hour: Int = 9): Long {
        calendar.timeInMillis = now
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.add(Calendar.DAY_OF_YEAR, offset)
        calendar.add(Calendar.HOUR_OF_DAY, hour)
        return calendar.timeInMillis
    }

    private fun header() = HistoryDayHeader("Today", "Yesterday", calendar = calendar)

    @Test
    fun todayAndYesterdayAreNamed() {
        assertEquals("Today", header().textFor(day(0), now))
        assertEquals("Yesterday", header().textFor(day(-1), now))
        // Any hour of those days, not only the one the clock reads.
        assertEquals("Today", header().textFor(day(0, hour = 23), now))
        assertEquals("Yesterday", header().textFor(day(-1, hour = 1), now))
    }

    @Test
    fun theRestOfTheWeekKeepsItsWeekday() {
        assertEquals("Monday", header().textFor(day(-2), now))
        assertEquals("Thursday", header().textFor(day(-6), now))
    }

    @Test
    fun olderDaysCarryAnEnglishDate() {
        val older = header().textFor(day(-7), now)
        assertEquals("Wednesday, November 25, 2026", older)
        // No German ordinal dot between the day and the month.
        assertFalse(older.contains(". "))
    }

    @Test
    fun aGermanPhoneStillReadsTheDayInEnglish() {
        val default = Locale.getDefault()
        Locale.setDefault(Locale.GERMAN)
        try {
            assertEquals("Wednesday, November 25, 2026", header().textFor(day(-7), now))
        } finally {
            Locale.setDefault(default)
        }
    }
}
