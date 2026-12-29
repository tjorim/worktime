package com.worktime.android.ui.components

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600

private val DATE_FORMAT: DateTimeFormatter get() = DateTimeFormatter.ofPattern("EEE d MMM")
private val TIME_FORMAT: DateTimeFormatter get() = DateTimeFormatter.ofPattern("HH:mm")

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
