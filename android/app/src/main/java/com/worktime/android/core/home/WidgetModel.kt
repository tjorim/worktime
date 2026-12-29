package com.worktime.android.core.home

import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.CachedTimer
import com.worktime.android.domain.DaysOff
import com.worktime.android.domain.ShiftNow
import com.worktime.android.domain.ShiftPhase
import com.worktime.android.domain.covers
import com.worktime.android.domain.nextShiftAfter
import com.worktime.android.domain.shiftAt
import com.worktime.android.domain.type
import com.worktime.android.ui.components.formatNextShift
import com.worktime.android.ui.components.formatShiftHours
import com.worktime.android.ui.components.formatTime
import java.time.LocalDate
import java.time.LocalDateTime

/** What the home-screen widget says. It redraws only every half hour, so it names times, not time left. */
data class WidgetModel(
    val title: String,
    val status: String,
    val next: String,
    /** The shift whose letter and color to show, or null when there is none to show. */
    val shiftCode: String? = null,
    val shiftLetter: String = "",
    val timer: CachedTimer? = null
)

private const val OFF_CODE = "O"
private const val OPEN_APP = "Open Worktime to load your shifts"

fun widgetModel(signedIn: Boolean, plan: CachedPlan?, timer: CachedTimer?, now: LocalDateTime): WidgetModel {
    if (!signedIn) return WidgetModel("Worktime", "Sign in to see your shifts", "")
    val shifts = plan?.shifts.orEmpty().associateBy { LocalDate.parse(it.date) }
    val holidays = plan?.holidays.orEmpty().mapKeys { LocalDate.parse(it.key) }
    val daysOff = DaysOff(holidays, plan?.holidayCountry, plan?.takeIf { it.timeOffEnabled }?.timeOff.orEmpty())
    val current = shiftAt(shifts, now, daysOff) ?: return WidgetModel("Worktime", OPEN_APP, "", timer = timer)
    val shift = current.shift.shift
    val day = current.shift.date
    val away =
        current.dayOff?.let(::listOf)
            ?: (daysOff.timeOff.filter { it.covers(day) }.map { it.type.label } + listOfNotNull(holidays[day]))
    val next = nextShiftAfter(shifts, now, current.shift, daysOff)
    return WidgetModel(
        title = (listOf(if (current.isWorking) shift.name else "Day off") + away.distinct()).joinToString(" · "),
        status = statusText(current),
        next = next?.let { formatNextShift(it, now.toLocalDate()) }.orEmpty(),
        shiftCode = if (current.dayOff == null) shift.code else OFF_CODE,
        shiftLetter = if (current.dayOff == null) shift.displayCode else OFF_CODE,
        timer = timer
    )
}

private fun statusText(current: ShiftNow): String {
    if (current.dayOff != null) return ""
    val end = current.shift.end
    return if (current.phase == ShiftPhase.Ended && end != null) {
        "Ended at ${formatTime(end)}"
    } else {
        formatShiftHours(current.shift.shift).orEmpty()
    }
}
