package com.worktime.android.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worktime.android.core.auth.SessionState
import com.worktime.android.core.notifications.ReminderScheduler
import com.worktime.android.core.notifications.registerFcmTokenIfNeeded
import com.worktime.android.core.storage.NotificationPreferences
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.feature.dashboard.DashboardViewModel
import com.worktime.android.feature.dashboard.MobileActionsUiState
import com.worktime.android.feature.dashboard.ReadStatus
import com.worktime.android.feature.session.BiometricGateViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** Owns app-level integrations that do not render UI. */
@Composable
internal fun WorktimeAppEffects(
    container: WorktimeAppContainer,
    dashboardViewModel: DashboardViewModel,
    biometricGateViewModel: BiometricGateViewModel,
    sessionState: SessionState
) {
    ReconcileNotifications(container, dashboardViewModel, sessionState)
    LaunchedEffect(sessionState) {
        if (sessionState is SessionState.Authenticated) registerFcmTokenIfNeeded(container)
    }
    ShowRunningTimer(container, dashboardViewModel)
    LaunchedEffect(container, dashboardViewModel) {
        container.externalChanges.collect { dashboardViewModel.refresh() }
    }
    ObserveAppLifecycle(dashboardViewModel, biometricGateViewModel)
}

/** Passes on what the server says about the timer; a last-known or unread one changes nothing. */
@Composable
private fun ShowRunningTimer(container: WorktimeAppContainer, viewModel: DashboardViewModel) {
    LaunchedEffect(container, viewModel) {
        viewModel.actionsState
            .filter { it.timerStatus == ReadStatus.Confirmed }
            .map { it.runningTask }
            .distinctUntilChanged()
            .collect { container.homeSurfaces.onTimerRead(it) }
    }
}

@Composable
private fun ReconcileNotifications(
    container: WorktimeAppContainer,
    viewModel: DashboardViewModel,
    sessionState: SessionState
) {
    val context = LocalContext.current
    val scheduler = remember { ReminderScheduler(context.applicationContext) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actionsState by viewModel.actionsState.collectAsStateWithLifecycle()
    val preferences by container.notificationPreferencesStore.preferences.collectAsStateWithLifecycle(
        initialValue = NotificationPreferences()
    )
    LaunchedEffect(sessionState, uiState, actionsState, preferences) {
        // Prevent a forced logout racing cancellation and re-arming a reminder.
        if (sessionState is SessionState.LoggedOut) return@LaunchedEffect
        val dashboard = (uiState as? DashboardUiState.Success)?.dashboard ?: return@LaunchedEffect
        scheduler.reconcileFrom(
            dashboard.identity.id,
            actionsState,
            preferences.plannedTasksEnabled,
            preferences.timeTrackingEnabled
        )
    }
    // Sign-out cleanup lives in WorktimeAndroidApplication so it also runs without a screen.
}

/**
 * Re-arms the reminder alarms from the latest task reads. [ReminderScheduler.reconcile] cancels an
 * alarm whenever it's handed a null task, so a kind whose read hasn't succeeded yet is flagged
 * unknown and keeps what was scheduled earlier (unless that reminder was switched off, which always
 * cancels). Confirmed reads, including a confirmed absence, schedule or cancel as usual, and a later
 * failure keeps the last-known task, which re-arms identically (#2093).
 */
internal fun ReminderScheduler.reconcileFrom(
    accountId: Int,
    actions: MobileActionsUiState,
    plannedTasksEnabled: Boolean,
    timersEnabled: Boolean
) {
    reconcile(
        accountId,
        actions.plannedTask,
        actions.runningTask,
        plannedTasksEnabled,
        timersEnabled,
        plannedTaskKnown = actions.plannedTaskStatus != ReadStatus.Unknown,
        timerKnown = actions.timerStatus != ReadStatus.Unknown
    )
}

@Composable
private fun ObserveAppLifecycle(
    dashboardViewModel: DashboardViewModel,
    biometricGateViewModel: BiometricGateViewModel
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, dashboardViewModel, biometricGateViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    biometricGateViewModel.onAppResumed(System.currentTimeMillis())
                    dashboardViewModel.onAppForegrounded()
                }
                Lifecycle.Event.ON_STOP -> {
                    biometricGateViewModel.onAppBackgrounded(System.currentTimeMillis())
                    dashboardViewModel.onAppBackgrounded()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}
