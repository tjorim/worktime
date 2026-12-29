package com.worktime.android.app.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Today
import androidx.compose.ui.graphics.vector.ImageVector

/** Every screen. The ones that are [isTab] sit in the bottom bar; Account opens from the top bar. */
enum class WorktimeDestination(val route: String, val label: String, val icon: ImageVector, val isTab: Boolean = true) {
    Today(route = "today", label = "Today", icon = Icons.Filled.Today),
    Calendar(route = "calendar", label = "Calendar", icon = Icons.Filled.CalendarMonth),
    TimeOff(route = "time-off", label = "Time off", icon = Icons.Filled.BeachAccess),
    Log(route = "log", label = "Log", icon = Icons.Filled.Timer),
    TeamStatus(route = "team-status", label = "Team", icon = Icons.Filled.Groups),
    Account(route = "account", label = "Account", icon = Icons.Filled.AccountCircle, isTab = false);

    companion object {
        /**
         * Routes of destinations that no longer exist, mapped to where they now live. Notifications
         * posted and intents saved by older builds can still carry them.
         */
        private val LEGACY_ROUTES = mapOf("settings" to Account, "next-shifts" to Calendar)

        /** The destination for [route], following [LEGACY_ROUTES]; Today for null or unknown routes. */
        fun fromRoute(route: String?): WorktimeDestination =
            entries.firstOrNull { it.route == route } ?: LEGACY_ROUTES[route] ?: Today

        /** The bottom bar. Time off is left out while it is switched off in the web settings, as on the web. */
        fun tabs(timeOffEnabled: Boolean): List<WorktimeDestination> =
            entries.filter { it.isTab && (timeOffEnabled || it != TimeOff) }
    }
}
