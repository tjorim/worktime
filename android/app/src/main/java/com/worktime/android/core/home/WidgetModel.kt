package com.worktime.android.core.home

import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.CachedTimer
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

private const val OPEN_APP = "Open Worktime to load your shifts"

fun widgetModel(signedIn: Boolean, plan: CachedPlan?, timer: CachedTimer?, now: LocalDateTime): WidgetModel {
    if (!signedIn) return WidgetModel("Worktime", "Sign in to see your shifts", "")
    val shifts = plan?.shifts.orEmpty().associateBy { LocalDate.parse(it.date) }
    val current = shiftAt(shifts, now) ?: return WidgetModel("Worktime", OPEN_APP, "", timer = timer)
    val shift = current.shift.shift
    val day = current.shift.date
    val away =
        plan?.timeOff.orEmpty().filter { it.covers(day) }.map { it.type.label } +
            listOfNotNull(plan?.holidays?.get("$day"))
    val next = nextShiftAfter(shifts, now, current.shift)
    return WidgetModel(
        title = (listOf(if (shift.isWorking) shift.name else "Day off") + away.distinct()).joinToString(" · "),
        status = statusText(current),
        next = next?.let { formatNextShift(it, now.toLocalDate()) }.orEmpty(),
        shiftCode = shift.code,
        shiftLetter = shift.displayCode,
        timer = timer
    )
}

private fun statusText(current: ShiftNow): String {
    val end = current.shift.end
    return if (current.phase == ShiftPhase.Ended && end != null) {
        "Ended at ${formatTime(end)}"
    } else {
        formatShiftHours(current.shift.shift).orEmpty()
    }
}
