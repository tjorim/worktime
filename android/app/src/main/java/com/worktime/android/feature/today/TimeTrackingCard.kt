package com.worktime.android.feature.today

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.model.TemplateRecord
import com.worktime.android.feature.dashboard.MobileActionsUiState
import com.worktime.android.feature.dashboard.ReadStatus
import com.worktime.android.ui.components.LabelName
import com.worktime.android.ui.components.LabelPickerField
import com.worktime.android.ui.components.SECOND_MS
import com.worktime.android.ui.components.SelectNewLabel
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.formatElapsed
import com.worktime.android.ui.components.formatInstant
import com.worktime.android.ui.components.parseInstant
import com.worktime.android.ui.components.rememberNow
import com.worktime.android.ui.components.resolveLabel
import com.worktime.android.ui.theme.WorktimeSpacing

@Composable
internal fun TimeTrackingCard(
    actionsState: MobileActionsUiState,
    onRetry: () -> Unit,
    onStart: (String, String) -> Unit,
    onStop: (String) -> Unit,
    onUpdate: (String, String?, String?) -> Unit,
    onCreateLabel: (String, String) -> Unit
) {
    val running = actionsState.runningTask
    SummaryCard(title = if (running == null) "Time tracking" else "Timer running") {
        content {
            TimerStatusNotice(actionsState, onRetry)
            if (running == null) {
                actionsState.plannedTask?.let {
                    Text(
                        text = "Planned: ${it.text}, ${formatInstant(it.startTime)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                TaskForm(
                    initialText = "",
                    initialLabelId = "",
                    actionsState = actionsState,
                    submitLabel = "Start timer",
                    submitEnabled = actionsState.canStartTimer,
                    showTemplates = true,
                    onCreateLabel = onCreateLabel,
                    onSubmit = onStart
                )
            } else {
                RunningTimer(running, actionsState, onStop, onUpdate, onCreateLabel)
            }
        }
    }
}

@Composable
private fun RunningTimer(
    task: TaskRecord,
    actionsState: MobileActionsUiState,
    onStop: (String) -> Unit,
    onUpdate: (String, String?, String?) -> Unit,
    onCreateLabel: (String, String) -> Unit
) {
    // Keyed on the task's content: a saved edit closes the form, a failed one leaves it open.
    var editing by rememberSaveable(task.id, task.text, task.labelId) { mutableStateOf(false) }
    val label = actionsState.labels.firstOrNull { it.id == task.labelId }

    Text(text = task.text, style = MaterialTheme.typography.titleLarge)
    if (label != null) LabelName(label)
    ElapsedTime(task.startTime)
    Row(horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)) {
        Button(
            onClick = { onStop(task.id) },
            enabled = !actionsState.isSubmitting,
            modifier = Modifier.weight(1f)
        ) {
            Text("Stop timer")
        }
        OutlinedButton(onClick = { editing = !editing }) { Text(if (editing) "Cancel" else "Edit task") }
    }
    if (editing) {
        TaskForm(
            initialText = task.text,
            initialLabelId = task.labelId.orEmpty(),
            actionsState = actionsState,
            submitLabel = "Save changes",
            submitEnabled = true,
            showTemplates = false,
            onCreateLabel = onCreateLabel,
            onSubmit = { text, labelId -> onUpdate(task.id, text, labelId) }
        )
    }
}

@Composable
private fun ElapsedTime(startTime: String) {
    val start = parseInstant(startTime) ?: return
    val now by rememberNow(SECOND_MS)
    Text(text = formatElapsed(start, now), style = MaterialTheme.typography.displayMedium)
    Text(
        text = "Started ${formatInstant(startTime)}",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** Task name plus the label the API requires, shared by starting a timer and editing the running one. */
@Composable
private fun TaskForm(
    initialText: String,
    initialLabelId: String,
    actionsState: MobileActionsUiState,
    submitLabel: String,
    submitEnabled: Boolean,
    showTemplates: Boolean,
    onCreateLabel: (String, String) -> Unit,
    onSubmit: (text: String, labelId: String) -> Unit
) {
    var text by rememberSaveable { mutableStateOf(initialText) }
    var chosenLabelId by rememberSaveable { mutableStateOf(initialLabelId) }
    SelectNewLabel(actionsState.createdLabelId) { chosenLabelId = it }
    val label = resolveLabel(actionsState.labels, chosenLabelId)

    if (showTemplates && actionsState.templates.isNotEmpty()) {
        TemplateChipsRow(actionsState.templates, enabled = submitEnabled && !actionsState.isSubmitting) { template ->
            val templateLabel = actionsState.labels.firstOrNull { it.id == template.labelId }
            if (templateLabel != null) {
                onSubmit(template.text, templateLabel.id)
            } else {
                text = template.text
            }
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Task") },
        placeholder = { Text("What are you working on?") },
        singleLine = true
    )
    // Until there is a name nothing can start, so the rest of the form waits and Today stays short.
    if (text.isBlank()) return
    LabelPickerField(
        labels = actionsState.labels,
        selectedLabel = label,
        onLabelSelected = { chosenLabelId = it },
        onCreateLabel = onCreateLabel
    )
    Button(
        onClick = { label?.let { onSubmit(text.trim(), it.id) } },
        enabled = submitEnabled && !actionsState.isSubmitting && label != null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(submitLabel)
    }
}

/** Says why Start may be unavailable, or that the timer shown is last-known, and offers a retry. */
@Composable
private fun TimerStatusNotice(actionsState: MobileActionsUiState, onRetry: () -> Unit) {
    val notice =
        when (actionsState.timerStatus) {
            // The timer itself is current; if another read failed, say so without calling the timer stale.
            ReadStatus.Confirmed ->
                if (actionsState.refreshFailed) "Some details couldn't be refreshed and may be out of date." else return
            ReadStatus.Unknown ->
                if (actionsState.refreshFailed) {
                    "Couldn't check your running timer, so Start is unavailable."
                } else {
                    "Checking your running timer…"
                }
            ReadStatus.Stale -> {
                val asOf = formatInstant(actionsState.timerConfirmedAt.orEmpty())
                "Couldn't refresh your timer. Showing it as of $asOf."
            }
        }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = notice, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (actionsState.refreshFailed) TextButton(onClick = onRetry) { Text("Retry") }
    }
}

/** One tap starts a template; one whose label is gone only fills in the form. */
@Composable
private fun TemplateChipsRow(templates: List<TemplateRecord>, enabled: Boolean, onApply: (TemplateRecord) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)
    ) {
        templates.forEach { template ->
            AssistChip(
                onClick = { onApply(template) },
                enabled = enabled,
                label = { Text(template.text) },
                leadingIcon = {
                    Icon(Icons.Filled.PlayArrow, "Start", Modifier.size(AssistChipDefaults.IconSize))
                }
            )
        }
    }
}
