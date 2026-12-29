package com.worktime.android.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.worktime.android.data.model.DashboardResponse
import com.worktime.android.data.model.ShiftDay
import com.worktime.android.domain.DaysOff
import com.worktime.android.domain.ShiftNow
import com.worktime.android.domain.ShiftPhase
import com.worktime.android.domain.covers
import com.worktime.android.domain.knownShifts
import com.worktime.android.domain.nextShiftAfter
import com.worktime.android.domain.shiftAt
import com.worktime.android.domain.type
import com.worktime.android.feature.calendar.PlannerUiState
import com.worktime.android.ui.components.MINUTE_MS
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.formatDuration
import com.worktime.android.ui.components.formatNextShift
import com.worktime.android.ui.components.formatShiftHours
import com.worktime.android.ui.components.formatTime
import com.worktime.android.ui.components.rememberNow
import com.worktime.android.ui.theme.WorktimeSpacing
import com.worktime.android.ui.theme.WorktimeTheme
import com.worktime.android.ui.theme.forShiftCode
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private const val SECONDARY_ALPHA = 0.85f
private const val TRACK_ALPHA = 0.3f

/** The answer to "am I working, until when, and what is next", in the color of the shift. */
@Composable
internal fun ShiftCard(dashboard: DashboardResponse, planner: PlannerUiState, onOpenWebSettings: () -> Unit) {
    val now by rememberNow(MINUTE_MS)
    val local = now.atZone(ZoneId.systemDefault()).toLocalDateTime()
    val shifts = remember(dashboard, planner.shifts) { dashboard.knownShifts() + planner.shifts }
    val current = shiftAt(shifts, local, planner.daysOff)
    if (current == null) {
        SummaryCard(title = "Set up your schedule") {
            content {
                Text("Choose your schedule and team on the web to see your shifts and your team here.")
                Button(onClick = onOpenWebSettings) { Text("Choose schedule") }
            }
        }
        return
    }
    val shift = current.shift.shift
    val colors = WorktimeTheme.shiftColors.forShiftCode(shift.code)
    // A day off is calm: the strong colors are for days that ask something of you.
    val container = if (current.isWorking) colors.container else MaterialTheme.colorScheme.primaryContainer
    val content = if (current.isWorking) colors.onContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, container, content) {
        Column(
            modifier = Modifier.padding(WorktimeSpacing.section),
            verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.compactCard)
        ) {
            ShiftHeadline(dashboard, current)
            ShiftProgress(current, local, planner)
            ShiftOutlook(dashboard, shifts, current, local, planner.daysOff)
        }
    }
}

@Composable
private fun ShiftHeadline(dashboard: DashboardResponse, current: ShiftNow) {
    val shift = current.shift.shift
    val team = dashboard.workContext.effectiveTeamNumber
    val hasSeveralTeams = dashboard.teamStatus.items.size > 1
    Row(horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)) {
        Text(
            text = if (hasSeveralTeams && team != null) "Your shift · Team $team" else "Your shift",
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.labelLarge
        )
        if (current.isWorking) {
            Text(current.shift.day.shiftCode, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
        }
    }
    Column {
        Text(
            text = if (current.isWorking) shift.name else "Day off",
            style = MaterialTheme.typography.displaySmall
        )
        if (current.isWorking) formatShiftHours(shift)?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
    }
}

@Composable
private fun ShiftProgress(current: ShiftNow, now: LocalDateTime, planner: PlannerUiState) {
    val start = current.shift.start
    val end = current.shift.end
    if (current.phase == ShiftPhase.Working && start != null && end != null) {
        val share = Duration.between(start, now).toMinutes().toFloat() / Duration.between(start, end).toMinutes()
        LinearProgressIndicator(
            progress = { share },
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
            color = LocalContentColor.current,
            trackColor = LocalContentColor.current.copy(alpha = TRACK_ALPHA),
            drawStopIndicator = {}
        )
    }
    // On a day off its reason is enough; otherwise say what else is going on, such as half a day's leave.
    val away =
        current.dayOff?.let(::listOf)
            ?: (
                planner.daysOff.timeOff.filter { it.covers(current.shift.date) }.map { it.type.label } +
                    listOfNotNull(planner.holidays[current.shift.date])
                )
    val status = listOfNotNull(phaseText(current, now), away.distinct().joinToString().ifEmpty { null })
    if (status.isNotEmpty()) Text(status.joinToString(" · "), style = MaterialTheme.typography.titleMedium)
}

internal fun phaseText(current: ShiftNow, now: LocalDateTime): String? {
    val start = current.shift.start
    val end = current.shift.end
    return when (current.phase) {
        ShiftPhase.Upcoming -> start?.let { "Starts in ${formatDuration(Duration.between(now, it))}" }
        ShiftPhase.Working -> end?.let { "${formatDuration(Duration.between(now, it))} left" }
        ShiftPhase.Ended -> end?.let { "Shift ended at ${formatTime(it)}" }
        ShiftPhase.Off -> null
    }
}

@Composable
private fun ShiftOutlook(
    dashboard: DashboardResponse,
    shifts: Map<LocalDate, ShiftDay>,
    current: ShiftNow,
    now: LocalDateTime,
    daysOff: DaysOff
) {
    val next = nextShiftAfter(shifts, now, current.shift, daysOff)
    val lines =
        listOfNotNull(
            dashboard.currentStatus.offDayProgress
                ?.takeIf { current.phase == ShiftPhase.Off && it.total > 1 }
                ?.let { "Day ${it.current} of ${it.total} off" },
            next?.let { formatNextShift(it, now.toLocalDate()) },
            workingTeamText(dashboard)
        )
    Column(verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.tight)) {
        lines.forEach {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyLarge,
                color = LocalContentColor.current.copy(alpha = SECONDARY_ALPHA)
            )
        }
    }
}

private fun workingTeamText(dashboard: DashboardResponse): String? {
    if (dashboard.teamStatus.items.size <= 1) return null
    val working = dashboard.currentStatus.currentlyWorkingTeam?.teamNumber
    return when (working) {
        null -> "Nobody is working now"
        // The card itself already says so.
        dashboard.workContext.effectiveTeamNumber -> null
        else -> "Team $working is working now"
    }
}
