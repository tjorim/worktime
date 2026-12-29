package com.worktime.android.feature.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.worktime.android.domain.DAYS_IN_WEEK
import com.worktime.android.domain.type
import com.worktime.android.domain.weekdayName
import com.worktime.android.feature.calendar.PlannerUiState
import com.worktime.android.ui.components.ShiftLetter
import com.worktime.android.ui.components.formatDate
import com.worktime.android.ui.components.formatShift
import com.worktime.android.ui.theme.WorktimeSpacing
import com.worktime.android.ui.theme.WorktimeTheme
import com.worktime.android.ui.theme.forEntry
import java.time.LocalDate

/** The seven days from today at a glance; the whole strip opens the calendar. */
@Composable
internal fun WeekStrip(planner: PlannerUiState, today: LocalDate, onOpenCalendar: () -> Unit) {
    if (planner.shifts[today] == null) return
    val days = (0L until DAYS_IN_WEEK).map(today::plusDays)
    val description = days.joinToString("; ") { day -> describe(day, planner) }
    Card(onClick = onOpenCalendar, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(WorktimeSpacing.compactCard)
                .clearAndSetSemantics { contentDescription = "Next seven days. $description" }
        ) {
            days.forEach { day -> StripDay(day, planner, isToday = day == today, Modifier.weight(1f)) }
        }
    }
}

private fun describe(day: LocalDate, planner: PlannerUiState): String = listOfNotNull(
    formatDate(day),
    planner.shifts[day]?.let { formatShift(it.shift) },
    planner.holidays[day],
    planner.entriesOn(day).map { it.type.label }.distinct().joinToString().ifEmpty { null }
).joinToString(", ")

@Composable
private fun StripDay(day: LocalDate, planner: PlannerUiState, isToday: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.tight)
    ) {
        Text(
            text = weekdayName(day.dayOfWeek.value).take(2),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant
        )
        Text(
            text = day.dayOfMonth.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
            color = if (isToday) colors.primary else colors.onSurface
        )
        Box(Modifier.heightIn(min = 20.dp), contentAlignment = Alignment.Center) {
            val shift = planner.shifts[day]?.shift
            if (shift?.isWorking == true) ShiftLetter(shift) else Text("–", color = colors.onSurfaceVariant)
        }
        val entry = planner.entriesOn(day).firstOrNull()
        val mark = entry?.let { WorktimeTheme.eventColors.forEntry(it) }
        if (mark != null) Box(Modifier.size(width = 12.dp, height = 4.dp).background(mark, CircleShape))
    }
}
