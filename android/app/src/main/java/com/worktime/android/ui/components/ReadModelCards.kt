package com.worktime.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.worktime.android.data.model.ShiftSummary
import com.worktime.android.ui.theme.WorktimeSpacing
import com.worktime.android.ui.theme.WorktimeTheme
import com.worktime.android.ui.theme.forShiftCode

@Composable
fun SummaryCard(title: String, body: @Composable ColumnScopeShim.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(WorktimeSpacing.standard),
            verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)
        ) {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium
            )
            ColumnScopeShim(this).body()
        }
    }
}

class ColumnScopeShim(private val scope: androidx.compose.foundation.layout.ColumnScope) {
    @Composable
    fun text(label: String, value: String) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.standard)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // Takes the rest of the row, so a long value wraps instead of pushing the label out.
            Text(
                text = value,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.End
            )
        }
    }

    @Composable
    fun content(block: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
        scope.block()
    }
}

/**
 * Color-coded shift status, mirroring the web app's `ShiftBadge` component
 * (frontend/src/components/ShiftBadge.tsx) so shift type is glanceable on Android too.
 */
@Composable
fun ShiftBadge(shift: ShiftSummary, modifier: Modifier = Modifier) {
    val colors = WorktimeTheme.shiftColors.forShiftCode(shift.code)
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.container,
        contentColor = colors.onContainer
    ) {
        Text(
            text = formatShift(shift),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = WorktimeSpacing.compactCard, vertical = WorktimeSpacing.tight)
        )
    }
}

fun formatShift(shift: ShiftSummary): String {
    val hours =
        if (shift.startHour != null && shift.endHour != null) {
            " ${shift.startHour.toPrettyHour()}–${shift.endHour.toPrettyHour()}"
        } else {
            ""
        }
    return "${shift.name}$hours"
}

private fun Double.toPrettyHour(): String {
    val totalMinutes = (this * 60).toInt()
    val hour = (totalMinutes / 60) % 24
    val minute = totalMinutes % 60
    return "%02d:%02d".format(hour, minute)
}
