package com.mealbooker.app.data.pref

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class SecurePreferencesAlternatingTest {

    private fun cal(year: Int, month1Based: Int, day: Int): Calendar =
        Calendar.getInstance().apply {
            clear()
            set(year, month1Based - 1, day, 12, 0, 0)
        }

    @Test
    fun `nextBookableDateForDayOfWeek advances to next week when today equals or passes day`() {
        // 2026-12-06 is Sunday, 2026-12-09 is Wednesday, 2026-12-10 is Thursday
        val monDec7 = cal(2026, 12, 7)
        val wedDec9 = cal(2026, 12, 9)
        val thuDec10 = cal(2026, 12, 10)

        // Before Wednesday (Monday -> Wednesday Dec 9 in same week)
        val nextFromMon = SecurePreferences.nextBookableDateForDayOfWeek(Calendar.WEDNESDAY, monDec7)
        assertEquals(9, nextFromMon.get(Calendar.DAY_OF_MONTH))
        assertEquals(SecurePreferences.sundayWeekIndex(wedDec9), SecurePreferences.sundayWeekIndex(nextFromMon))

        // On Wednesday -> jumps +7 days to Wednesday Dec 16 (next week)
        val nextFromWed = SecurePreferences.nextBookableDateForDayOfWeek(Calendar.WEDNESDAY, wedDec9)
        assertEquals(16, nextFromWed.get(Calendar.DAY_OF_MONTH))
        assertEquals(SecurePreferences.sundayWeekIndex(wedDec9) + 1L, SecurePreferences.sundayWeekIndex(nextFromWed))

        // After Wednesday (Thursday -> Wednesday Dec 16 in next week)
        val nextFromThu = SecurePreferences.nextBookableDateForDayOfWeek(Calendar.WEDNESDAY, thuDec10)
        assertEquals(16, nextFromThu.get(Calendar.DAY_OF_MONTH))
        assertEquals(SecurePreferences.sundayWeekIndex(thuDec10) + 1L, SecurePreferences.sundayWeekIndex(nextFromThu))
    }

    @Test
    fun `alternating restaurant flips green to 2nd once target day arrives or passes`() {
        // Week 1 starts Sunday 2026-12-06; Wednesday is 2026-12-09
        val monWeek1 = cal(2026, 12, 7)
        val tueWeek1 = cal(2026, 12, 8)
        val wedWeek1 = cal(2026, 12, 9)
        val thuWeek1 = cal(2026, 12, 10)
        val wedWeek2 = cal(2026, 12, 16)
        val tueWeek2 = cal(2026, 12, 15)

        val anchorWeek1 = SecurePreferences.nextBookableWeekIndex(Calendar.WEDNESDAY, monWeek1)
        val cfg = SecurePreferences.AlternatingRestaurantConfig(
            enabled = true,
            alternateRestaurant = "Residence B",
            anchorWeekIndex = anchorWeek1
        )

        // Before Wednesday (Mon/Tue Week 1): Restaurant #1 is green (false = primary active)
        assertFalse(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.WEDNESDAY, monWeek1))
        assertFalse(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.WEDNESDAY, tueWeek1))

        // On or after Wednesday in Week 1: next bookable Wednesday is Week 2 -> Restaurant #2 is green!
        assertTrue(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.WEDNESDAY, wedWeek1))
        assertTrue(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.WEDNESDAY, thuWeek1))
        assertTrue(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.WEDNESDAY, tueWeek2))

        // On Wednesday of Week 2: next bookable Wednesday is Week 3 -> flips back to Restaurant #1!
        assertFalse(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.WEDNESDAY, wedWeek2))
    }

    @Test
    fun `editing on or after day re-anchors so Restaurant 1 is green for next occurrence`() {
        // Today is Thursday 2026-12-10, user edits Monday (already passed this week)
        val thuWeek1 = cal(2026, 12, 10)
        val nextMonday = cal(2026, 12, 14)

        val newAnchor = SecurePreferences.nextBookableWeekIndex(Calendar.MONDAY, thuWeek1)
        val cfg = SecurePreferences.AlternatingRestaurantConfig(
            enabled = true,
            alternateRestaurant = "Residence B",
            anchorWeekIndex = newAnchor
        )

        // Immediately after edit: Restaurant #1 is green AND actual booking on Dec 14 uses Restaurant #1
        assertFalse(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.MONDAY, thuWeek1))
        assertFalse(SecurePreferences.isAlternateActiveForWeek(cfg, nextMonday))

        // On Monday Dec 14 itself, next bookable Monday becomes Dec 21 -> flips green to Restaurant #2
        assertTrue(SecurePreferences.isAlternateActiveForNextBooking(cfg, Calendar.MONDAY, nextMonday))
    }
}
