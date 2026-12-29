package com.worktime.android.feature.teamstatus

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.worktime.android.data.model.TeamShiftStatus
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.ui.components.ReadModelScreen
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.ShiftBadge
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.isLargeText
import com.worktime.android.ui.theme.WorktimeSpacing

@Composable
fun TeamStatusScreen(
    uiState: DashboardUiState,
    onRetry: () -> Unit,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = onRetry
) {
    ReadModelScreen("your team", uiState, onRetry, isRefreshing, onRefresh) { dashboard ->
        val teams = dashboard.teamStatus.items
        val ownTeam = dashboard.workContext.effectiveTeamNumber
        ScreenList {
            if (teams.isEmpty()) {
                item {
                    SummaryCard(title = "No schedule yet") {
                        content { Text("Every team's shift appears here once a schedule is set on the web.") }
                    }
                }
            }
            items(teams, key = { it.teamNumber }) { team ->
                TeamRow(team, isOwnTeam = teams.size > 1 && team.teamNumber == ownTeam)
            }
        }
    }
}

@Composable
private fun TeamRow(team: TeamShiftStatus, isOwnTeam: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary).takeIf { isOwnTeam }
    ) {
        if (isLargeText()) {
            Column(
                modifier = Modifier.padding(WorktimeSpacing.standard),
                verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)
            ) {
                TeamText(team, isOwnTeam)
                ShiftBadge(team.shift)
            }
        } else {
            Row(
                modifier = Modifier.padding(WorktimeSpacing.standard),
                horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.compactCard),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TeamText(team, isOwnTeam, Modifier.weight(1f))
                ShiftBadge(team.shift)
            }
        }
    }
}

@Composable
private fun TeamText(team: TeamShiftStatus, isOwnTeam: Boolean, modifier: Modifier = Modifier) {
    val state = if (team.isCurrentlyWorking) "Working now" else "Not working now"
    Column(modifier) {
        Text(
            text = "Team ${team.teamNumber}" + if (isOwnTeam) " · your team" else "",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = listOfNotNull(state, team.shiftCode.takeIf { team.shift.isWorking }).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color =
            if (team.isCurrentlyWorking) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
