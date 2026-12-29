package com.worktime.android.feature.calendar

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.ShiftSummary
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.TimeOffDraft
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CalendarScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val today = LocalDate.parse("2026-05-26")
    private val may = YearMonth.parse("2026-05")
    private val shift = ShiftSummary("M", "M", "Morning", 7.0, 15.0, true)
    private val state =
        PlannerUiState(
            shifts = (0L..5L).map(today::plusDays).associateWith { ShiftDay("$it", "2622.2M", shift) },
            loadedMonths = setOf(may.minusMonths(1), may, may.plusMonths(1)),
            holidays = mapOf(LocalDate.parse("2026-05-28") to "Test holiday"),
            holidayCountry = "BE",
            timeOff =
            listOf(
                TimeOffEntry("a", "date", date = "2026-05-28", entryType = "vacation", entryFlag = "full_day")
            )
        )
    private val shownMonths = mutableListOf<YearMonth>()
    private val added = mutableListOf<TimeOffDraft>()

    private fun render(timeOffEnabled: Boolean = true) = composeTestRule.setContent {
        CalendarScreen(
            state = state,
            timeOffEnabled = timeOffEnabled,
            onMonthShown = { shownMonths += it },
            onRefresh = {},
            onAddTimeOff = { added += it },
            onEditTimeOff = {},
            today = today
        )
    }

    @Test
    fun aDayReadsOutEverythingItShows() {
        render()

        composeTestRule
            .onNodeWithContentDescription("Today, Tuesday 26 May, Morning 07:00–15:00")
            .assertIsSelected()
        composeTestRule
            .onNodeWithContentDescription(
                "Thursday 28 May, Morning 07:00–15:00, public holiday: Test holiday, Vacation"
            )
            .assertIsDisplayed()
    }

    @Test
    fun pickingADayShowsItsDetailsAndAddsTimeOffToIt() {
        render()

        composeTestRule.onNodeWithContentDescription("Thursday 28 May", substring = true).performClick()
        composeTestRule.onNodeWithText("Public holiday (Belgium): Test holiday").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Add time off").performScrollTo().performClick()

        assertEquals(LocalDate.parse("2026-05-28"), added.single().start)
    }

    @Test
    fun arrowsPageThroughMonthsAndTodayComesBack() {
        render()

        composeTestRule.onNodeWithContentDescription("Next month").performClick()
        composeTestRule.onNodeWithText("June 2026").assertIsDisplayed()
        composeTestRule.waitForIdle()
        assertTrue(may.plusMonths(1) in shownMonths)

        composeTestRule.onNodeWithText("Today").performClick()
        composeTestRule.onNodeWithText("May 2026").assertIsDisplayed()
    }

    @Test
    fun timeOffSwitchedOffHidesItsControls() {
        render(timeOffEnabled = false)

        composeTestRule.onNodeWithText("Add time off").assertDoesNotExist()
    }
}
