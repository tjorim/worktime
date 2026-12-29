package com.worktime.android.feature.today

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.feature.dashboard.MobileActionsUiState
import com.worktime.android.ui.components.LocalDateSaver
import com.worktime.android.ui.components.ReadModelScreen
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.formatDate
import com.worktime.android.ui.components.formatInstant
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

        ScreenList(
            title = "Today",
            subtitle = "${formatDate(LocalDate.now().toString())} · updated ${formatInstant(dashboard.asOf)}"
        ) {
            item(key = "shift") { ShiftCard(dashboard, onOpenWebSettings) }
            item(key = "timer") {
                TimeTrackingCard(
                    actionsState = actionsState,
                    onRetry = onRetry,
                    onStart = onStartTracking,
                    onStop = onStopTracking,
                    onUpdate = onUpdateTask,
                    onCreateLabel = onCreateLabel
                )
            }
            item(key = "reminders") { reminderPermissionPrompt() }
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
