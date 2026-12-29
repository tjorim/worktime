package com.worktime.android.feature.today

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.worktime.android.data.model.CurrentStatus
import com.worktime.android.data.model.DashboardResponse
import com.worktime.android.data.model.FeatureFlags
import com.worktime.android.data.model.Identity
import com.worktime.android.data.model.LabelRecord
import com.worktime.android.data.model.NextShifts
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.model.TeamStatus
import com.worktime.android.data.model.TimeOffSummary
import com.worktime.android.data.model.WorkContext
import com.worktime.android.data.repository.WorkLocationPreferences
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.feature.dashboard.MobileActionsUiState
import com.worktime.android.feature.dashboard.ReadStatus
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TodayScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun renderToday(
        actionsState: MobileActionsUiState =
            MobileActionsUiState(timerStatus = ReadStatus.Confirmed, labels = listOf(sampleLabel("label-1"))),
        onStartTracking: (String, String) -> Unit = { _, _ -> },
        onStopTracking: (String) -> Unit = {},
        onUpdateTask: (String, String?, String?) -> Unit = { _, _, _ -> },
        onOpenWebSettings: () -> Unit = {},
        onSetWorkLocation: (LocalDate, String, String?) -> Unit = { _, _, _ -> }
    ) {
        composeTestRule.setContent {
            TodayScreen(
                uiState = DashboardUiState.Success(sampleDashboard()),
                actionsState = actionsState,
                onRetry = {},
                onStartTracking = onStartTracking,
                onStopTracking = onStopTracking,
                onUpdateTask = onUpdateTask,
                onSetWorkLocation = onSetWorkLocation,
                onDeleteWorkLocation = {},
                onCreateLabel = { _, _ -> },
                onOpenWebSettings = onOpenWebSettings
            )
        }
    }

    @Test
    fun startTimerButton_appearsOnceTaskTextIsEntered() {
        renderToday()

        composeTestRule.onNodeWithText("Start timer").assertDoesNotExist()
        composeTestRule.onNodeWithText("Task").performScrollTo().performTextInput("Write report")
        composeTestRule.onNodeWithText("Start timer").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun startTimer_invokesCallbackWithEnteredTaskText() {
        var startedText: String? = null
        var startedLabelId: String? = null
        renderToday(onStartTracking = { text, labelId ->
            startedText = text
            startedLabelId = labelId
        })

        composeTestRule.onNodeWithText("Task").performScrollTo().performTextInput("Write report")
        composeTestRule.onNodeWithText("Start timer").performScrollTo().performClick()

        assertEquals("Write report", startedText)
        assertEquals("label-1", startedLabelId)
    }

    @Test
    fun startTimer_needsALabelToBeChosen() {
        var startedLabelId: String? = null
        renderToday(
            actionsState =
            MobileActionsUiState(
                timerStatus = ReadStatus.Confirmed,
                labels = listOf(sampleLabel("label-1"), sampleLabel("label-2"))
            ),
            onStartTracking = { _, labelId -> startedLabelId = labelId }
        )

        composeTestRule.onNodeWithText("Task").performScrollTo().performTextInput("Write report")
        composeTestRule.onNodeWithText("Start timer").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText("Label").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Name label-2").performClick()
        composeTestRule.onNodeWithText("Start timer").performScrollTo().performClick()

        assertEquals("label-2", startedLabelId)
    }

    @Test
    fun homeAndOffice_areOfferedOnlyWithTheirConfiguredCountry() {
        var saved: Pair<String, String?>? = null
        renderToday(
            actionsState =
            MobileActionsUiState(
                timerStatus = ReadStatus.Confirmed,
                workLocationPreferences = WorkLocationPreferences(homeCountry = "BE")
            ),
            onSetWorkLocation = { _, country, label -> saved = country to label }
        )

        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Home · BE"))
        composeTestRule.onNodeWithText("Office · ", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Home · BE").performClick()

        assertEquals("BE" to "Home", saved)
    }

    @Test
    fun workLocationChips_allStayReachableOnANarrowScreenWithLargeText() {
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Box(Modifier.width(280.dp)) {
                    WorkLocationCard(
                        date = LocalDate.parse("2026-05-26"),
                        onDateSelected = {},
                        locations = emptyList(),
                        isSubmitting = false,
                        homeCountryCode = "BE",
                        officeCountryCode = "NL",
                        onSet = { _, _, _ -> },
                        onDelete = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Other").assertIsDisplayed().assertWidthIsAtLeast(48.dp).performClick()
        composeTestRule.onNodeWithText("Save location").assertExists()
    }

    @Test
    fun missingSchedule_offersTheWayToSetItUp() {
        var opened = false
        renderToday(onOpenWebSettings = { opened = true })

        composeTestRule.onNodeWithText("Choose schedule").performScrollTo().performClick()

        assertEquals(true, opened)
    }

    @Test
    fun startTimerButton_isDisabledWhileTheTimerStatusIsUnknown() {
        renderToday(actionsState = MobileActionsUiState(refreshFailed = true))

        composeTestRule.onNodeWithText("Task").performScrollTo().performTextInput("Write report")
        composeTestRule.onNodeWithText("Start timer").performScrollTo().assertIsNotEnabled()
        composeTestRule
            .onNodeWithText("Couldn't check your running timer, so Start is unavailable.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun staleRunningTask_isStillShownWithItsAge() {
        renderToday(
            actionsState =
            MobileActionsUiState(
                runningTask = sampleRunningTask(),
                timerStatus = ReadStatus.Stale,
                timerConfirmedAt = "2026-05-26T08:00:00Z",
                refreshFailed = true
            )
        )

        composeTestRule.onNodeWithText("Stop timer").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun runningTask_showsStopAndEditInsteadOfStart() {
        renderToday(
            actionsState = MobileActionsUiState(runningTask = sampleRunningTask(), timerStatus = ReadStatus.Confirmed)
        )

        composeTestRule.onNodeWithText("Edit task").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Start timer").assertDoesNotExist()
        composeTestRule.onNodeWithText("Stop timer").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun stopTimer_invokesCallbackWithRunningTaskId() {
        var stoppedId: String? = null
        renderToday(
            actionsState = MobileActionsUiState(runningTask = sampleRunningTask(), timerStatus = ReadStatus.Confirmed),
            onStopTracking = { stoppedId = it }
        )

        composeTestRule.onNodeWithText("Stop timer").performScrollTo().performClick()

        assertEquals("task-1", stoppedId)
    }

    @Test
    fun updateTask_invokesCallbackWithEditedText() {
        var updatedId: String? = null
        var updatedText: String? = null
        renderToday(
            actionsState =
            MobileActionsUiState(
                runningTask = sampleRunningTask(),
                timerStatus = ReadStatus.Confirmed,
                labels = listOf(sampleLabel("label-1"))
            ),
            onUpdateTask = { id, text, _ ->
                updatedId = id
                updatedText = text
            }
        )

        composeTestRule.onNodeWithText("Edit task").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Task").performScrollTo().performTextReplacement("Standup (edited)")
        composeTestRule.onNodeWithText("Save changes").performScrollTo().performClick()

        assertEquals("task-1", updatedId)
        assertEquals("Standup (edited)", updatedText)
    }

    private fun sampleLabel(id: String) =
        LabelRecord(id = id, name = "Name $id", color = "#2196F3", createdAt = "2026-05-26T08:00:00Z")

    private fun sampleRunningTask() = TaskRecord(
        id = "task-1",
        labelId = "label-1",
        text = "Standup",
        startTime = "2026-05-26T08:00:00Z",
        stopTime = null,
        includesBreak = false,
        createdAt = "2026-05-26T08:00:00Z"
    )

    private fun sampleDashboard(): DashboardResponse = DashboardResponse(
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
}
