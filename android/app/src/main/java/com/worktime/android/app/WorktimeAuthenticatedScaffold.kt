package com.worktime.android.app

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.worktime.android.app.navigation.WorktimeDestination
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.feature.dashboard.DashboardViewModel
import com.worktime.android.feature.log.TaskEditorActions
import com.worktime.android.feature.log.TaskEditorSheet
import com.worktime.android.feature.session.BiometricGateViewModel
import com.worktime.android.feature.timeoff.TimeOffEditorSheet
import com.worktime.android.ui.components.CappedFontScale
import com.worktime.android.ui.components.UiMessage
import com.worktime.android.ui.components.formatDate
import com.worktime.android.ui.components.formatLongDate
import com.worktime.android.ui.components.isLargeText
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
internal fun WorktimeAuthenticatedScaffold(
    container: WorktimeAppContainer,
    dashboardViewModel: DashboardViewModel,
    biometricGateViewModel: BiometricGateViewModel,
    initialDestination: String,
    pendingDestination: String?,
    onPendingDestinationConsumed: () -> Unit
) {
    val models = rememberScreenModels(container, dashboardViewModel)
    val navController = rememberNavController()
    val startDestination = WorktimeDestination.fromRoute(initialDestination)
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = backStackEntry?.destination?.route?.let(WorktimeDestination::fromRoute) ?: startDestination
    val snackbarHostState = remember { SnackbarHostState() }
    val timeOffEnabled = rememberTimeOffEnabled(dashboardViewModel)

    ShowActionMessages(dashboardViewModel, snackbarHostState)
    ShowMessages(models.planner.messages, snackbarHostState)
    ShowMessages(models.log.messages, snackbarHostState)

    LaunchedEffect(pendingDestination, navController) {
        val destination = pendingDestination ?: return@LaunchedEffect
        navController.open(WorktimeDestination.fromRoute(destination))
        onPendingDestinationConsumed()
    }

    Scaffold(
        topBar = {
            WorktimeTopBar(
                current = current,
                onOpenAccount = {
                    navController.navigate(WorktimeDestination.Account.route) { launchSingleTop = true }
                },
                onBack = { if (!navController.popBackStack()) navController.open(WorktimeDestination.Today) }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            WorktimeBottomBar(WorktimeDestination.tabs(timeOffEnabled), current.route) {
                navController.open(WorktimeDestination.fromRoute(it))
            }
        }
    ) { paddingValues ->
        NavHost(
            navController = navController,
            startDestination = startDestination.route,
            modifier =
            Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .imePadding(),
            // Tabs are peers, so they swap with a quick fade; the default 700 ms one feels slow.
            enterTransition = { fadeIn(tween(TAB_FADE_MS)) },
            exitTransition = { fadeOut(tween(TAB_FADE_MS)) }
        ) {
            composable(WorktimeDestination.Today.route) {
                TodayDestination(container, models) { navController.open(WorktimeDestination.Calendar) }
            }
            composable(WorktimeDestination.Calendar.route) { CalendarDestination(models.planner, timeOffEnabled) }
            composable(WorktimeDestination.TimeOff.route) { TimeOffDestination(models.planner) }
            composable(WorktimeDestination.Log.route) { LogDestination(models) }
            composable(WorktimeDestination.TeamStatus.route) { TeamStatusDestination(dashboardViewModel) }
            composable(WorktimeDestination.Account.route) {
                AccountDestination(container, dashboardViewModel, biometricGateViewModel)
            }
        }
    }
    OpenEditors(models)
}

private const val TAB_FADE_MS = 120

private fun NavController.open(destination: WorktimeDestination) {
    navigate(destination.route) {
        launchSingleTop = true
        restoreState = true
        popUpTo(graph.startDestinationId) { saveState = true }
    }
}

/** On until the dashboard says otherwise, so the bar doesn't gain a tab while loading. */
@Composable
private fun rememberTimeOffEnabled(viewModel: DashboardViewModel): Boolean {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    return (uiState as? DashboardUiState.Success)?.dashboard?.workContext?.featureFlags?.timeOffEnabled != false
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorktimeTopBar(current: WorktimeDestination, onOpenAccount: () -> Unit, onBack: () -> Unit) {
    val today = LocalDate.now()
    TopAppBar(
        title = {
            Text(
                text =
                when {
                    current != WorktimeDestination.Today -> current.label
                    isLargeText() -> formatDate(today)
                    else -> formatLongDate(today)
                },
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        navigationIcon = {
            if (!current.isTab) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        },
        actions = {
            if (current.isTab) {
                IconButton(onClick = onOpenAccount) {
                    Icon(WorktimeDestination.Account.icon, contentDescription = "Account")
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
    )
}

/** Both forms can be opened from more than one screen, so they sit above the navigation. */
@Composable
private fun OpenEditors(models: ScreenModels) {
    val planner by models.planner.state.collectAsStateWithLifecycle()
    planner.editor?.let { editor ->
        TimeOffEditorSheet(
            editor = editor,
            entries = planner.entries,
            onChange = models.planner::onDraftChanged,
            onSave = models.planner::saveEditor,
            onDelete = models.planner::delete,
            onDismiss = models.planner::closeEditor
        )
    }
    val log by models.log.state.collectAsStateWithLifecycle()
    log.editor?.let { editor ->
        val actions by models.dashboard.actionsState.collectAsStateWithLifecycle()
        TaskEditorSheet(
            editor = editor,
            labels = actions.labels,
            createdLabelId = actions.createdLabelId,
            labelProblem = actions.message.takeIf { actions.messageIsError },
            actions =
            remember(models) {
                TaskEditorActions(
                    onChange = models.log::onFormChanged,
                    onSave = models.log::saveEditor,
                    onDelete = models.log::deleteTask,
                    onDismiss = models.log::closeEditor,
                    onCreateLabel = models.dashboard::createLabel
                )
            }
        )
    }
}

@Composable
private fun ShowMessages(messages: Flow<UiMessage>, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(messages) {
        messages.collect { message ->
            // The newest outcome is the one worth reading; without this an Undo would wait behind older ones.
            snackbarHostState.currentSnackbarData?.dismiss()
            launch {
                val result =
                    snackbarHostState.showSnackbar(
                        message = message.text,
                        actionLabel = "Undo".takeIf { message.onUndo != null },
                        duration = if (message.onUndo != null) SnackbarDuration.Long else SnackbarDuration.Short
                    )
                if (result == SnackbarResult.ActionPerformed) message.onUndo?.invoke()
            }
        }
    }
}

/** Shows the outcome of an action wherever the user is, instead of in a card they may not have scrolled to. */
@Composable
private fun ShowActionMessages(viewModel: DashboardViewModel, snackbarHostState: SnackbarHostState) {
    val actionsState by viewModel.actionsState.collectAsStateWithLifecycle()
    val message = actionsState.message
    LaunchedEffect(message) {
        if (message.isNullOrBlank()) return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.onMessageShown()
    }
}

@Composable
internal fun WorktimeBottomBar(
    destinations: List<WorktimeDestination>,
    currentRoute: String,
    onNavigate: (String) -> Unit
) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        destinations.forEach { destination ->
            NavigationBarItem(
                selected = currentRoute == destination.route,
                onClick = { onNavigate(destination.route) },
                // Decorative: the visible label already names the tab, so a description would be read twice.
                icon = { Icon(destination.icon, contentDescription = null) },
                label = {
                    CappedFontScale { Text(destination.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            )
        }
    }
}
