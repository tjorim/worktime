package com.worktime.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.worktime.android.data.model.LabelRecord
import com.worktime.android.ui.theme.WorktimeSpacing

private val PRESET_LABEL_COLORS =
    listOf(
        NamedColor("#F44336", "Red"),
        NamedColor("#FF9800", "Orange"),
        NamedColor("#FBC02D", "Yellow"),
        NamedColor("#4CAF50", "Green"),
        NamedColor("#009688", "Teal"),
        NamedColor("#2196F3", "Blue"),
        NamedColor("#9C27B0", "Purple"),
        NamedColor("#607D8B", "Grey")
    )

private val LABEL_DOT_SIZE = 12.dp

@Composable
internal fun LabelName(label: LabelRecord) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LabelDot(label)
        Text(text = label.name, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Decorative: the label's name is always next to it. */
@Composable
internal fun LabelDot(label: LabelRecord) {
    Box(Modifier.size(LABEL_DOT_SIZE).background(parseHexColor(label.color), CircleShape))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LabelPickerField(
    labels: List<LabelRecord>,
    selectedLabel: LabelRecord?,
    onLabelSelected: (String) -> Unit,
    onCreateLabel: (String, String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }

    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selectedLabel?.name.orEmpty(),
            onValueChange = {},
            readOnly = true,
            label = { Text("Label") },
            leadingIcon = selectedLabel?.let { { LabelDot(it) } },
            supportingText = if (selectedLabel == null) ({ Text("Every task needs a label") }) else null,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
            Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            labels.forEach { label ->
                DropdownMenuItem(
                    text = { Text(label.name) },
                    leadingIcon = { LabelDot(label) },
                    onClick = {
                        onLabelSelected(label.id)
                        expanded = false
                    }
                )
            }
            DropdownMenuItem(
                text = { Text("+ New label") },
                onClick = {
                    expanded = false
                    showCreateDialog = true
                }
            )
        }
    }

    if (showCreateDialog) {
        NewLabelDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, color ->
                onCreateLabel(name, color)
                showCreateDialog = false
            }
        )
    }
}

@Composable
private fun NewLabelDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var selectedColor by rememberSaveable { mutableStateOf(PRESET_LABEL_COLORS.first().hex) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New label") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ColorSwatchPicker(
                    colors = PRESET_LABEL_COLORS,
                    selectedHex = selectedColor,
                    onSelect = { selectedColor = it }
                )
            }
        },
        confirmButton = {
            Button(onClick = { onCreate(name.trim(), selectedColor) }, enabled = name.isNotBlank()) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

/** The chosen label while it still exists; with a single label there is nothing to choose. */
internal fun resolveLabel(labels: List<LabelRecord>, chosenId: String): LabelRecord? =
    labels.firstOrNull { it.id == chosenId } ?: labels.singleOrNull()

/** Picks a label the moment it was created from this form, without overriding a later choice. */
@Composable
internal fun SelectNewLabel(createdLabelId: String?, onSelect: (String) -> Unit) {
    var handled by rememberSaveable { mutableStateOf(createdLabelId) }
    LaunchedEffect(createdLabelId) {
        if (createdLabelId != null && createdLabelId != handled) onSelect(createdLabelId)
        handled = createdLabelId
    }
}
