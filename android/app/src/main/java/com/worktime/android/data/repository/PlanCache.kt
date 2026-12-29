package com.worktime.android.data.repository

import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.DEFAULT_HOLIDAY_COUNTRY
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.serialization.Serializable

/** The shifts, time off and holidays around today, kept so the calendar and the widget work offline. */
@Serializable
data class CachedPlan(
    val shifts: List<ShiftDay>,
    val timeOff: List<TimeOffEntry>,
    /** Holiday name per ISO date. */
    val holidays: Map<String, String>,
    /** Whose holidays those are. Plans saved before the office country counted held the default's. */
    val holidayCountry: String = DEFAULT_HOLIDAY_COUNTRY,
    /** Whether [timeOff] counts: the entries stay when the feature is turned off on the web. */
    val timeOffEnabled: Boolean = true
)

/** Whose public holidays apply, the office country's or the default, and whether time off counts. */
data class PlanSettings(val holidayCountry: String, val timeOffEnabled: Boolean)

/** The running timer as the widget and the ongoing notification show it. */
@Serializable
data class CachedTimer(
    val taskId: String,
    val text: String,
    val startTime: String,
    /** Set from the moment Stop is tapped until the server has confirmed it. */
    val stopping: Boolean = false,
    /** Whether the notification could be posted, so it still appears once notifications are allowed. */
    val notified: Boolean = false
)

private const val MONTHS_AHEAD = 3L

/** The months kept on the phone: last month up to three ahead. */
fun planWindow(today: LocalDate): List<YearMonth> = (-1L..MONTHS_AHEAD).map(YearMonth.from(today)::plusMonths)

/** On-disk copies next to [DashboardCache]; the same `clear()` removes them on sign-out. */
interface PlanCache {
    suspend fun loadPlan(accountKey: String): CachedPlan?

    suspend fun savePlan(accountKey: String, plan: CachedPlan)

    suspend fun loadTimer(accountKey: String): CachedTimer?

    suspend fun saveTimer(accountKey: String, timer: CachedTimer?)
}
