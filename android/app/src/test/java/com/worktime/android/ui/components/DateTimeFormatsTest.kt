package com.worktime.android.ui.components

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class DateTimeFormatsTest {
    private val previousLocale = Locale.getDefault()
    private val brussels = ZoneId.of("Europe/Brussels")
    private val today = LocalDate.parse("2026-12-29")

    @Before
    fun setLocale() = Locale.setDefault(Locale.UK)

    @After
    fun restoreLocale() = Locale.setDefault(previousLocale)

    @Test
    fun serverTimestampsAreShownOnTheDeviceClock() {
        assertEquals("07:56", formatInstant("2026-12-29T06:56:46.374053Z", brussels, today))
        // 23:30 UTC is already the next day in Brussels.
        assertEquals("00:30", formatInstant("2026-12-28T23:30:00Z", brussels, today))
    }

    @Test
    fun aTimestampFromAnotherDayCarriesItsDate() {
        assertEquals("Mon 28 Dec, 09:00", formatInstant("2026-12-28T08:00:00Z", brussels, today))
    }

    @Test
    fun nearbyDatesAreNamed() {
        assertEquals("Today", formatRelativeDate("2026-12-29", today))
        assertEquals("Tomorrow", formatRelativeDate("2026-12-30", today))
        assertEquals("Thu 31 Dec", formatRelativeDate("2026-12-31", today))
    }

    @Test
    fun elapsedTimeCountsPastADayAndNeverGoesNegative() {
        val start = Instant.parse("2026-12-29T08:00:00Z")

        assertEquals("1:02:03", formatElapsed(start, start.plusSeconds(3723)))
        assertEquals("25:00:00", formatElapsed(start, start.plusSeconds(90_000)))
        assertEquals("0:00:00", formatElapsed(start, start.minusSeconds(5)))
    }
}
