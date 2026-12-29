package com.worktime.android.feature.timeoff

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.TimeOffType
import com.worktime.android.domain.toDraft
import com.worktime.android.feature.calendar.PlannerUiState
import com.worktime.android.feature.calendar.TimeOffEditor
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TimeOffScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val today = LocalDate.parse("2026-05-26")
    private val coming =
        TimeOffEntry("a", "date", date = "2026-05-28", entryType = "vacation", entryFlag = "half_am")
    private val fridays = TimeOffEntry("b", "weekly", weekday = 5, entryType = "other", entryFlag = "full_day")

    private fun renderList(state: PlannerUiState, onEdit: (TimeOffEntry) -> Unit = {}) = composeTestRule.setContent {
        TimeOffScreen(state, onAdd = {}, onEdit = onEdit, onRefresh = {}, today = today)
    }

    @Test
    fun entriesAreGroupedAndOpenForEditing() {
        val edited = mutableListOf<TimeOffEntry>()
        renderList(PlannerUiState(timeOff = listOf(fridays, coming))) { edited += it }

        composeTestRule.onNodeWithText("Coming up").assertIsDisplayed()
        composeTestRule.onNodeWithText("Every Friday").assertIsDisplayed()
        composeTestRule.onNodeWithText("Past").assertDoesNotExist()
        composeTestRule.onNodeWithText("Vacation").performClick()

        assertEquals(listOf(coming), edited)
    }

    @Test
    fun anEmptyListSaysWhatToDo() {
        renderList(PlannerUiState(timeOff = emptyList()))

        composeTestRule.onNodeWithText("No time off yet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add time off").assertIsDisplayed()
    }

    @Test
    fun aFailedFirstLoadOffersARetryAndNoForm() {
        renderList(PlannerUiState(error = "No connection."))

        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add time off").assertDoesNotExist()
    }

    @Test
    fun theFormChangesTypeAndRepetition() {
        var editor by mutableStateOf(TimeOffEditor(TimeOffDraft(start = today)))
        composeTestRule.setContent {
            TimeOffEditorSheet(editor, emptyList(), { editor = TimeOffEditor(it) }, {}, {}, {})
        }

        composeTestRule.onNodeWithText("Sick leave").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Every week").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Fri").performScrollTo().performClick()

        composeTestRule.onNodeWithText("First day").assertDoesNotExist()
        assertEquals(TimeOffType.Ill, editor.draft.type)
        assertEquals(true to 5, editor.draft.weekly to editor.draft.weekday)
    }

    @Test
    fun theFormExplainsAPeriodThatEndsBeforeItStarts() {
        val draft = coming.toDraft().copy(end = today)
        composeTestRule.setContent {
            TimeOffEditorSheet(TimeOffEditor(draft), listOf(coming), {}, {}, {}, {})
        }

        composeTestRule
            .onNodeWithText("The last day must be on or after the first day.")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithText("Delete").assertIsDisplayed()
    }
}
