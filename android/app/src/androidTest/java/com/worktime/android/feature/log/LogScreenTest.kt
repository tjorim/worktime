package com.worktime.android.feature.log

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.worktime.android.data.model.LabelRecord
import com.worktime.android.data.model.TaskRecord
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LogScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val monday = LocalDate.parse("2026-05-25")
    private val label = LabelRecord("label-1", "Development", "#2196F3", "2026-05-25T08:00:00Z")
    private val task =
        TaskRecord(
            id = "a",
            labelId = "label-1",
            text = "Release checks",
            startTime = "2026-05-25T08:00:00Z",
            stopTime = "2026-05-25T10:30:00Z",
            includesBreak = false,
            createdAt = "2026-05-25T08:00:00Z"
        )
    private val selected = mutableListOf<LocalDate>()
    private val edited = mutableListOf<TaskRecord>()

    private fun render(state: LogUiState) = composeTestRule.setContent {
        LogScreen(
            state = state,
            labels = listOf(label),
            target = Duration.ofHours(40),
            actions = LogActions({}, { selected += it }, {}, { edited += it }, {}),
            zone = ZoneOffset.UTC
        )
    }

    @Test
    fun aWeekShowsItsTotalAgainstTheScheduleAndTheDaysTasks() {
        render(LogUiState(week = monday, selectedDay = monday, weeks = mapOf(monday to listOf(task))))

        composeTestRule.onNodeWithText("of 40 h scheduled").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add task").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Tuesday 26 May, 0 min").performClick()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Release checks"))
        composeTestRule.onNodeWithText("08:00–10:30 · Development").assertIsDisplayed()
        composeTestRule.onNodeWithText("Release checks").performClick()

        assertEquals(listOf(monday.plusDays(1)), selected)
        assertEquals(listOf(task), edited)
    }

    @Test
    fun aFailedFirstReadOffersARetry() {
        render(LogUiState(week = monday, selectedDay = monday, error = "No connection."))

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add task").assertDoesNotExist()
    }

    @Test
    fun aTaskNeedsANameBeforeItCanBeSaved() {
        val form = TaskForm(date = monday, start = LocalTime.of(9, 0), stop = LocalTime.of(10, 0))
        var editor by mutableStateOf(TaskEditor(form))
        var savedLabel: String? = null
        composeTestRule.setContent {
            TaskEditorSheet(
                editor = editor,
                labels = listOf(label),
                createdLabelId = null,
                actions =
                TaskEditorActions({ editor = editor.copy(form = it) }, { savedLabel = it }, {}, {}, { _, _ -> })
            )
        }

        composeTestRule.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText("Task").performScrollTo().performTextInput("Report")
        // Not a touch: on a small screen the keyboard is still moving the sheet, so a tap can miss the button.
        composeTestRule.onNodeWithText("Save").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)

        assertEquals("label-1", savedLabel)
    }
}
