package com.worktime.android.domain

import com.worktime.android.data.repository.shiftDay
import com.worktime.android.data.repository.task
import com.worktime.android.data.repository.vacation
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkWeekTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val monday = LocalDate.parse("2026-05-25")
    private val now = Instant.parse("2026-05-26T12:00:00Z")

    private fun shifts(code: (LocalDate) -> String) =
        (0L until DAYS_IN_WEEK).map(monday::plusDays).associateWith { shiftDay(it, code(it)) }

    @Test
    fun workedTimeStopsAtNowAndLeavesOutTheBreak() {
        val done = task("a", "2026-05-26T06:00:00Z", "2026-05-26T08:00:00Z")

        assertEquals(Duration.ofHours(2), done.workedBy(now))
        assertEquals(Duration.ofMinutes(90), done.copy(includesBreak = true).workedBy(now))
        assertEquals(Duration.ofHours(4), task("b", "2026-05-26T08:00:00Z", null).workedBy(now))
        assertEquals(Duration.ZERO, task("c", "2026-05-26T13:00:00Z", "2026-05-26T14:00:00Z").workedBy(now))
        assertEquals(
            Duration.ZERO,
            task("d", "2026-05-26T08:00:00Z", "2026-05-26T08:10:00Z").copy(includesBreak = true).workedBy(now)
        )
    }

    @Test
    fun aTaskCountsForTheLocalDayItStartsOn() {
        // 22:30 UTC on Monday is 00:30 on Tuesday in Brussels.
        val week = workWeek(monday, listOf(task("a", "2026-05-25T22:30:00Z", "2026-05-25T23:30:00Z")), now, zone)

        assertEquals(Duration.ZERO, week.days[0].total)
        assertEquals(Duration.ofHours(1), week.days[1].total)
        assertEquals(Duration.ofHours(1), week.total)
    }

    @Test
    fun aDayListsTasksByStartAndLabelsByTime() {
        val tasks =
            listOf(
                task("late", "2026-05-25T10:00:00Z", "2026-05-25T13:00:00Z", label = "long"),
                task("early", "2026-05-25T06:00:00Z", "2026-05-25T07:00:00Z", label = "short")
            )

        val day = workWeek(monday, tasks, now, zone).days.first()

        assertEquals(listOf("early", "late"), day.tasks.map { it.id })
        assertEquals(listOf("long" to Duration.ofHours(3), "short" to Duration.ofHours(1)), day.byLabel)
    }

    @Test
    fun targetLeavesOutDaysOffHolidaysAndLeave() {
        val week = shifts { if (it.dayOfWeek.value <= 5) "M" else "O" }
        val holidays = mapOf(monday to "Pinksteren")
        val halfDay = listOf(vacation("a", "2026-05-26", flag = "half_am"))

        assertEquals(Duration.ofHours(40), weeklyTarget(monday, week, emptyMap(), emptyList()))
        assertEquals(Duration.ofHours(28), weeklyTarget(monday, week, holidays, halfDay))
    }

    @Test
    fun aHolidayExcusesTheNightShiftThatRunsIntoIt() {
        val week = shifts { if (it == monday) "N" else "O" }

        assertEquals(Duration.ofHours(8), weeklyTarget(monday, week, mapOf(monday to "Holiday"), emptyList()))
        assertEquals(Duration.ZERO, weeklyTarget(monday, week, mapOf(monday.plusDays(1) to "Holiday"), emptyList()))
    }

    @Test
    fun targetIsUnknownWhileADayIsMissing() {
        assertNull(weeklyTarget(monday, shifts { "M" } - monday, emptyMap(), emptyList()))
    }
}
