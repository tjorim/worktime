package com.worktime.android.feature.teamstatus

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.ui.components.ReadModelScreen
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.ShiftBadge
import com.worktime.android.ui.components.SummaryCard

@Composable
fun TeamStatusScreen(
    uiState: DashboardUiState,
    onRetry: () -> Unit,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = onRetry
) {
    ReadModelScreen("Team status", uiState, onRetry, isRefreshing, onRefresh) { dashboard ->
        val teams = dashboard.teamStatus.items
        val ownTeam = dashboard.workContext.effectiveTeamNumber
        ScreenList(title = "Team status") {
            if (teams.isEmpty()) {
                item {
                    SummaryCard(title = "No schedule yet") {
                        content { Text("Every team's shift appears here once a schedule is set on the web.") }
                    }
                }
            }
            items(teams, key = { it.teamNumber }) { team ->
                val isOwnTeam = teams.size > 1 && team.teamNumber == ownTeam
                SummaryCard(title = "Team ${team.teamNumber}" + if (isOwnTeam) " · your team" else "") {
                    content { ShiftBadge(team.shift) }
                    text("Now", if (team.isCurrentlyWorking) "Working" else "Not working")
                    if (team.shift.isWorking) text("Shift code", team.shiftCode)
                }
            }
        }
    }
}
