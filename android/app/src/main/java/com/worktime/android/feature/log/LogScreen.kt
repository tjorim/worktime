package com.worktime.android.feature.log

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.worktime.android.data.model.LabelRecord
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.domain.LoggedDay
import com.worktime.android.domain.WorkWeek
import com.worktime.android.domain.startInstant
import com.worktime.android.domain.stopInstant
import com.worktime.android.domain.weekStart
import com.worktime.android.domain.weekdayName
import com.worktime.android.domain.workWeek
import com.worktime.android.domain.workedBy
import com.worktime.android.feature.calendar.PeriodHeader
import com.worktime.android.feature.timeoff.FAB_CLEARANCE
import com.worktime.android.ui.components.AddButton
import com.worktime.android.ui.components.EmptyPane
import com.worktime.android.ui.components.ErrorNotice
import com.worktime.android.ui.components.LabelDot
import com.worktime.android.ui.components.LoadingPane
import com.worktime.android.ui.components.MINUTE_MS
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.formatDays
import com.worktime.android.ui.components.formatDuration
import com.worktime.android.ui.components.formatLongDate
import com.worktime.android.ui.components.formatTime
import com.worktime.android.ui.components.parseHexColor
import com.worktime.android.ui.components.rememberNow
import com.worktime.android.ui.theme.WorktimeSpacing
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private val BAR_HEIGHT = 72.dp
private const val LAST_DAY_OFFSET = 6L

class LogActions(
    val onShowWeek: (LocalDate) -> Unit,
    val onSelectDay: (LocalDate) -> Unit,
    val onAdd: () -> Unit,
    val onEdit: (TaskRecord) -> Unit,
    val onRefresh: () -> Unit
)

/** One week of logged time: totals per day against the hours scheduled, and the picked day's tasks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(
    state: LogUiState,
    labels: List<LabelRecord>,
    target: Duration?,
    actions: LogActions,
    zone: ZoneId = ZoneId.systemDefault()
) {
    val now by rememberNow(MINUTE_MS)
    val tasks = state.tasks
    val today = now.atZone(zone).toLocalDate()
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(state.isRefreshing, actions.onRefresh, Modifier.fillMaxSize()) {
            val week = remember(state.week, tasks, now, zone) { workWeek(state.week, tasks.orEmpty(), now, zone) }
            val day = week.days.firstOrNull { it.date == state.selectedDay } ?: week.days.first()
            val labelsById = remember(labels) { labels.associateBy { it.id } }
            ScreenList(bottomPadding = FAB_CLEARANCE) {
                item(key = "week", contentType = "week") {
                    PeriodHeader(
                        title = weekTitle(state.week, today),
                        previousLabel = "Previous week",
                        nextLabel = "Next week",
                        onPrevious = { actions.onShowWeek(state.week.minusWeeks(1)) },
                        onNext = { actions.onShowWeek(state.week.plusWeeks(1)) },
                        onToday = { actions.onShowWeek(today.weekStart()) }.takeIf { state.week != today.weekStart() }
                    )
                }
                if (state.error != null && tasks != null) {
                    item(key = "error") { ErrorNotice(state.error, actions.onRefresh) }
                }
                if (tasks == null) {
                    item(key = "status") {
                        Box(Modifier.fillParentMaxHeight(STATUS_FRACTION)) {
                            if (state.error == null) {
                                LoadingPane("Getting your time log…")
                            } else {
                                EmptyPane("Unable to load your time log", state.error, "Retry", actions.onRefresh)
                            }
                        }
                    }
                } else {
                    item(key = "summary") { WeekCard(week, day.date, target, labelsById, actions.onSelectDay) }
                    item(key = "day") { DayHeading(day) }
                    items(day.tasks, key = { it.id }, contentType = { "task" }) { task ->
                        TaskRow(task, labelsById[task.labelId], now, zone) { actions.onEdit(task) }
                    }
                }
            }
        }
        if (tasks != null) {
            AddButton(
                label = "Add task",
                onClick = actions.onAdd,
                modifier = Modifier.align(Alignment.BottomEnd).padding(WorktimeSpacing.standard)
            )
        }
    }
}

private const val STATUS_FRACTION = 0.7f

private fun weekTitle(week: LocalDate, today: LocalDate): String = when (week) {
    today.weekStart() -> "This week"
    today.weekStart().minusWeeks(1) -> "Last week"
    else -> formatDays(week, week.plusDays(LAST_DAY_OFFSET), today)
}

@Composable
private fun WeekCard(
    week: WorkWeek,
    selected: LocalDate,
    target: Duration?,
    labels: Map<String, LabelRecord>,
    onSelectDay: (LocalDate) -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(WorktimeSpacing.standard),
            verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.compactCard)
        ) {
            val total = week.total
            Column {
                Text(formatDuration(total), style = MaterialTheme.typography.headlineMedium)
                if (target != null && !target.isZero) {
                    Text(
                        text = "of ${formatDuration(target)} scheduled",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LinearProgressIndicator(
                        progress = { (total.toMinutes().toFloat() / target.toMinutes()).coerceIn(0f, 1f) },
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = WorktimeSpacing.inline)
                            .clearAndSetSemantics {}
                    )
                }
            }
            val longest = week.days.maxOf { it.total }.coerceAtLeast(FULL_BAR)
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                week.days.forEach { day ->
                    DayBar(day, day.date == selected, longest, labels, Modifier.weight(1f)) { onSelectDay(day.date) }
                }
            }
        }
    }
}

/** A bar reaches the top at eight hours, so a short day looks short even in a quiet week. */
private val FULL_BAR: Duration = Duration.ofHours(8)

@Composable
private fun DayBar(
    day: LoggedDay,
    isSelected: Boolean,
    longest: Duration,
    labels: Map<String, LabelRecord>,
    modifier: Modifier,
    onSelect: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier =
        modifier
            .clip(MaterialTheme.shapes.small)
            .background(if (isSelected) colors.primaryContainer else Color.Transparent)
            .selectable(selected = isSelected, role = Role.Tab, onClick = onSelect)
            .semantics { contentDescription = "${formatLongDate(day.date)}, ${formatDuration(day.total)}" }
            .padding(vertical = WorktimeSpacing.inline),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.tight)
    ) {
        Box(Modifier.height(BAR_HEIGHT), contentAlignment = Alignment.BottomCenter) {
            Column(Modifier.padding(horizontal = WorktimeSpacing.inline).clip(MaterialTheme.shapes.extraSmall)) {
                day.byLabel.forEach { (labelId, time) ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(BAR_HEIGHT * (time.toMinutes().toFloat() / longest.toMinutes()))
                            .background(labels[labelId]?.let { parseHexColor(it.color) } ?: colors.outline)
                    )
                }
            }
        }
        val textColor = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant
        Text(
            text = weekdayName(day.date.dayOfWeek.value).take(1),
            modifier = Modifier.clearAndSetSemantics {},
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = textColor
        )
    }
}

@Composable
private fun DayHeading(day: LoggedDay) {
    Column(Modifier.padding(top = WorktimeSpacing.inline)) {
        Text(
            text = formatLongDate(day.date),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = if (day.tasks.isEmpty()) "Nothing logged" else formatDuration(day.total),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TaskRow(task: TaskRecord, label: LabelRecord?, now: Instant, zone: ZoneId, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(WorktimeSpacing.standard),
            horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.compactCard),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (label != null) LabelDot(label)
            Column(Modifier.weight(1f)) {
                Text(task.text, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = describeTask(task, label, now, zone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(formatDuration(task.workedBy(now)), style = MaterialTheme.typography.titleMedium)
        }
    }
}

private fun describeTask(task: TaskRecord, label: LabelRecord?, now: Instant, zone: ZoneId): String {
    val start = task.startInstant()
    val times = start?.let {
        "${formatTime(it.atZone(zone))}–${task.stopInstant()?.let { s -> formatTime(s.atZone(zone)) } ?: "now"}"
    }
    return listOfNotNull(
        times,
        label?.name,
        "30 min break".takeIf { task.includesBreak },
        "planned".takeIf { start?.isAfter(now) == true }
    ).joinToString(" · ")
}
