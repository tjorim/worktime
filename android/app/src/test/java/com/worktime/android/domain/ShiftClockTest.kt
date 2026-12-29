package com.worktime.android.domain

import com.worktime.android.data.repository.shiftDay
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShiftClockTest {
    private fun roster(vararg days: Pair<String, String>) =
        days.associate { (date, code) -> LocalDate.parse(date).let { it to shiftDay(it, code) } }

    @Test
    fun aNightShiftStillRunningAfterMidnightWinsOverTheNewDay() {
        val shifts = roster("2026-05-26" to "N", "2026-05-27" to "O")

        val before = shiftAt(shifts, LocalDateTime.parse("2026-05-27T06:59"))
        val after = shiftAt(shifts, LocalDateTime.parse("2026-05-27T07:00"))

        assertEquals("2026-05-26" to ShiftPhase.Working, before?.let { it.shift.day.date to it.phase })
        assertEquals("2026-05-27" to ShiftPhase.Off, after?.let { it.shift.day.date to it.phase })
    }

    @Test
    fun phasesFollowTheShiftHours() {
        val shifts = roster("2026-05-26" to "M")
        fun phaseAt(time: String) = shiftAt(shifts, LocalDateTime.parse("2026-05-26T$time"))?.phase

        assertEquals(ShiftPhase.Upcoming, phaseAt("06:59"))
        assertEquals(ShiftPhase.Working, phaseAt("07:00"))
        assertEquals(ShiftPhase.Ended, phaseAt("15:00"))
    }

    @Test
    fun nextShiftSkipsDaysOffAndTheCurrentShift() {
        val shifts = roster("2026-05-26" to "M", "2026-05-27" to "O", "2026-05-28" to "N")
        val now = LocalDateTime.parse("2026-05-26T05:00")
        val current = shiftAt(shifts, now)?.shift

        assertEquals("2026-05-28", nextShiftAfter(shifts, now, current)?.day?.date)
        assertNull(nextShiftAfter(roster("2026-05-26" to "M"), now, current))
    }

    @Test
    fun anUnknownDayHasNoShift() {
        assertNull(shiftAt(emptyMap(), LocalDateTime.parse("2026-05-26T05:00")))
    }
}
