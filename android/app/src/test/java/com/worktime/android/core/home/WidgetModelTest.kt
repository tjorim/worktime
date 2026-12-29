package com.worktime.android.core.home

import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.CachedTimer
import com.worktime.android.data.repository.shiftDay
import com.worktime.android.data.repository.vacation
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetModelTest {
    private val today = LocalDate.parse("2026-05-26")
    private val timer = CachedTimer("task-1", "Stand-up", "2026-05-26T08:00:00Z")
    private val plan =
        CachedPlan(
            shifts = listOf(shiftDay(today, "M"), shiftDay(today.plusDays(1), "N")),
            timeOff = emptyList(),
            holidays = emptyMap()
        )

    private fun at(time: String): LocalDateTime = LocalDateTime.parse("2026-05-26T$time")

    @Test
    fun showsTodaysShiftTheNextOneAndTheTimer() {
        val model = widgetModel(signedIn = true, plan, timer, at("08:00"))

        assertEquals("Morning", model.title)
        assertEquals("07:00–15:00", model.status)
        assertEquals("Next: tomorrow, Night 23:00–07:00", model.next)
        assertEquals("M", model.shiftCode)
        assertEquals(timer, model.timer)
    }

    @Test
    fun saysWhenTheShiftIsOver() {
        assertEquals("Ended at 15:00", widgetModel(signedIn = true, plan, null, at("16:00")).status)
    }

    @Test
    fun aPublicHolidayIsADayOffWithItsNameAndCountry() {
        val holiday = plan.copy(holidays = mapOf("$today" to "Pinksteren"), holidayCountry = "BE")
        val model = widgetModel(signedIn = true, holiday, null, at("08:00"))

        assertEquals("Day off · Pinksteren (Belgium)", model.title)
        assertEquals("", model.status)
        assertEquals("O", model.shiftCode)
        assertEquals("O", model.shiftLetter)
        assertEquals("Next: tomorrow, Night 23:00–07:00", model.next)
    }

    @Test
    fun timeOffHidesTheShiftsItCovers() {
        val away = plan.copy(timeOff = listOf(vacation("a", "$today"), vacation("b", "${today.plusDays(1)}")))
        val model = widgetModel(signedIn = true, away, null, at("08:00"))

        assertEquals("Day off · Vacation", model.title)
        assertEquals("", model.next)
    }

    @Test
    fun leaveDoesNotCountWhileTheFeatureIsOff() {
        val away = plan.copy(timeOff = listOf(vacation("a", "$today")), timeOffEnabled = false)

        assertEquals("Morning", widgetModel(signedIn = true, away, null, at("08:00")).title)
    }

    @Test
    fun halfADayOfLeaveKeepsTheShift() {
        val half = plan.copy(timeOff = listOf(vacation("a", "$today").copy(entryFlag = "half_am")))
        val model = widgetModel(signedIn = true, half, null, at("08:00"))

        assertEquals("Morning · Vacation", model.title)
        assertEquals("07:00–15:00", model.status)
    }

    @Test
    fun aSignedOutWidgetShowsNothingOfTheAccount() {
        val model = widgetModel(signedIn = false, plan, timer, at("08:00"))

        assertEquals("Sign in to see your shifts", model.status)
        assertNull(model.shiftCode)
        assertNull(model.timer)
    }

    @Test
    fun withoutShiftsTheTimerIsStillShown() {
        val model = widgetModel(signedIn = true, null, timer, at("08:00"))

        assertEquals("Open Worktime to load your shifts", model.status)
        assertEquals(timer, model.timer)
    }
}
