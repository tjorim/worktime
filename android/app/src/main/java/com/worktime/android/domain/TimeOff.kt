package com.worktime.android.domain

import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.data.model.TimeOffMutationRequest
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

const val KIND_DATE = "date"
const val KIND_RANGE = "range"
const val KIND_WEEKLY = "weekly"

/** The backend's entry types, with the names the web app uses. */
enum class TimeOffType(val wire: String, val label: String) {
    Vacation("vacation", "Vacation"),
    Ill("ill", "Sick leave"),
    Business("business", "Business trip"),
    Course("course", "Training"),
    InOffice("in", "In office"),
    Weekend("weekend", "Weekend"),
    Birthday("birthday", "Birthday"),
    Other("other", "Other");

    companion object {
        fun of(wire: String): TimeOffType = entries.firstOrNull { it.wire == wire } ?: Other
    }
}

enum class TimeOffFlag(val wire: String, val label: String) {
    FullDay("full_day", "Full day"),
    Morning("half_am", "AM (half day)"),
    Afternoon("half_pm", "PM (half day)"),
    Onsite("onsite", "Onsite"),
    NoFly("no_fly", "No fly"),
    CanFly("can_fly", "Can fly");

    val isHalfDay: Boolean get() = this == Morning || this == Afternoon

    companion object {
        fun of(wire: String): TimeOffFlag = entries.firstOrNull { it.wire == wire } ?: FullDay
    }
}

val TimeOffEntry.type: TimeOffType get() = TimeOffType.of(entryType)
val TimeOffEntry.flag: TimeOffFlag get() = TimeOffFlag.of(entryFlag)
val TimeOffEntry.isWeekly: Boolean get() = entryKind == KIND_WEEKLY
val TimeOffEntry.firstDay: LocalDate? get() = (date ?: startDate)?.let(LocalDate::parse)
val TimeOffEntry.lastDay: LocalDate? get() = (date ?: endDate)?.let(LocalDate::parse)

fun TimeOffEntry.covers(day: LocalDate): Boolean {
    if (isWeekly) return day.dayOfWeek.value == weekday
    val first = firstDay ?: return false
    val last = lastDay ?: return false
    return !day.isBefore(first) && !day.isAfter(last)
}

/** Whether this entry excuses scheduled work, as in the web statistics (`isLeaveEntry`). */
val TimeOffEntry.isLeave: Boolean
    get() =
        (type == TimeOffType.Vacation || type == TimeOffType.Ill || type == TimeOffType.Other) &&
            (flag == TimeOffFlag.FullDay || flag.isHalfDay)

/** The share of [day] taken by leave: 0, a half or 1. Overlapping entries count once. */
fun leaveShare(day: LocalDate, entries: List<TimeOffEntry>): Double {
    val leave = entries.filter { it.isLeave && it.covers(day) }
    val morning = leave.any { it.flag != TimeOffFlag.Afternoon }
    val afternoon = leave.any { it.flag != TimeOffFlag.Morning }
    return listOf(morning, afternoon).count { it } / 2.0
}

fun weekdayName(weekday: Int): String = DayOfWeek.of(weekday).getDisplayName(TextStyle.FULL, Locale.UK)

/** What the time-off form edits, before it is turned into one of the backend's three entry shapes. */
data class TimeOffDraft(
    val entryId: String? = null,
    val weekly: Boolean = false,
    val start: LocalDate,
    val end: LocalDate = start,
    val weekday: Int = start.dayOfWeek.value,
    val type: TimeOffType = TimeOffType.Vacation,
    val flag: TimeOffFlag = TimeOffFlag.FullDay,
    val note: String = ""
) {
    val endsBeforeStart: Boolean get() = !weekly && end.isBefore(start)

    fun toRequest(): TimeOffMutationRequest {
        val single = !weekly && start == end
        val range = !weekly && start != end
        return TimeOffMutationRequest(
            entryKind =
            when {
                weekly -> KIND_WEEKLY
                single -> KIND_DATE
                else -> KIND_RANGE
            },
            date = start.toString().takeIf { single },
            startDate = start.toString().takeIf { range },
            endDate = end.toString().takeIf { range },
            weekday = weekday.takeIf { weekly },
            entryType = type.wire,
            entryFlag = flag.wire,
            note = note.trim()
        )
    }

    /** Other entries on the same days. Saving is still allowed, as on the web. */
    fun overlapping(entries: List<TimeOffEntry>): List<TimeOffEntry> = entries.filter { other ->
        other.entryId != entryId &&
            when {
                weekly && other.isWeekly -> other.weekday == weekday
                weekly -> spans(other.firstDay, other.lastDay).any { it.dayOfWeek.value == weekday }
                other.isWeekly -> spans(start, end).any(other::covers)
                else -> {
                    val first = other.firstDay
                    val last = other.lastDay
                    first != null && last != null && !first.isAfter(end) && !last.isBefore(start)
                }
            }
    }
}

private const val DAYS_PER_WEEK = 7

/** At most the first week of a span: enough to meet every weekday in it once. */
private fun spans(first: LocalDate?, last: LocalDate?): Sequence<LocalDate> {
    if (first == null || last == null) return emptySequence()
    return generateSequence(first) { it.plusDays(1) }.take(DAYS_PER_WEEK).takeWhile { !it.isAfter(last) }
}

fun TimeOffEntry.toDraft(): TimeOffDraft {
    val start = firstDay ?: LocalDate.now()
    return TimeOffDraft(
        entryId = entryId,
        weekly = isWeekly,
        start = start,
        end = lastDay ?: start,
        weekday = weekday ?: start.dayOfWeek.value,
        type = type,
        flag = flag,
        note = note.orEmpty()
    )
}

/** The same entry under its own id, which is how a deleted one is brought back. */
fun TimeOffEntry.toRestoreRequest(): TimeOffMutationRequest = toDraft().toRequest().copy(entryId = entryId)
