package com.worktime.android.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import com.worktime.android.feature.calendar.PlannerViewModel
import com.worktime.android.feature.dashboard.DashboardViewModel
import com.worktime.android.feature.log.LogViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

/** The view models behind the signed-in screens. */
internal class ScreenModels(val dashboard: DashboardViewModel, val planner: PlannerViewModel, val log: LogViewModel)

@Composable
internal fun rememberScreenModels(container: WorktimeAppContainer, dashboard: DashboardViewModel): ScreenModels {
    val planner: PlannerViewModel =
        viewModel(
            factory =
            PlannerViewModel.factory(container.plannerRepository, onPlanSaved = container::onPlanSaved)
        )
    val log: LogViewModel = viewModel(factory = LogViewModel.factory(container.plannerRepository))
    // The dashboard owns pull-to-refresh, live updates and reconnects; the others follow each of its reads.
    LaunchedEffect(dashboard, planner, log) {
        dashboard.dataVersion.drop(1).collect {
            planner.refresh()
            log.refresh()
        }
    }
    LaunchedEffect(dashboard, log) { log.changes.collect { dashboard.refreshActions() } }
    LaunchedEffect(dashboard, log) {
        dashboard.actionsState.map { it.runningTask }.distinctUntilChanged().drop(1).collect { log.refresh() }
    }
    return remember(dashboard, planner, log) { ScreenModels(dashboard, planner, log) }
}
