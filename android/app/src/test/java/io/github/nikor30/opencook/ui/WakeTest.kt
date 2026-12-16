package io.github.nikor30.opencook.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class WakeTest {
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        Calendar.getInstance().apply { set(year, month - 1, day, hour, minute, 0) }

    @Test
    fun comesOnOnlyAtTheMinuteOnChosenDays() {
        val weekdays = 0b0011111
        val monday = at(2026, 12, 14, 6, 30)
        assertTrue(wakeDue(true, 6 * 60 + 30, weekdays, monday))
        assertFalse(wakeDue(false, 6 * 60 + 30, weekdays, monday)) // switched off
        assertFalse(wakeDue(true, 6 * 60 + 31, weekdays, monday)) // another minute
        assertFalse(wakeDue(true, 6 * 60 + 30, weekdays, at(2026, 12, 20, 6, 30))) // Sunday
        assertTrue(wakeDue(true, 6 * 60 + 30, 1 shl 6, at(2026, 12, 20, 6, 30))) // only Sunday
    }
}
