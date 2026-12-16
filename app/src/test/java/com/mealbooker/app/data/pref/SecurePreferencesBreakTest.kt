package com.mealbooker.app.data.pref

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SecurePreferencesBreakTest {

    private fun cal(year: Int, month1Based: Int, day: Int): Calendar =
        Calendar.getInstance().apply {
            clear()
            set(year, month1Based - 1, day, 10, 0, 0)
        }

    @Test
    fun `isBreakActiveOnDate is true before return date and false on or after return date`() {
        val dec16 = cal(2026, 12, 16)
        val dec22 = cal(2026, 12, 22)
        val dec23 = cal(2026, 12, 23)
        val dec24 = cal(2026, 12, 24)
        val returnDate = "2026-12-23"

        assertTrue(SecurePreferences.isBreakActiveOnDate(returnDate, dec16))
        assertTrue(SecurePreferences.isBreakActiveOnDate(returnDate, dec22))
        assertFalse(SecurePreferences.isBreakActiveOnDate(returnDate, dec23))
        assertFalse(SecurePreferences.isBreakActiveOnDate(returnDate, dec24))
    }

    @Test
    fun `handles blank malformed dates and calculates days remaining accurately`() {
        val dec16 = cal(2026, 12, 16)
        assertFalse(SecurePreferences.isBreakActiveOnDate("", dec16))
        assertFalse(SecurePreferences.isBreakActiveOnDate("not-a-date", dec16))

        assertEquals("2026-12-23", SecurePreferences.addDaysIso(7, dec16))
        assertEquals("2026-12-31", SecurePreferences.addDaysIso(15, dec16))
        assertEquals("2027-01-15", SecurePreferences.addDaysIso(30, dec16))

        assertEquals(7, SecurePreferences.daysUntilBreakEnds("2026-12-23", dec16))
        assertEquals(0, SecurePreferences.daysUntilBreakEnds("2026-12-16", dec16))
        assertEquals(0, SecurePreferences.daysUntilBreakEnds("2026-12-10", dec16))
        assertEquals(0, SecurePreferences.daysUntilBreakEnds("", dec16))
    }
}
