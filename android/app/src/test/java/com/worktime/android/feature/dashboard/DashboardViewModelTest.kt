package com.worktime.android.feature.dashboard

import android.content.Intent
import app.cash.turbine.test
import com.worktime.android.core.auth.SessionState
import com.worktime.android.core.sync.SyncSignalTransport
import com.worktime.android.data.model.CurrentStatus
import com.worktime.android.data.model.DashboardResponse
import com.worktime.android.data.model.FeatureFlags
import com.worktime.android.data.model.Identity
import com.worktime.android.data.model.LabelRecord
import com.worktime.android.data.model.NextShifts
import com.worktime.android.data.model.SyncStatusResponse
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.model.TeamStatus
import com.worktime.android.data.model.TemplateRecord
import com.worktime.android.data.model.TimeOffSummary
import com.worktime.android.data.model.WorkContext
import com.worktime.android.data.model.WorkLocationRecord
import com.worktime.android.data.repository.CachedDashboard
import com.worktime.android.data.repository.DashboardLoadResult
import com.worktime.android.data.repository.DashboardRepository
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.WorkLocationPreferences
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // one scenario per view-model behaviour, sharing a single repository fake
class DashboardViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        kotlinx.coroutines.Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        kotlinx.coroutines.Dispatchers.resetMain()
    }

    @Test
    fun startsInLoadingAndThenPublishesSuccess() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard())
            )

        val viewModel = DashboardViewModel(repository)
        viewModel.uiState.test {
            assertEquals(DashboardUiState.Loading, awaitItem())
            advanceUntilIdle()
            assertTrue(awaitItem() is DashboardUiState.Success)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun publishesLoggedOutStateFromRepository() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.LoggedOut)

        val viewModel = DashboardViewModel(repository)

        advanceUntilIdle()
        assertEquals(DashboardUiState.LoggedOut, viewModel.uiState.value)
    }

    @Test
    fun publishesErrorState() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Error("Unable to load Worktime data (500)")
            )

        val viewModel = DashboardViewModel(repository)

        advanceUntilIdle()
        assertEquals(
            DashboardUiState.Error("Unable to load Worktime data (500)"),
            viewModel.uiState.value
        )
    }

    @Test
    fun staysLoadingWhileRequestIsPending() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                gate = gate
            )

        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        assertEquals(DashboardUiState.Loading, viewModel.uiState.value)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value is DashboardUiState.Success)
    }

    @Test
    fun showsCachedDashboardAsStaleWhileFetchingFreshDataOnColdStart() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val cached = CachedDashboard(sampleDashboard(), cachedAt = "2026-05-26T10:00:00Z")
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                gate = gate,
                cachedDashboardResult = cached
            )

        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is DashboardUiState.Success)
        assertEquals("2026-05-26T10:00:00Z", (state as DashboardUiState.Success).staleAsOf)

        gate.complete(Unit)
        advanceUntilIdle()

        val finalState = viewModel.uiState.value
        assertTrue(finalState is DashboardUiState.Success)
        assertEquals(null, (finalState as DashboardUiState.Success).staleAsOf)
    }

    @Test
    fun surfacesValidationMessageForMutationFailures() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                startTrackingResult = MutationResult.ValidationError("Request validation failed")
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.startTimeTracking("Focus work", "label-1")
        advanceUntilIdle()

        assertEquals("Request validation failed", viewModel.actionsState.value.message)
    }

    @Test
    fun logoutKeepsLocalSessionUntilTheProviderFlowReturns() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                logoutIntentResult = mockk<Intent>()
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.logout()
        advanceUntilIdle()

        // The browser is still open. Reporting "signed out" here would leave the provider
        // session alive behind a signed-out UI, and the next sign-in would then complete
        // with no credential prompt.
        assertNotEquals(DashboardUiState.LoggedOut, viewModel.uiState.value)
        assertEquals(0, repository.completeLogoutCallCount)
    }

    @Test
    fun logoutEmitsTheProviderIntentForTheUiToLaunch() = runTest(dispatcher) {
        val intent = mockk<Intent>()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                logoutIntentResult = intent
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.logoutIntent.test {
            viewModel.logout()
            advanceUntilIdle()
            assertEquals(intent, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun logoutCompletesOnceTheFlowFinishesRegardlessOfOutcome() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                logoutIntentResult = mockk<Intent>()
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.logout()
        advanceUntilIdle()
        viewModel.onLogoutFlowFinished()
        advanceUntilIdle()

        assertEquals(DashboardUiState.LoggedOut, viewModel.uiState.value)
        assertEquals(1, repository.completeLogoutCallCount)
    }

    @Test
    fun logoutCompletesImmediatelyWhenThereIsNoProviderFlowToRun() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                logoutIntentResult = null
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.logout()
        advanceUntilIdle()

        assertEquals(DashboardUiState.LoggedOut, viewModel.uiState.value)
        assertEquals(1, repository.completeLogoutCallCount)
    }

    @Test
    fun refreshActionsPopulatesLabelsAndTemplates() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                listLabelsResult = MutationResult.Success(listOf(sampleLabel())),
                listTemplatesResult = MutationResult.Success(listOf(sampleTemplate())),
                workLocationPreferencesResult =
                MutationResult.Success(WorkLocationPreferences(homeCountry = "BE", officeCountry = "NL"))
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        assertEquals(listOf(sampleLabel()), viewModel.actionsState.value.labels)
        assertEquals(listOf(sampleTemplate()), viewModel.actionsState.value.templates)
        assertEquals(
            WorkLocationPreferences(homeCountry = "BE", officeCountry = "NL"),
            viewModel.actionsState.value.workLocationPreferences
        )
    }

    @Test
    fun refreshActionsCoalescesOverlappingCallsToTheLatestResult() = runTest(dispatcher) {
        val staleCallGate = CompletableDeferred<Unit>()
        var listLabelsCallCount = 0
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                listLabelsProvider = {
                    listLabelsCallCount++
                    if (listLabelsCallCount == 1) {
                        // The first (stale) call never resolves before it's canceled below --
                        // if it were still applied afterwards, this test would see "Stale" win.
                        staleCallGate.await()
                        MutationResult.Success(listOf(sampleLabel().copy(name = "Stale")))
                    } else {
                        MutationResult.Success(listOf(sampleLabel().copy(name = "Fresh")))
                    }
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle() // init's refresh() starts refreshActions(), which blocks on staleCallGate

        viewModel.refreshActions() // overlapping call: cancels the first, in-flight one
        advanceUntilIdle()

        assertEquals("Fresh", viewModel.actionsState.value.labels.single().name)

        staleCallGate.complete(Unit)
        advanceUntilIdle()

        assertEquals("Fresh", viewModel.actionsState.value.labels.single().name)
    }

    @Test
    fun subscribesToSyncSignalTransportOnlyWhileForegroundedAndAuthenticated() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        advanceUntilIdle()
        assertEquals(0, transport.subscribeCallCount)

        viewModel.onAppForegrounded()
        advanceUntilIdle()
        assertEquals(1, transport.subscribeCallCount)
        assertEquals(0, transport.unsubscribeCallCount)

        viewModel.onAppBackgrounded()
        advanceUntilIdle()
        assertEquals(1, transport.subscribeCallCount)
        assertEquals(1, transport.unsubscribeCallCount)

        // Re-foregrounding opens a fresh subscription rather than reusing the torn-down one.
        viewModel.onAppForegrounded()
        advanceUntilIdle()
        assertEquals(2, transport.subscribeCallCount)
    }

    @Test
    fun syncSignalUnsubscribesWhenSessionBecomesLoggedOut() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        advanceUntilIdle()

        viewModel.onAppForegrounded()
        advanceUntilIdle()
        assertEquals(1, transport.subscribeCallCount)

        repository.sessionState.value = SessionState.LoggedOut
        advanceUntilIdle()
        assertEquals(1, transport.unsubscribeCallCount)
    }

    @Test
    fun syncSignalTriggersRefreshWhenNewerThanTheStoredCursor() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)
        assertEquals("2026-05-26T12:00:00Z", viewModel.actionsState.value.syncStatus?.serverTimestamp)

        viewModel.onAppForegrounded()
        advanceUntilIdle()

        transport.emit("2026-05-26T13:00:00Z")
        advanceUntilIdle()

        assertEquals(2, repository.loadDashboardCallCount)
    }

    @Test
    fun syncSignalSkipsRefreshWhenNotNewerThanTheStoredCursor() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)

        viewModel.onAppForegrounded()
        advanceUntilIdle()

        transport.emit("2026-05-26T12:00:00Z") // equal to the stored cursor
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)

        transport.emit("2026-05-26T11:00:00Z") // older than the stored cursor
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)
    }

    @Test
    fun syncSignalForceRefreshSentinelBypassesTheCursorComparison() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)
        assertEquals("2026-05-26T12:00:00Z", viewModel.actionsState.value.syncStatus?.serverTimestamp)

        viewModel.onAppForegrounded()
        advanceUntilIdle()

        // Would be skipped as "not newer" if compared like a real timestamp against the cursor
        // above -- the sentinel must bypass that comparison entirely (#1201 reconnect catch-up).
        transport.emit(SyncSignalTransport.FORCE_REFRESH_SIGNAL)
        advanceUntilIdle()

        assertEquals(2, repository.loadDashboardCallCount)
    }

    @Test
    fun syncSignalIgnoresAnUnparseableTimestamp() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)

        viewModel.onAppForegrounded()
        advanceUntilIdle()

        transport.emit("not-a-timestamp")
        advanceUntilIdle()

        assertEquals(1, repository.loadDashboardCallCount)
    }

    @Test
    fun createLabelSurfacesConflictMessage() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                createLabelResult = MutationResult.ValidationError("Label name must be unique")
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.createLabel("Focus", "#FF0000")
        advanceUntilIdle()

        assertEquals("Label name must be unique", viewModel.actionsState.value.message)
    }

    @Test
    fun createdLabelIsOfferedAndMarkedForSelection() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                listLabelsProvider = { MutationResult.Error("offline") }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.createLabel("Focus", "#FF0000")
        advanceUntilIdle()

        // Known from the write itself, even though reading the labels back fails.
        assertEquals(listOf(sampleLabel()), viewModel.actionsState.value.labels)
        assertEquals(sampleLabel().id, viewModel.actionsState.value.createdLabelId)
    }

    @Test
    fun aShownMessageIsNotShownAgain() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        viewModel.startTimeTracking("Focus", "label-1")
        advanceUntilIdle()
        assertEquals("Timer started", viewModel.actionsState.value.message)

        viewModel.onMessageShown()

        assertEquals(null, viewModel.actionsState.value.message)
    }

    @Test
    fun pullToRefreshIndicatorEndsWithTheRefreshThatReplacedIt() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        assertEquals(false, viewModel.isRefreshing.value)

        repository.gate = gate
        viewModel.refreshFromUser()
        runCurrent()
        viewModel.refresh()
        runCurrent()
        assertEquals(true, viewModel.isRefreshing.value)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, viewModel.isRefreshing.value)
    }

    @Test
    fun returningToTheAppRetriesAFailedFirstLoadButNotOneStillRunning() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                gate = gate,
                loadDashboardProvider = { call ->
                    if (call == 1) DashboardLoadResult.Error("down") else DashboardLoadResult.Success(sampleDashboard())
                }
            )
        val viewModel = DashboardViewModel(repository)
        runCurrent()
        viewModel.onAppForegrounded()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)
        assertTrue(viewModel.uiState.value is DashboardUiState.Error)

        viewModel.onAppForegrounded()
        advanceUntilIdle()

        assertEquals(2, repository.loadDashboardCallCount)
        assertTrue(viewModel.uiState.value is DashboardUiState.Success)
    }

    @Test
    fun returningToTheAppReloadsOnlyDataThatHasAged() = runTest(dispatcher) {
        var now = Instant.parse("2026-05-26T12:00:00Z")
        val clock = mockk<Clock> { every { instant() } answers { now } }
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val viewModel = DashboardViewModel(repository, clock = clock)
        advanceUntilIdle()

        now = now.plusSeconds(10)
        viewModel.onAppForegrounded()
        advanceUntilIdle()
        assertEquals(1, repository.loadDashboardCallCount)

        now = now.plusSeconds(3600)
        viewModel.onAppForegrounded()
        advanceUntilIdle()
        assertEquals(2, repository.loadDashboardCallCount)
    }

    @Test
    fun deleteWorkLocationSubmitsMutation() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.deleteWorkLocation(LocalDate.parse("2026-06-01"))
        advanceUntilIdle()

        assertEquals(LocalDate.parse("2026-06-01"), repository.deletedWorkLocationDate)
        assertEquals("Work location removed", viewModel.actionsState.value.message)
    }

    @Test
    fun staleDashboardLoadAfterAccountSwitchIsIgnored() = runTest(dispatcher) {
        val refreshCompletion = UncancellableGate()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard(accountId = 1)),
                loadDashboardProvider = { callNumber ->
                    // The first load (account A) is still waiting on its token refresh when B signs in.
                    if (callNumber == 1) refreshCompletion.await()
                    DashboardLoadResult.Success(sampleDashboard(accountId = callNumber))
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        repository.sessionState.value = SessionState.Authenticated(true, sessionId = 2, accountKey = "account-b")
        advanceUntilIdle()
        assertEquals(2, (viewModel.uiState.value as DashboardUiState.Success).dashboard.identity.id)

        refreshCompletion.release()
        advanceUntilIdle()

        assertEquals(2, (viewModel.uiState.value as DashboardUiState.Success).dashboard.identity.id)
    }

    @Test
    fun loadSupersededByAnEnvironmentChangeIsRetried() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                loadDashboardProvider = { callNumber ->
                    if (callNumber ==
                        1
                    ) {
                        DashboardLoadResult.Superseded
                    } else {
                        DashboardLoadResult.Success(sampleDashboard())
                    }
                }
            )

        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        assertEquals(2, repository.loadDashboardCallCount)
        assertTrue(viewModel.uiState.value is DashboardUiState.Success)
    }

    @Test
    fun environmentChangeDoesNotKeepThePreviousEnvironmentsDashboardAfterAFailedLoad() = runTest(dispatcher) {
        var labelReads = 0
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard(accountId = 1)),
                listLabelsProvider = {
                    labelReads++
                    if (labelReads ==
                        1
                    ) {
                        MutationResult.Success(listOf(sampleLabel()))
                    } else {
                        MutationResult.Error("offline")
                    }
                },
                loadDashboardProvider = { callNumber ->
                    if (callNumber == 1) {
                        DashboardLoadResult.Success(sampleDashboard(accountId = 1))
                    } else {
                        DashboardLoadResult.Error("offline")
                    }
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value is DashboardUiState.Success)
        assertEquals(listOf(sampleLabel()), viewModel.actionsState.value.labels)

        repository.environment = "https://staging.example"
        viewModel.refresh()
        advanceUntilIdle()

        // The other environment's labels are gone and a failed read there must not bring them back.
        // The actions are still re-read independently of the failed dashboard load.
        assertEquals(DashboardUiState.Error("offline"), viewModel.uiState.value)
        assertTrue(viewModel.actionsState.value.labels.isEmpty())
        assertEquals(ReadStatus.Confirmed, viewModel.actionsState.value.timerStatus)
    }

    @Test
    fun loadStartedInAnotherEnvironmentIsIgnoredAndReloaded() = runTest(dispatcher) {
        val firstLoad = UncancellableGate()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                loadDashboardProvider = { callNumber ->
                    // E.g. a saved API override restored just after start-up, while the first load runs.
                    if (callNumber == 1) firstLoad.await()
                    DashboardLoadResult.Success(sampleDashboard(accountId = callNumber))
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        repository.environment = "https://staging.example"
        firstLoad.release()
        advanceUntilIdle()

        assertEquals(2, repository.loadDashboardCallCount)
        assertEquals(2, (viewModel.uiState.value as DashboardUiState.Success).dashboard.identity.id)
    }

    @Test
    fun accountSwitchDropsPreviousAccountsDashboardAndActionState() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard(accountId = 1)),
                listLabelsResult = MutationResult.Success(listOf(sampleLabel()))
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        assertEquals(listOf(sampleLabel()), viewModel.actionsState.value.labels)
        assertTrue(viewModel.uiState.value is DashboardUiState.Success)
        // Account B's first load is slow; nothing of A's may be visible meanwhile.
        repository.gate = gate

        repository.sessionState.value = SessionState.Authenticated(true, sessionId = 2, accountKey = "account-b")
        advanceUntilIdle()

        assertEquals(DashboardUiState.Loading, viewModel.uiState.value)
        assertEquals(MobileActionsUiState(), viewModel.actionsState.value)
    }

    @Test
    fun revokedRefreshDropsDashboardAndActionState() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                listLabelsResult = MutationResult.Success(listOf(sampleLabel()))
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        assertEquals(listOf(sampleLabel()), viewModel.actionsState.value.labels)

        // A terminal refresh failure signs out through the session controller, not through the view model.
        repository.sessionState.value = SessionState.LoggedOut
        advanceUntilIdle()

        assertEquals(DashboardUiState.LoggedOut, viewModel.uiState.value)
        assertEquals(MobileActionsUiState(), viewModel.actionsState.value)
    }

    @Test
    fun logoutDuringALoadIsNotOverwrittenByItsResult() = runTest(dispatcher) {
        val refreshCompletion = UncancellableGate()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                loadDashboardProvider = {
                    refreshCompletion.await()
                    DashboardLoadResult.Success(sampleDashboard())
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        assertEquals(DashboardUiState.Loading, viewModel.uiState.value)

        repository.sessionState.value = SessionState.LoggedOut
        advanceUntilIdle()
        refreshCompletion.release()
        advanceUntilIdle()

        assertEquals(DashboardUiState.LoggedOut, viewModel.uiState.value)
        assertEquals(MobileActionsUiState(), viewModel.actionsState.value)
    }

    @Test
    fun staleCachedDashboardIsNotShownAfterAccountSwitch() = runTest(dispatcher) {
        val cacheRead = UncancellableGate()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Error("offline"),
                cachedDashboardProvider = {
                    cacheRead.await()
                    CachedDashboard(sampleDashboard(accountId = 1), cachedAt = "2026-05-26T10:00:00Z")
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        repository.cachedDashboardProvider = null

        repository.sessionState.value = SessionState.Authenticated(true, sessionId = 2, accountKey = "account-b")
        advanceUntilIdle()
        cacheRead.release()
        advanceUntilIdle()

        assertEquals(DashboardUiState.Error("offline"), viewModel.uiState.value)
    }

    @Test
    fun staleMutationResultDoesNotSignOutOrTouchTheNewSession() = runTest(dispatcher) {
        val response = UncancellableGate()
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                startTrackingProvider = {
                    response.await()
                    MutationResult.LoggedOut
                }
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()
        viewModel.startTimeTracking("Focus", "label-1")
        advanceUntilIdle()
        assertTrue(viewModel.actionsState.value.isSubmitting)

        repository.sessionState.value = SessionState.Authenticated(true, sessionId = 2, accountKey = "account-b")
        advanceUntilIdle()
        response.release()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value is DashboardUiState.Success)
        assertEquals(false, viewModel.actionsState.value.isSubmitting)
        assertEquals(null, viewModel.actionsState.value.message)
    }

    @Test
    fun supersededMutationReleasesTheSubmittingFlag() = runTest(dispatcher) {
        val repository =
            FakeDashboardRepository(
                result = DashboardLoadResult.Success(sampleDashboard()),
                startTrackingResult = MutationResult.Superseded
            )
        val viewModel = DashboardViewModel(repository)
        advanceUntilIdle()

        viewModel.startTimeTracking("Focus", "label-1")
        advanceUntilIdle()

        assertEquals(false, viewModel.actionsState.value.isSubmitting)
        assertEquals(null, viewModel.actionsState.value.message)
    }

    @Test
    fun accountSwitchResubscribesToLiveUpdates() = runTest(dispatcher) {
        val repository = FakeDashboardRepository(result = DashboardLoadResult.Success(sampleDashboard()))
        val transport = FakeSyncSignalTransport()
        val viewModel = DashboardViewModel(repository, syncSignalTransport = transport)
        viewModel.onAppForegrounded()
        advanceUntilIdle()
        assertEquals(1, transport.subscribeCallCount)

        repository.sessionState.value = SessionState.Authenticated(true, sessionId = 2, accountKey = "account-b")
        advanceUntilIdle()

        assertEquals(2, transport.subscribeCallCount)
        assertEquals(1, transport.unsubscribeCallCount)
    }

    private class FakeDashboardRepository(
        private val result: DashboardLoadResult,
        var gate: CompletableDeferred<Unit>? = null,
        private val cachedDashboardResult: CachedDashboard? = null,
        var cachedDashboardProvider: (suspend () -> CachedDashboard?)? = null,
        private val startTrackingResult: MutationResult<TaskRecord> = MutationResult.Success(sampleTask()),
        private val listLabelsResult: MutationResult<List<LabelRecord>> = MutationResult.Success(emptyList()),
        private val listLabelsProvider: (suspend () -> MutationResult<List<LabelRecord>>)? = null,
        private val listTemplatesResult: MutationResult<List<TemplateRecord>> = MutationResult.Success(emptyList()),
        private val workLocationPreferencesResult: MutationResult<WorkLocationPreferences> =
            MutationResult.Success(WorkLocationPreferences()),
        private val createLabelResult: MutationResult<LabelRecord> = MutationResult.Success(sampleLabel()),
        private val logoutIntentResult: Intent? = null,
        private val loadDashboardProvider: (suspend (callNumber: Int) -> DashboardLoadResult)? = null,
        private val startTrackingProvider: (suspend () -> MutationResult<TaskRecord>)? = null
    ) : DashboardRepository {
        override val sessionState = MutableStateFlow<SessionState>(SessionState.Authenticated(hasRefreshToken = true))
        var environment = ""
        override val apiEnvironment: String get() = environment
        var completeLogoutCallCount = 0
            private set
        var deletedWorkLocationDate: LocalDate? = null
            private set
        var loadDashboardCallCount = 0
            private set

        override suspend fun loadDashboard(): DashboardLoadResult {
            loadDashboardCallCount++
            gate?.await()
            return loadDashboardProvider?.invoke(loadDashboardCallCount) ?: result
        }

        override suspend fun loadCachedDashboard(): CachedDashboard? =
            cachedDashboardProvider?.invoke() ?: cachedDashboardResult

        override suspend fun buildLogoutIntent(): Intent? = logoutIntentResult

        override suspend fun completeLogout() {
            completeLogoutCallCount++
            sessionState.value = SessionState.LoggedOut
        }

        override suspend fun startTimeTracking(text: String, labelId: String): MutationResult<TaskRecord> =
            startTrackingProvider?.invoke() ?: startTrackingResult

        override suspend fun stopTimeTracking(taskId: String): MutationResult<TaskRecord> =
            MutationResult.Success(sampleTask())

        override suspend fun updateTask(taskId: String, text: String?, labelId: String?): MutationResult<TaskRecord> =
            MutationResult.Success(sampleTask())

        override suspend fun getRunningTask(): MutationResult<TaskRecord?> = MutationResult.Success(null)

        override suspend fun setWorkLocation(
            date: LocalDate,
            countryCode: String,
            label: String?
        ): MutationResult<WorkLocationRecord> = MutationResult.Success(
            WorkLocationRecord(
                date = date.toString(),
                countryCode = countryCode,
                label = label,
                createdAt = "2026-05-26T12:00:00Z"
            )
        )

        override suspend fun loadWeeklyWorkLocations(until: LocalDate): MutationResult<List<WorkLocationRecord>> =
            MutationResult.Success(emptyList())

        override suspend fun getWorkLocation(date: LocalDate): MutationResult<WorkLocationRecord?> =
            MutationResult.Success(null)

        override suspend fun deleteWorkLocation(date: LocalDate): MutationResult<Unit> {
            deletedWorkLocationDate = date
            return MutationResult.Success(Unit)
        }

        override suspend fun loadWorkLocationPreferences(): MutationResult<WorkLocationPreferences> =
            workLocationPreferencesResult

        override suspend fun listTasks(startDate: LocalDate?, endDate: LocalDate?): MutationResult<List<TaskRecord>> =
            MutationResult.Success(emptyList())

        override suspend fun deleteTask(taskId: String): MutationResult<Unit> = MutationResult.Success(Unit)

        override suspend fun createLabel(name: String, color: String): MutationResult<LabelRecord> = createLabelResult

        override suspend fun listLabels(): MutationResult<List<LabelRecord>> =
            listLabelsProvider?.invoke() ?: listLabelsResult

        override suspend fun listTemplates(): MutationResult<List<TemplateRecord>> = listTemplatesResult

        override suspend fun loadSyncStatus(): MutationResult<SyncStatusResponse> =
            MutationResult.Success(SyncStatusResponse(serverTimestamp = "2026-05-26T12:00:00Z"))

        override suspend fun registerFcmToken(token: String): MutationResult<Unit> = MutationResult.Success(Unit)

        override suspend fun unregisterFcmToken(token: String): MutationResult<Unit> = MutationResult.Success(Unit)
    }

    /** A suspension point that keeps running when its caller is cancelled, like AppAuth's token refresh. */
    private class UncancellableGate {
        private var continuation: Continuation<Unit>? = null

        suspend fun await() = suspendCoroutine { continuation = it }

        fun release() {
            continuation?.resume(Unit)
        }
    }

    private class FakeSyncSignalTransport : SyncSignalTransport {
        var subscribeCallCount = 0
            private set
        var unsubscribeCallCount = 0
            private set
        private var currentOnSignal: ((String) -> Unit)? = null

        override fun subscribe(onSignal: (String) -> Unit): () -> Unit {
            subscribeCallCount++
            currentOnSignal = onSignal
            return {
                unsubscribeCallCount++
                currentOnSignal = null
            }
        }

        fun emit(serverTimestamp: String) {
            currentOnSignal?.invoke(serverTimestamp)
        }
    }
}

private fun sampleDashboard(accountId: Int = 1): DashboardResponse = sampleDashboardTemplate().let {
    it.copy(identity = it.identity.copy(id = accountId))
}

private fun sampleDashboardTemplate(): DashboardResponse = DashboardResponse(
    asOf = "2026-05-26T12:00:00Z",
    identity = Identity(id = 1, username = "demo", displayName = "Demo User", isAdmin = false),
    workContext =
    WorkContext(
        scheduleType = "5-shift",
        teamNumber = 1,
        effectiveTeamNumber = 1,
        state = "ready",
        featureFlags = FeatureFlags(timeOffEnabled = true)
    ),
    currentStatus =
    CurrentStatus(
        asOf = "2026-05-26T12:00:00Z",
        currentShift = null,
        currentlyWorkingTeam = null,
        offDayProgress = null
    ),
    nextShifts = NextShifts(asOf = "2026-05-26T12:00:00Z", items = emptyList()),
    teamStatus = TeamStatus(asOf = "2026-05-26T12:00:00Z", items = emptyList()),
    timeOffSummary =
    TimeOffSummary(
        asOf = "2026-05-26T12:00:00Z",
        activeItems = emptyList(),
        upcomingItems = emptyList(),
        totalUpcoming = 0
    )
)

private fun sampleTask(): TaskRecord = TaskRecord(
    id = "task-1",
    labelId = null,
    text = "Focus work",
    startTime = "2026-05-26T12:00:00Z",
    stopTime = null,
    includesBreak = false,
    createdAt = "2026-05-26T12:00:00Z"
)

private fun sampleLabel(): LabelRecord = LabelRecord(
    id = "label-1",
    name = "Focus",
    color = "#FF0000",
    createdAt = "2026-05-26T12:00:00Z"
)

private fun sampleTemplate(): TemplateRecord = TemplateRecord(
    id = "template-1",
    labelId = null,
    text = "Deep work",
    startTime = "09:00:00",
    stopTime = "11:00:00",
    createdAt = "2026-05-26T12:00:00Z"
)
