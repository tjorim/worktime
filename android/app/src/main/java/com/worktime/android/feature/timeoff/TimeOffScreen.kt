package com.worktime.android.feature.timeoff

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.TimeOffFlag
import com.worktime.android.domain.covers
import com.worktime.android.domain.firstDay
import com.worktime.android.domain.flag
import com.worktime.android.domain.isWeekly
import com.worktime.android.domain.lastDay
import com.worktime.android.domain.type
import com.worktime.android.domain.weekdayName
import com.worktime.android.feature.calendar.PlannerUiState
import com.worktime.android.ui.components.AddButton
import com.worktime.android.ui.components.EmptyPane
import com.worktime.android.ui.components.ErrorNotice
import com.worktime.android.ui.components.LoadingPane
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.formatDays
import com.worktime.android.ui.theme.WorktimeSpacing
import com.worktime.android.ui.theme.WorktimeTheme
import com.worktime.android.ui.theme.forEntry
import java.time.LocalDate

/** Room below a list so the floating button never covers its last entry. */
val FAB_CLEARANCE = 96.dp

/** Entries in the order people look for them: what is coming, what repeats, and what is behind them. */
internal data class TimeOffSections(
    val upcoming: List<TimeOffEntry>,
    val weekly: List<TimeOffEntry>,
    val past: List<TimeOffEntry>
)

internal fun sectionsOf(entries: List<TimeOffEntry>, today: LocalDate): TimeOffSections {
    val (weekly, dated) = entries.partition { it.isWeekly }
    val (past, upcoming) = dated.partition { it.lastDay?.isBefore(today) == true }
    return TimeOffSections(
        upcoming = upcoming.sortedBy { it.firstDay },
        weekly = weekly.sortedBy { it.weekday },
        past = past.sortedByDescending { it.firstDay }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeOffScreen(
    state: PlannerUiState,
    onAdd: () -> Unit,
    onEdit: (TimeOffEntry) -> Unit,
    onRefresh: () -> Unit,
    today: LocalDate = LocalDate.now()
) {
    val entries = state.timeOff
    Box(Modifier.fillMaxSize()) {
        when {
            entries == null && state.error != null ->
                EmptyPane("Unable to load your time off", state.error, "Retry", onRefresh)
            entries == null -> LoadingPane("Getting your time off…")
            else ->
                PullToRefreshBox(state.isRefreshing, onRefresh, Modifier.fillMaxSize()) {
                    if (entries.isEmpty()) {
                        EmptyPane(
                            "No time off yet",
                            "Add a holiday, a day of sick leave or a fixed day off every week."
                        )
                    } else {
                        val sections = remember(entries, today) { sectionsOf(entries, today) }
                        ScreenList(bottomPadding = FAB_CLEARANCE) {
                            if (state.error != null) item(key = "error") { ErrorNotice(state.error, onRefresh) }
                            section("Coming up", sections.upcoming, today, onEdit)
                            section("Every week", sections.weekly, today, onEdit)
                            section("Past", sections.past, today, onEdit)
                        }
                    }
                }
        }
        if (entries != null) {
            AddButton(
                label = "Add time off",
                onClick = onAdd,
                modifier = Modifier.align(Alignment.BottomEnd).padding(WorktimeSpacing.standard)
            )
        }
    }
}

private fun LazyListScope.section(
    title: String,
    entries: List<TimeOffEntry>,
    today: LocalDate,
    onEdit: (TimeOffEntry) -> Unit
) {
    if (entries.isEmpty()) return
    item(key = title, contentType = "heading") {
        Text(
            text = title,
            modifier = Modifier.padding(top = WorktimeSpacing.inline).semantics { heading() },
            style = MaterialTheme.typography.titleMedium
        )
    }
    items(entries, key = { it.entryId }, contentType = { "entry" }) { entry ->
        TimeOffRow(entry, isNow = !entry.isWeekly && entry.covers(today), onClick = { onEdit(entry) })
    }
}

/** One entry with its type's color; the type is always written out too. */
@Composable
fun TimeOffRow(entry: TimeOffEntry, isNow: Boolean, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(WorktimeSpacing.compactCard),
            horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.compactCard)
        ) {
            Box(
                Modifier
                    .width(WorktimeSpacing.tight)
                    .fillMaxHeight()
                    .background(WorktimeTheme.eventColors.forEntry(entry), CircleShape)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = listOfNotNull(entry.type.label, "now".takeIf { isNow }).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = describeDays(entry),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!entry.note.isNullOrBlank()) {
                    Text(text = entry.note, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

internal fun describeDays(entry: TimeOffEntry): String {
    val first = entry.firstDay
    val last = entry.lastDay
    val days =
        when {
            entry.isWeekly -> "Every ${weekdayName(entry.weekday ?: 1)}"
            first != null && last != null -> formatDays(first, last)
            else -> ""
        }
    return listOfNotNull(days, entry.flag.label.takeIf { entry.flag != TimeOffFlag.FullDay }).joinToString(" · ")
}
