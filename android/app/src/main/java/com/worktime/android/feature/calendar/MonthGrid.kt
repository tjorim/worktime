package com.worktime.android.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.worktime.android.data.model.ShiftSummary
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.DAYS_IN_WEEK
import com.worktime.android.domain.type
import com.worktime.android.domain.weekStart
import com.worktime.android.domain.weekdayName
import com.worktime.android.ui.components.ShiftLetter
import com.worktime.android.ui.components.formatLongDate
import com.worktime.android.ui.components.formatShift
import com.worktime.android.ui.theme.WorktimeSpacing
import com.worktime.android.ui.theme.WorktimeTheme
import com.worktime.android.ui.theme.forEntry
import java.time.LocalDate
import java.time.YearMonth

private const val WEEKS_SHOWN = 6
private const val MAX_FONT_GROWTH = 1.6f
private const val WEEKDAY_LETTERS = 2
private const val OUTSIDE_MONTH_ALPHA = 0.38f
private val CELL_HEIGHT = 62.dp

/** All a day cell draws. A cell whose day did not change is skipped when the rest of the month reloads. */
@Immutable
private data class DayCell(
    val date: LocalDate,
    val inMonth: Boolean,
    val shift: ShiftSummary?,
    val holiday: String?,
    val timeOff: List<TimeOffEntry>
) {
    val description: String
        get() =
            listOfNotNull(
                formatLongDate(date),
                shift?.let(::formatShift),
                holiday?.let { "public holiday: $it" },
                timeOff.map { it.type.label }.distinct().joinToString().ifEmpty { null }
            ).joinToString(", ")
}

@Composable
internal fun WeekdayRow() {
    // Every cell reads out its full date, so the letters above them would only be noise.
    Row(Modifier.fillMaxWidth().padding(vertical = WorktimeSpacing.inline).clearAndSetSemantics {}) {
        for (weekday in 1..DAYS_IN_WEEK) {
            Text(
                text = weekdayName(weekday).take(WEEKDAY_LETTERS),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** Always six weeks, so the days below don't move while swiping between months. */
@Composable
internal fun MonthGrid(
    month: YearMonth,
    state: PlannerUiState,
    today: LocalDate,
    selected: LocalDate,
    onSelect: (LocalDate) -> Unit
) {
    val cells =
        remember(month, state.shifts, state.holidays, state.timeOff) {
            val first = month.atDay(1).weekStart()
            List(WEEKS_SHOWN * DAYS_IN_WEEK) { index ->
                val date = first.plusDays(index.toLong())
                DayCell(
                    date = date,
                    inMonth = YearMonth.from(date) == month,
                    shift = state.shifts[date]?.shift,
                    holiday = state.holidays[date],
                    timeOff = state.entriesOn(date)
                )
            }
        }
    val cellHeight = CELL_HEIGHT * LocalDensity.current.fontScale.coerceIn(1f, MAX_FONT_GROWTH)
    Column {
        cells.chunked(DAYS_IN_WEEK).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { cell ->
                    DayCellView(
                        cell = cell,
                        isToday = cell.date == today,
                        isSelected = cell.date == selected,
                        onSelect = onSelect,
                        modifier = Modifier.weight(1f).height(cellHeight)
                    )
                }
            }
        }
    }
}

@Composable
private fun DayCellView(
    cell: DayCell,
    isToday: Boolean,
    isSelected: Boolean,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val background = if (isSelected) colors.primaryContainer else Color.Transparent
    val border = if (isToday) colors.primary else Color.Transparent
    Column(
        modifier =
        modifier
            .padding(1.dp)
            .clip(shape)
            .background(background)
            .border(2.dp, border, shape)
            .selectable(selected = isSelected, onClick = { onSelect(cell.date) })
            .semantics { contentDescription = (if (isToday) "Today, " else "") + cell.description }
            .padding(vertical = WorktimeSpacing.tight),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val numberColor =
            when {
                isSelected -> colors.onPrimaryContainer
                cell.holiday != null -> colors.error
                else -> colors.onSurface
            }
        Text(
            text = cell.date.dayOfMonth.toString(),
            modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isToday || cell.holiday != null) FontWeight.Bold else FontWeight.Normal,
            color = if (cell.inMonth) numberColor else numberColor.copy(alpha = OUTSIDE_MONTH_ALPHA)
        )
        // Neighbouring months only complete the grid; their shifts would compete with this month's.
        if (cell.inMonth) {
            if (cell.shift?.isWorking == true) ShiftLetter(cell.shift, Modifier.clearAndSetSemantics {})
            TimeOffMarks(cell.timeOff)
        }
    }
}

@Composable
private fun TimeOffMarks(entries: List<TimeOffEntry>) {
    if (entries.isEmpty()) return
    val palette = WorktimeTheme.eventColors
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        entries.map(palette::forEntry).distinct().take(MAX_MARKS).forEach { color ->
            Box(Modifier.size(width = 12.dp, height = 4.dp).background(color, CircleShape))
        }
    }
}

private const val MAX_MARKS = 3
