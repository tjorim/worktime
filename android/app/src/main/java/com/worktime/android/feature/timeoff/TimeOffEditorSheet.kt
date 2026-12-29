package com.worktime.android.feature.timeoff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.DAYS_IN_WEEK
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.TimeOffFlag
import com.worktime.android.domain.TimeOffType
import com.worktime.android.domain.type
import com.worktime.android.domain.weekdayName
import com.worktime.android.feature.calendar.TimeOffEditor
import com.worktime.android.ui.components.DatePickerField
import com.worktime.android.ui.components.EditorSheet
import com.worktime.android.ui.components.SwitchRow
import com.worktime.android.ui.theme.WorktimeSpacing

private const val MAX_NOTE_LENGTH = 1000
private const val SHORT_DAY_LENGTH = 3

@Composable
fun TimeOffEditorSheet(
    editor: TimeOffEditor,
    entries: List<TimeOffEntry>,
    onChange: (TimeOffDraft) -> Unit,
    onSave: () -> Unit,
    onDelete: (TimeOffEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val draft = editor.draft
    val original = entries.firstOrNull { it.entryId == draft.entryId }
    EditorSheet(
        title = if (draft.entryId == null) "Add time off" else "Edit time off",
        problem = if (draft.endsBeforeStart) "The last day must be on or after the first day." else editor.error,
        canSave = !draft.endsBeforeStart,
        isSaving = editor.isSaving,
        onSave = onSave,
        onDismiss = onDismiss,
        onDelete = original?.let { { onDelete(it) } }
    ) {
        ChoiceChips(TimeOffType.entries, draft.type, { it.label }) { onChange(draft.copy(type = it)) }
        SwitchRow("Every week", draft.weekly) { onChange(draft.copy(weekly = it)) }
        if (draft.weekly) {
            ChoiceChips((1..DAYS_IN_WEEK).toList(), draft.weekday, { weekdayName(it).take(SHORT_DAY_LENGTH) }) {
                onChange(draft.copy(weekday = it))
            }
        } else {
            DatePickerField("First day", draft.start) { day ->
                // Moving the first day past the last one means a new period, not a mistake to correct.
                onChange(draft.copy(start = day, end = maxOf(day, draft.end), weekday = day.dayOfWeek.value))
            }
            DatePickerField("Last day", draft.end) { onChange(draft.copy(end = it)) }
        }
        ChoiceChips(TimeOffFlag.entries, draft.flag, { it.label }) { onChange(draft.copy(flag = it)) }
        OutlinedTextField(
            value = draft.note,
            onValueChange = { onChange(draft.copy(note = it.take(MAX_NOTE_LENGTH))) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Note (optional)") },
            singleLine = true
        )
        val overlaps = draft.overlapping(entries)
        if (overlaps.isNotEmpty() && !draft.endsBeforeStart) {
            Text(
                text = "Overlaps with ${overlaps.map {
                    it.type.label
                }.distinct().joinToString()}. You can still save it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Pick exactly one: wraps, so every choice stays visible on a narrow screen. */
@Composable
private fun <T> ChoiceChips(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
                modifier = Modifier.semantics { role = Role.RadioButton }
            )
        }
    }
}
