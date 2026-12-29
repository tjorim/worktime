package com.worktime.android.feature.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.worktime.android.data.model.LabelRecord
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.domain.BREAK
import com.worktime.android.ui.components.DatePickerField
import com.worktime.android.ui.components.EditorSheet
import com.worktime.android.ui.components.LabelPickerField
import com.worktime.android.ui.components.SelectNewLabel
import com.worktime.android.ui.components.SwitchRow
import com.worktime.android.ui.components.TimePickerField
import com.worktime.android.ui.components.formatDuration
import com.worktime.android.ui.components.resolveLabel
import com.worktime.android.ui.theme.WorktimeSpacing
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

private const val MAX_TEXT_LENGTH = 1000

class TaskEditorActions(
    val onChange: (TaskForm) -> Unit,
    val onSave: (labelId: String) -> Unit,
    val onDelete: (TaskRecord) -> Unit,
    val onDismiss: () -> Unit,
    val onCreateLabel: (String, String) -> Unit
)

/** Add a task that was forgotten, or correct one: its name, label, times and break. */
@Composable
fun TaskEditorSheet(
    editor: TaskEditor,
    labels: List<LabelRecord>,
    createdLabelId: String?,
    actions: TaskEditorActions,
    /** Why creating a label from this form failed. */
    labelProblem: String? = null,
    zone: ZoneId = ZoneId.systemDefault()
) {
    val form = editor.form
    val label = resolveLabel(labels, form.labelId)
    val timeProblem = editor.timeProblem(zone, Instant.now())
    SelectNewLabel(createdLabelId) { actions.onChange(form.copy(labelId = it)) }
    EditorSheet(
        title = if (editor.original == null) "Add task" else "Edit task",
        problem = timeProblem ?: editor.error ?: labelProblem,
        canSave = timeProblem == null && form.text.isNotBlank() && label != null,
        isSaving = editor.isSaving,
        onSave = { label?.let { actions.onSave(it.id) } },
        onDismiss = actions.onDismiss,
        onDelete = editor.original?.let { { actions.onDelete(it) } }
    ) {
        OutlinedTextField(
            value = form.text,
            onValueChange = { actions.onChange(form.copy(text = it.take(MAX_TEXT_LENGTH))) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Task") },
            singleLine = true
        )
        LabelPickerField(
            labels = labels,
            selectedLabel = label,
            onLabelSelected = { actions.onChange(form.copy(labelId = it)) },
            onCreateLabel = actions.onCreateLabel
        )
        TaskTimes(form, timeProblem == null, zone, actions.onChange)
    }
}

/** When the task ran, and what that comes to. */
@Composable
private fun TaskTimes(form: TaskForm, timesAreValid: Boolean, zone: ZoneId, onChange: (TaskForm) -> Unit) {
    DatePickerField("Date", form.date) { onChange(form.copy(date = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)) {
        TimePickerField("Start", form.start, { onChange(form.copy(start = it)) }, Modifier.weight(1f))
        form.stop?.let { stop ->
            TimePickerField("Stop", stop, { onChange(form.copy(stop = it)) }, Modifier.weight(1f))
        }
    }
    val duration = form.duration(zone)
    // A shorter task has no room for the break, but one saved with it can still be switched off.
    if (duration == null || duration > BREAK || form.includesBreak) {
        SwitchRow("Take off a 30 min break", form.includesBreak) { onChange(form.copy(includesBreak = it)) }
    }
    if (duration != null && timesAreValid) {
        val worked = if (form.includesBreak) (duration - BREAK).coerceAtLeast(Duration.ZERO) else duration
        Text(
            text = formatDuration(worked) + if (form.crossesMidnight) ", ends the next day" else "",
            style = MaterialTheme.typography.titleMedium
        )
    }
}
