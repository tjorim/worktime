package com.worktime.android.feature.nextshifts

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.ui.components.ReadModelScreen
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.ShiftBadge
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.formatRelativeDate

@Composable
fun NextShiftsScreen(
    uiState: DashboardUiState,
    onRetry: () -> Unit,
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = onRetry
) {
    ReadModelScreen("Next shifts", uiState, onRetry, isRefreshing, onRefresh) { dashboard ->
        val shifts = dashboard.nextShifts.items
        ScreenList(title = "Next shifts") {
            if (shifts.isEmpty()) {
                item {
                    SummaryCard(title = "No upcoming shifts") {
                        content { Text("Your next shifts appear here once a schedule and team are set on the web.") }
                    }
                }
            }
            items(shifts, key = { it.date }) { next ->
                SummaryCard(title = formatRelativeDate(next.date)) {
                    content { ShiftBadge(next.shift) }
                    text("Shift code", next.shiftCode)
                }
            }
        }
    }
}
