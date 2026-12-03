package com.mealbooker.app.actions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookingPlannerTest {

    @Test
    fun `normalizeDigits converts Arabic-Indic and Persian digits`() {
        assertEquals("0123456789", BookingPlanner.normalizeDigits("٠١٢٣٤٥٦٧٨٩"))
        assertEquals("2026-12-06", BookingPlanner.normalizeDigits("۲۰۲۶-۱۲-۰۶"))
    }

    @Test
    fun `restaurantsMatch handles Arabic normalization and rejects different residence numbers`() {
        assertTrue(
            BookingPlanner.restaurantsMatch(
                "المجمع الجامعي زرزارة",
                "المجمع الجامعي زرزارة"
            )
        )
        assertTrue(
            BookingPlanner.restaurantsMatch(
                "الإقامة الجامعية عين الباي 15",
                "الاقامه الجامعيه عين الباي ١٥"
            )
        )
        assertFalse(
            BookingPlanner.restaurantsMatch(
                "الاقامة الجامعية عين الباي 15",
                "الاقامة الجامعية عين الباي 14"
            )
        )
        assertFalse(BookingPlanner.restaurantsMatch("", "المجمع الجامعي زرزارة"))
        assertFalse(BookingPlanner.restaurantsMatch("مطعم", "مطعم آخر كبير"))
    }

    @Test
    fun `ticketMatchesDate matches ISO Arabic French and English dates accurately`() {
        assertTrue(BookingPlanner.ticketMatchesDate("2026-12-06", "2026-12-06", 6, 12))
        assertTrue(BookingPlanner.ticketMatchesDate("الأحد 6 ديسمبر", "2026-12-06", 6, 12))
        assertTrue(BookingPlanner.ticketMatchesDate("الأحد ٠٦ ديسمبر", "2026-12-06", 6, 12))
        assertTrue(BookingPlanner.ticketMatchesDate("Dimanche 6 déc.", "2026-12-06", 6, 12))
        assertTrue(BookingPlanner.ticketMatchesDate("Sun, Dec 6", "2026-12-06", 6, 12))

        assertFalse(BookingPlanner.ticketMatchesDate("6 نوفمبر", "2026-12-06", 6, 12))
        assertFalse(BookingPlanner.ticketMatchesDate("الخميس 3 ديسمبر", "2026-12-06", 6, 12))
    }
}
