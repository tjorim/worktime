package com.worktime.android.feature.calendar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.countryName
import com.worktime.android.feature.timeoff.TimeOffRow
import com.worktime.android.ui.components.ErrorNotice
import com.worktime.android.ui.components.LocalDateSaver
import com.worktime.android.ui.components.ShiftBadge
import com.worktime.android.ui.components.formatLongDate
import com.worktime.android.ui.components.formatMonth
import com.worktime.android.ui.theme.WorktimeSpacing
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.launch

private val FIRST_MONTH: YearMonth = YearMonth.of(2000, 1)
private const val MONTH_COUNT = 1200

private fun pageOf(month: YearMonth): Int = ChronoUnit.MONTHS.between(FIRST_MONTH, month).toInt()

private fun monthOf(page: Int): YearMonth = FIRST_MONTH.plusMonths(page.toLong())

/** A swipeable month of the user's own shifts, time off and public holidays, with the picked day below it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    state: PlannerUiState,
    timeOffEnabled: Boolean,
    onMonthShown: (YearMonth) -> Unit,
    onRefresh: () -> Unit,
    onAddTimeOff: (TimeOffDraft) -> Unit,
    onEditTimeOff: (TimeOffEntry) -> Unit,
    today: LocalDate = LocalDate.now()
) {
    var selected by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf(today) }
    val pager = rememberPagerState(pageOf(YearMonth.from(selected))) { MONTH_COUNT }
    val scope = rememberCoroutineScope()
    val month = monthOf(pager.currentPage)
    val backToToday: () -> Unit = {
        selected = today
        scope.launch { pager.animateScrollToPage(pageOf(YearMonth.from(today))) }
    }
    LaunchedEffect(pager.settledPage, state.loadedMonths) { onMonthShown(monthOf(pager.settledPage)) }

    PullToRefreshBox(state.isRefreshing, onRefresh, Modifier.fillMaxSize()) {
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = WorktimeSpacing.standard)
                .padding(bottom = WorktimeSpacing.section),
            verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)
        ) {
            PeriodHeader(
                title = formatMonth(month),
                previousLabel = "Previous month",
                nextLabel = "Next month",
                onPrevious = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } },
                onNext = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                onToday = backToToday.takeIf { month != YearMonth.from(today) || selected != today }
            )
            (state.error ?: state.holidayError)?.let { ErrorNotice(it, onRefresh) }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(WorktimeSpacing.tight)) {
                    val isLoading = month !in state.loadedMonths && state.error == null && state.shifts.isEmpty()
                    // Keeps its room either way, so the month doesn't jump when loading ends.
                    Box(Modifier.fillMaxWidth()) {
                        WeekdayRow()
                        if (isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    HorizontalPager(state = pager, beyondViewportPageCount = 1, key = { it }) { page ->
                        MonthGrid(
                            month = monthOf(page),
                            state = state,
                            today = today,
                            selected = selected,
                            onSelect = { selected = it }
                        )
                    }
                }
            }
            DayDetails(selected, state, timeOffEnabled, onAddTimeOff, onEditTimeOff)
        }
    }
}

/** "‹ title ›" for the month and the week being shown; [onToday] is null while today is already in view. */
@Composable
fun PeriodHeader(
    title: String,
    previousLabel: String,
    nextLabel: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: (() -> Unit)?
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = title,
            modifier =
            Modifier.weight(1f).semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
            style = MaterialTheme.typography.titleLarge
        )
        if (onToday != null) TextButton(onClick = onToday) { Text("Today") }
        IconButton(onClick = onPrevious) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = previousLabel)
        }
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = nextLabel)
        }
    }
}

@Composable
private fun DayDetails(
    day: LocalDate,
    state: PlannerUiState,
    timeOffEnabled: Boolean,
    onAddTimeOff: (TimeOffDraft) -> Unit,
    onEditTimeOff: (TimeOffEntry) -> Unit
) {
    Text(
        text = formatLongDate(day),
        modifier = Modifier.padding(top = WorktimeSpacing.inline).semantics { heading() },
        style = MaterialTheme.typography.titleMedium
    )
    val shift = state.shifts[day]
    Row(
        horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (shift != null) {
            ShiftBadge(shift.shift)
            if (shift.shift.isWorking) Muted(shift.shiftCode)
        } else {
            Muted(
                if (YearMonth.from(day) in state.loadedMonths) {
                    "Choose your schedule and team on the web to see your shifts."
                } else {
                    "Shift not loaded"
                }
            )
        }
    }
    state.holidays[day]?.let { name ->
        val country = state.holidayCountry?.let { " (${countryName(it)})" }.orEmpty()
        Text("Public holiday$country: $name", style = MaterialTheme.typography.bodyLarge)
    }
    if (timeOffEnabled) {
        state.entriesOn(day).forEach { entry ->
            TimeOffRow(entry, isNow = false, onClick = { onEditTimeOff(entry) })
        }
        OutlinedButton(onClick = { onAddTimeOff(TimeOffDraft(start = day)) }) { Text("Add time off") }
    }
}

@Composable
private fun Muted(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
