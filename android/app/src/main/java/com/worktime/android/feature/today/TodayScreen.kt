package com.worktime.android.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.worktime.android.feature.calendar.PlannerUiState
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.feature.dashboard.MobileActionsUiState
import com.worktime.android.ui.components.LocalDateSaver
import com.worktime.android.ui.components.ReadModelScreen
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.theme.WorktimeSpacing
import java.time.LocalDate

@Composable
fun TodayScreen(
    uiState: DashboardUiState,
    actionsState: MobileActionsUiState,
    onRetry: () -> Unit,
    onStartTracking: (String, String) -> Unit,
    onStopTracking: (String) -> Unit,
    onUpdateTask: (String, String?, String?) -> Unit,
    onSetWorkLocation: (LocalDate, String, String?) -> Unit,
    onDeleteWorkLocation: (LocalDate) -> Unit,
    onCreateLabel: (String, String) -> Unit,
    planner: PlannerUiState = PlannerUiState(),
    onOpenCalendar: () -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = onRetry,
    onOpenWebSettings: () -> Unit = {},
    reminderPermissionPrompt: @Composable () -> Unit = {}
) {
    ReadModelScreen(
        title = "Today",
        uiState = uiState,
        onRetry = onRetry,
        isRefreshing = isRefreshing,
        onRefresh = onRefresh
    ) { dashboard ->
        var workLocationDate by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf(LocalDate.now()) }
        val preferences = actionsState.workLocationPreferences

        ScreenList {
            item(key = "shift") { ShiftCard(dashboard, planner, onOpenWebSettings) }
            if (planner.shifts.isNotEmpty()) {
                item(key = "week") { WeekStrip(planner, LocalDate.now(), onOpenCalendar) }
            }
            item(key = "timer") {
                // One item, so the prompt leaves no gap behind while there is nothing to ask.
                Column(verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.compactCard)) {
                    TimeTrackingCard(
                        actionsState = actionsState,
                        onRetry = onRetry,
                        onStart = onStartTracking,
                        onStop = onStopTracking,
                        onUpdate = onUpdateTask,
                        onCreateLabel = onCreateLabel
                    )
                    reminderPermissionPrompt()
                }
            }
            item(key = "location") {
                WorkLocationCard(
                    date = workLocationDate,
                    onDateSelected = { workLocationDate = it },
                    locations = actionsState.weeklyWorkLocations,
                    isSubmitting = actionsState.isSubmitting,
                    homeCountryCode = preferences.homeCountry,
                    officeCountryCode = preferences.officeCountry,
                    onSet = onSetWorkLocation,
                    onDelete = onDeleteWorkLocation
                )
            }
        }
    }
}
