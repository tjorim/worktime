package com.worktime.android.domain

import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.TimeOffEntry
import java.time.LocalDate

/**
 * The public holidays and the user's own leave, which take precedence over the roster.
 * The web's `getDayOff` and the backend's `_DaysOff` follow the same rule (#2280).
 */
data class DaysOff(
    val holidays: Map<LocalDate, String> = emptyMap(),
    val holidayCountry: String? = null,
    val timeOff: List<TimeOffEntry> = emptyList()
) {
    /** Why the shift of [day] is not worked, or null when it is worked or the roster is off. */
    fun reasonFor(day: ShiftDay): String? {
        if (!day.shift.isWorking) return null
        val date = LocalDate.parse(day.date)
        if (leaveShare(date, timeOff) == 1.0) {
            val type = timeOff.first { it.isLeave && it.covers(date) }.type
            return if (type == TimeOffType.Other) "Time off" else type.label
        }
        val holiday = holidays[holidayDate(date, day.shift.code)] ?: return null
        return holidayCountry?.let { "$holiday (${countryName(it)})" } ?: holiday
    }
}

/** Most of a night shift falls on the day after, so that is the day whose holiday counts. */
fun holidayDate(date: LocalDate, shiftCode: String): LocalDate = if (shiftCode == NIGHT_CODE) date.plusDays(1) else date

private const val NIGHT_CODE = "N"
