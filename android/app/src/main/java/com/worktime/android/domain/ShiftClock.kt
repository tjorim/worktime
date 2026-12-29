package com.worktime.android.domain

import com.worktime.android.data.model.DashboardResponse
import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.ShiftSummary
import java.time.LocalDate
import java.time.LocalDateTime

private const val MINUTES_PER_HOUR = 60

/** A shift placed on the clock. [start] and [end] are null for a day off. */
data class PlacedShift(val day: ShiftDay, val start: LocalDateTime?, val end: LocalDateTime?) {
    val date: LocalDate get() = LocalDate.parse(day.date)
    val shift: ShiftSummary get() = day.shift

    fun contains(now: LocalDateTime): Boolean =
        start != null && end != null && !now.isBefore(start) && now.isBefore(end)
}

fun ShiftDay.placed(): PlacedShift {
    val startHour = shift.startHour
    val endHour = shift.endHour
    if (!shift.isWorking || startHour == null || endHour == null) return PlacedShift(this, null, null)
    val midnight = LocalDate.parse(date).atStartOfDay()
    val start = midnight.plusMinutes((startHour * MINUTES_PER_HOUR).toLong())
    val end = midnight.plusMinutes((endHour * MINUTES_PER_HOUR).toLong())
    // A night shift ends on the following day.
    return PlacedShift(this, start, if (end.isAfter(start)) end else end.plusDays(1))
}

enum class ShiftPhase { Upcoming, Working, Ended, Off }

/** [dayOff] is why the roster's [shift] is not worked: a public holiday or the user's own time off. */
data class ShiftNow(val shift: PlacedShift, val phase: ShiftPhase, val dayOff: String? = null) {
    val isWorking: Boolean get() = shift.shift.isWorking && dayOff == null
}

/** The shift the user is in or has today. A night shift still running past midnight wins over the new day. */
fun shiftAt(shifts: Map<LocalDate, ShiftDay>, now: LocalDateTime, daysOff: DaysOff = DaysOff()): ShiftNow? {
    val today = now.toLocalDate()
    val running = shifts[today.minusDays(1)]?.placed()?.takeIf { it.contains(now) }
    val shift = running ?: shifts[today]?.placed() ?: return null
    val dayOff = daysOff.reasonFor(shift.day)
    val phase =
        when {
            dayOff != null || shift.start == null -> ShiftPhase.Off
            now.isBefore(shift.start) -> ShiftPhase.Upcoming
            shift.contains(now) -> ShiftPhase.Working
            else -> ShiftPhase.Ended
        }
    return ShiftNow(shift, phase, dayOff)
}

/**
 * The first shift that is worked and starts after [now], not counting today's own shift shown as [current].
 * Those on a public holiday or time off are skipped.
 */
fun nextShiftAfter(
    shifts: Map<LocalDate, ShiftDay>,
    now: LocalDateTime,
    current: PlacedShift?,
    daysOff: DaysOff = DaysOff()
): PlacedShift? = shifts
    .values
    .asSequence()
    .filter { it.shift.isWorking && it.date != current?.day?.date && daysOff.reasonFor(it) == null }
    .map { it.placed() }
    .filter { it.start?.isAfter(now) == true }
    .minByOrNull { it.start ?: LocalDateTime.MAX }

/** The few days the dashboard itself knows, for when the shift calendar has not been loaded yet. */
fun DashboardResponse.knownShifts(): Map<LocalDate, ShiftDay> = buildMap {
    currentStatus.currentShift?.let { put(LocalDate.parse(it.shiftDay), ShiftDay(it.shiftDay, it.shiftCode, it.shift)) }
    nextShifts.items.forEach { put(LocalDate.parse(it.date), ShiftDay(it.date, it.shiftCode, it.shift)) }
}
