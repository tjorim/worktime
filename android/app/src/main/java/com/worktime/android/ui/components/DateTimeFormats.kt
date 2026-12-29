package com.worktime.android.ui.components

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale

private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600
private const val MINUTES_PER_HOUR = 60

// The interface is in English only, so dates are too, whatever language the phone uses.
private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private val DATE_YEAR_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)
private val LONG_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)
private val MONTH_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

fun parseInstant(value: String): Instant? = runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()

/**
 * A server timestamp on this device's clock: the time alone when it is today, otherwise with the
 * date. The API sends UTC, so it must be converted rather than printed as received.
 */
fun formatInstant(
    value: String,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone)
): String {
    val local = parseInstant(value)?.atZone(zone) ?: return value
    val time = local.format(TIME_FORMAT)
    return if (local.toLocalDate() == today) time else "${local.format(DATE_FORMAT)}, $time"
}

fun formatDate(value: String): String = runCatching { LocalDate.parse(value).format(DATE_FORMAT) }.getOrDefault(value)

/** "Today", "Tomorrow" or the date, for days the user is planning around. */
fun formatRelativeDate(value: String, today: LocalDate = LocalDate.now()): String {
    val date = runCatching { LocalDate.parse(value) }.getOrNull() ?: return value
    return when (date) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> date.format(DATE_FORMAT)
    }
}

/** Running time as `H:MM:SS`; never negative when the server clock is slightly ahead of this device. */
fun formatElapsed(start: Instant, now: Instant): String {
    val seconds = Duration.between(start, now).seconds.coerceAtLeast(0)
    return "%d:%02d:%02d".format(
        seconds / SECONDS_PER_HOUR,
        seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE,
        seconds % SECONDS_PER_MINUTE
    )
}

/** A length of time in words, such as `7 h 30 min`, `45 min` or `0 min`. */
fun formatDuration(duration: Duration): String {
    val minutes = duration.toMinutes().coerceAtLeast(0)
    val hours = minutes / MINUTES_PER_HOUR
    val rest = minutes % MINUTES_PER_HOUR
    return when {
        hours == 0L -> "$rest min"
        rest == 0L -> "$hours h"
        else -> "$hours h $rest min"
    }
}

fun formatDate(date: LocalDate): String = date.format(DATE_FORMAT)

/** Whole-word date for headings, such as `Tuesday 29 December`. */
fun formatLongDate(date: LocalDate): String = date.format(LONG_DATE_FORMAT)

fun formatMonth(month: YearMonth): String = month.format(MONTH_FORMAT)

fun formatTime(time: TemporalAccessor): String = TIME_FORMAT.format(time)

/** One day, or the first and last day of a period, with the year when it isn't the current one. */
fun formatDays(first: LocalDate, last: LocalDate, today: LocalDate = LocalDate.now()): String {
    val withYear = first.year != today.year || last.year != today.year
    val format = if (withYear) DATE_YEAR_FORMAT else DATE_FORMAT
    return if (first == last) first.format(format) else "${first.format(format)} – ${last.format(format)}"
}
