package com.worktime.android.domain

import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.ShiftSummary
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.model.TimeOffEntry
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

val BREAK: Duration = Duration.ofMinutes(30)
const val DAYS_IN_WEEK = 7
private const val NIGHT_CODE = "N"
private const val HOURS_PER_DAY = 24
private const val MINUTES_PER_HOUR = 60

fun LocalDate.weekStart(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

fun TaskRecord.startInstant(): Instant? = runCatching { OffsetDateTime.parse(startTime).toInstant() }.getOrNull()

fun TaskRecord.stopInstant(): Instant? =
    stopTime?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

/** The local day a task is logged on: the one it starts on, also when it runs past midnight. */
fun TaskRecord.day(zone: ZoneId): LocalDate? = startInstant()?.atZone(zone)?.toLocalDate()

/** Time actually worked by [now]: planned time doesn't count yet and an included break is taken off. */
fun TaskRecord.workedBy(now: Instant): Duration {
    val start = startInstant() ?: return Duration.ZERO
    val stop = minOf(stopInstant() ?: now, now)
    val raw = Duration.between(start, stop)
    val worked = if (includesBreak) raw - BREAK else raw
    return if (worked.isNegative) Duration.ZERO else worked
}

data class LoggedDay(
    val date: LocalDate,
    val tasks: List<TaskRecord>,
    val total: Duration,
    /** Time per label id, largest first. */
    val byLabel: List<Pair<String, Duration>>
)

data class WorkWeek(val start: LocalDate, val days: List<LoggedDay>) {
    val total: Duration get() = days.fold(Duration.ZERO) { sum, day -> sum + day.total }
}

fun workWeek(start: LocalDate, tasks: List<TaskRecord>, now: Instant, zone: ZoneId): WorkWeek {
    val byDay = tasks.groupBy { it.day(zone) }
    val days =
        (0L until DAYS_IN_WEEK).map { offset ->
            val date = start.plusDays(offset)
            val onDay = byDay[date].orEmpty().sortedBy { it.startInstant() }
            val byLabel =
                onDay
                    .groupBy { it.labelId.orEmpty() }
                    .map { (label, items) ->
                        label to
                            items.fold(Duration.ZERO) { sum, task -> sum + task.workedBy(now) }
                    }
                    .filter { !it.second.isZero }
                    .sortedByDescending { it.second }
            LoggedDay(date, onDay, byLabel.fold(Duration.ZERO) { sum, (_, time) -> sum + time }, byLabel)
        }
    return WorkWeek(start, days)
}

/**
 * The hours scheduled in the week, less public holidays and leave, by the web's rules
 * (`calculateAdjustedWeeklyTarget`). Null while any day's shift is unknown.
 */
fun weeklyTarget(
    start: LocalDate,
    shifts: Map<LocalDate, ShiftDay>,
    holidays: Map<LocalDate, String>,
    timeOff: List<TimeOffEntry>
): Duration? {
    var minutes = 0.0
    for (offset in 0L until DAYS_IN_WEEK) {
        val date = start.plusDays(offset)
        val shift = shifts[date]?.shift ?: return null
        // Most of a night shift falls on the day after, so that is the day whose holiday counts.
        val holidayDate = if (shift.code == NIGHT_CODE) date.plusDays(1) else date
        if (holidayDate !in holidays) minutes += shift.hours() * MINUTES_PER_HOUR * (1 - leaveShare(date, timeOff))
    }
    return Duration.ofMinutes(minutes.toLong())
}

private fun ShiftSummary.hours(): Double {
    if (!isWorking || startHour == null || endHour == null) return 0.0
    // A shift that ends at or before its start hour ends the next day.
    return if (endHour > startHour) endHour - startHour else endHour - startHour + HOURS_PER_DAY
}
