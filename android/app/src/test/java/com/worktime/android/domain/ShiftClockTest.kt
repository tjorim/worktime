package com.worktime.android.domain

import com.worktime.android.data.repository.shiftDay
import com.worktime.android.data.repository.vacation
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
    fun aDayOffHasNoPhaseAndIsSkippedAsNextShift() {
        val shifts = roster("2026-05-26" to "M", "2026-05-27" to "M", "2026-05-28" to "M")
        val daysOff =
            DaysOff(
                holidays = mapOf(LocalDate.parse("2026-05-26") to "Pinksteren"),
                holidayCountry = "BE",
                timeOff = listOf(vacation("a", "2026-05-27"))
            )
        val now = LocalDateTime.parse("2026-05-26T08:00")
        val current = shiftAt(shifts, now, daysOff)

        assertEquals(ShiftPhase.Off, current?.phase)
        assertEquals("Pinksteren (Belgium)", current?.dayOff)
        assertEquals("2026-05-28", nextShiftAfter(shifts, now, current?.shift, daysOff)?.day?.date)
    }

    @Test
    fun aNightShiftBelongsToTheHolidayItRunsInto() {
        val shifts = roster("2026-05-25" to "N", "2026-05-26" to "N")
        val daysOff = DaysOff(holidays = mapOf(LocalDate.parse("2026-05-26") to "Pinksteren"))
        fun dayOffAt(time: String) = shiftAt(shifts, LocalDateTime.parse(time), daysOff)?.dayOff

        assertEquals("Pinksteren", dayOffAt("2026-05-26T03:00"))
        assertNull(dayOffAt("2026-05-26T23:30"))
    }

    @Test
    fun onlyAWholeDayOfLeaveIsADayOff() {
        val day = shiftDay(LocalDate.parse("2026-05-26"), "M")
        fun reason(type: String, flag: String) =
            DaysOff(timeOff = listOf(vacation("a", day.date).copy(entryType = type, entryFlag = flag))).reasonFor(day)

        assertEquals("Sick leave", reason("ill", "full_day"))
        assertEquals("Time off", reason("other", "full_day"))
        assertNull(reason("vacation", "half_am"))
        assertNull(reason("business", "full_day"))
        assertNull(reason("in", "full_day"))
    }

    @Test
    fun anUnknownDayHasNoShift() {
        assertNull(shiftAt(emptyMap(), LocalDateTime.parse("2026-05-26T05:00")))
    }
}
