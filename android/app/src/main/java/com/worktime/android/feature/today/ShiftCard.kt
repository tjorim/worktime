package com.worktime.android.feature.today

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.worktime.android.data.model.DashboardResponse
import com.worktime.android.ui.components.ShiftBadge
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.formatRelativeDate
import com.worktime.android.ui.components.formatShift

/** The user's own shift first, then who is on now and what comes next. */
@Composable
internal fun ShiftCard(dashboard: DashboardResponse, onOpenWebSettings: () -> Unit) {
    val current = dashboard.currentStatus.currentShift
    if (current == null) {
        SummaryCard(title = "Set up your schedule") {
            content {
                Text("Choose your schedule and team on the web to see your shifts and your team here.")
                Button(onClick = onOpenWebSettings) { Text("Choose schedule") }
            }
        }
        return
    }
    val hasSeveralTeams = dashboard.teamStatus.items.size > 1
    SummaryCard(title = if (hasSeveralTeams) "Your shift · Team ${current.teamNumber}" else "Your shift") {
        content { ShiftBadge(current.shift) }
        if (current.shift.isWorking) text("Shift code", current.shiftCode)
        dashboard.currentStatus.offDayProgress?.let { text("Day off", "${it.current} of ${it.total}") }
        if (hasSeveralTeams) {
            val working = dashboard.currentStatus.currentlyWorkingTeam
            text(
                "Working now",
                when (working?.teamNumber) {
                    null -> "Nobody"
                    current.teamNumber -> "Your team"
                    else -> "Team ${working.teamNumber}"
                }
            )
        }
        dashboard.nextShifts.items.firstOrNull()?.let {
            text("Next shift", "${formatRelativeDate(it.date)}, ${formatShift(it.shift)}")
        }
    }
}
