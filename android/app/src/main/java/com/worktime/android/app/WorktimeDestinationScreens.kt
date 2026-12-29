package com.worktime.android.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.worktime.android.core.config.WebEntryPoint
import com.worktime.android.core.storage.NotificationPreferences
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.toDraft
import com.worktime.android.domain.weeklyTarget
import com.worktime.android.feature.calendar.CalendarScreen
import com.worktime.android.feature.calendar.PlannerViewModel
import com.worktime.android.feature.dashboard.DashboardViewModel
import com.worktime.android.feature.log.LogActions
import com.worktime.android.feature.log.LogScreen
import com.worktime.android.feature.session.BiometricGateViewModel
import com.worktime.android.feature.settings.AccountScreen
import com.worktime.android.feature.teamstatus.TeamStatusScreen
import com.worktime.android.feature.timeoff.TimeOffScreen
import com.worktime.android.feature.today.TodayScreen
import com.worktime.android.ui.components.NotificationPermissionCard
import com.worktime.android.ui.components.openNotificationSettings
import com.worktime.android.ui.components.tryOpenUri
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

@Composable
internal fun CalendarDestination(viewModel: PlannerViewModel, timeOffEnabled: Boolean) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CalendarScreen(
        state = state,
        timeOffEnabled = timeOffEnabled,
        onMonthShown = viewModel::ensureMonth,
        onRefresh = viewModel::refreshFromUser,
        onAddTimeOff = viewModel::edit,
        onEditTimeOff = { viewModel.edit(it.toDraft()) }
    )
}

@Composable
internal fun TimeOffDestination(viewModel: PlannerViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TimeOffScreen(
        state = state,
        onAdd = { viewModel.edit(TimeOffDraft(start = LocalDate.now())) },
        onEdit = { viewModel.edit(it.toDraft()) },
        onRefresh = viewModel::refreshFromUser
    )
}

@Composable
internal fun LogDestination(models: ScreenModels) {
    val state by models.log.state.collectAsStateWithLifecycle()
    val actionsState by models.dashboard.actionsState.collectAsStateWithLifecycle()
    val planner by models.planner.state.collectAsStateWithLifecycle()
    LaunchedEffect(models) { models.log.onOpened() }
    // The week's scheduled hours come from the same shifts and time off the calendar shows.
    LaunchedEffect(state.week, planner.loadedMonths) { models.planner.ensureMonth(YearMonth.from(state.week)) }
    val target =
        remember(state.week, planner.shifts, planner.holidays, planner.timeOff) {
            weeklyTarget(state.week, planner.shifts, planner.holidays, planner.entries)
        }
    val actions =
        remember(models) {
            LogActions(
                onShowWeek = models.log::showWeek,
                onSelectDay = models.log::selectDay,
                onAdd = models.log::addTask,
                onEdit = models.log::editTask,
                onRefresh = models.log::refreshFromUser
            )
        }
    LogScreen(state, actionsState.labels, target, actions)
}

@Composable
internal fun TeamStatusDestination(viewModel: DashboardViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    TeamStatusScreen(uiState, viewModel::refresh, isRefreshing, viewModel::refreshFromUser)
}

@Composable
internal fun TodayDestination(container: WorktimeAppContainer, models: ScreenModels, onOpenCalendar: () -> Unit) {
    val viewModel = models.dashboard
    val planner by models.planner.state.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actionsState by viewModel.actionsState.collectAsStateWithLifecycle()
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val apiBaseUrlOverride by container.apiBaseUrlOverrideStore.override.collectAsStateWithLifecycle(
        initialValue = null
    )
    val uriHandler = LocalUriHandler.current
    TodayScreen(
        uiState = uiState,
        actionsState = actionsState,
        planner = planner,
        onOpenCalendar = onOpenCalendar,
        onRetry = viewModel::refresh,
        isRefreshing = isRefreshing,
        onRefresh = viewModel::refreshFromUser,
        onOpenWebSettings = {
            val webBaseUrl = apiBaseUrlOverride ?: container.appConfig.apiBaseUrl
            uriHandler.tryOpenUri(WebEntryPoint.Settings.url(webBaseUrl))
        },
        onStartTracking = viewModel::startTimeTracking,
        onStopTracking = viewModel::stopTimeTracking,
        onUpdateTask = viewModel::updateTask,
        onSetWorkLocation = viewModel::setWorkLocation,
        onDeleteWorkLocation = viewModel::deleteWorkLocation,
        onCreateLabel = viewModel::createLabel,
        reminderPermissionPrompt = { ReminderPermissionPrompt(container) }
    )
}

@Composable
internal fun AccountDestination(
    container: WorktimeAppContainer,
    dashboardViewModel: DashboardViewModel,
    biometricGateViewModel: BiometricGateViewModel
) {
    val uiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notifications by container.notificationPreferencesStore.preferences.collectAsStateWithLifecycle(
        initialValue = NotificationPreferences()
    )
    val apiBaseUrlOverride by container.apiBaseUrlOverrideStore.override.collectAsStateWithLifecycle(
        initialValue = null
    )
    val biometricPreferences by biometricGateViewModel.preferences.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    AccountScreen(
        uiState = uiState,
        appConfig = container.appConfig,
        oidcConfig = container.oidcConfig,
        notificationPreferences = notifications,
        apiBaseUrlOverride = apiBaseUrlOverride,
        onApiBaseUrlOverrideSave = { url ->
            scope.launch {
                container.apiBaseUrlOverrideStore.setOverride(url)
                dashboardViewModel.refresh()
            }
        },
        onApiBaseUrlOverrideClear = {
            scope.launch {
                container.apiBaseUrlOverrideStore.clearOverride()
                dashboardViewModel.refresh()
            }
        },
        onPlannedTaskNotificationsChanged = { enabled ->
            scope.launch { container.notificationPreferencesStore.setPlannedTasksEnabled(enabled) }
        },
        onTimeTrackingNotificationsChanged = { enabled ->
            scope.launch { container.notificationPreferencesStore.setTimeTrackingEnabled(enabled) }
        },
        biometricLockPreferences = biometricPreferences,
        onBiometricLockEnabledChanged = biometricGateViewModel::setLockEnabled,
        onBiometricIdleTimeoutChanged = biometricGateViewModel::setIdleTimeoutMinutes,
        onOpenNotificationSettings = { openNotificationSettings(context) },
        onLogout = dashboardViewModel::logout
    )
}

/** Prompts for the notification permission only while a reminder is switched on and would need it. */
@Composable
private fun ReminderPermissionPrompt(container: WorktimeAppContainer) {
    val notifications by container.notificationPreferencesStore.preferences.collectAsStateWithLifecycle(
        initialValue = NotificationPreferences()
    )
    val scope = rememberCoroutineScope()
    if (notifications.plannedTasksEnabled || notifications.timeTrackingEnabled) {
        NotificationPermissionCard(
            permissionRequested = notifications.permissionRequested,
            onPermissionRequested = {
                scope.launch { container.notificationPreferencesStore.markPermissionRequested() }
            }
        )
    }
}
