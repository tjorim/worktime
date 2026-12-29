package com.worktime.android.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class WorktimeDestinationTest {
    @Test
    fun tabsLeaveOutAccountAndTimeOffWhileItIsSwitchedOff() {
        val routes = listOf("today", "calendar", "time-off", "log", "team-status")
        assertEquals(routes, WorktimeDestination.tabs(timeOffEnabled = true).map { it.route })
        assertEquals(routes - "time-off", WorktimeDestination.tabs(timeOffEnabled = false).map { it.route })
    }

    @Test
    fun currentRoutesResolveToThemselves() {
        WorktimeDestination.entries.forEach { destination ->
            assertEquals(destination, WorktimeDestination.fromRoute(destination.route))
        }
    }

    @Test
    fun obsoleteSettingsRouteOpensTheAccountDestination() {
        assertEquals(WorktimeDestination.Account, WorktimeDestination.fromRoute("settings"))
    }

    @Test
    fun obsoleteNextShiftsRouteOpensTheCalendar() {
        assertEquals(WorktimeDestination.Calendar, WorktimeDestination.fromRoute("next-shifts"))
    }

    @Test
    fun missingOrUnknownRoutesFallBackToToday() {
        assertEquals(WorktimeDestination.Today, WorktimeDestination.fromRoute(null))
        assertEquals(WorktimeDestination.Today, WorktimeDestination.fromRoute(""))
        assertEquals(WorktimeDestination.Today, WorktimeDestination.fromRoute("admin"))
    }
}
