package com.worktime.android.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.worktime.android.data.model.WorkLocationRecord
import com.worktime.android.ui.components.DatePickerField
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.formatRelativeDate
import com.worktime.android.ui.theme.WorktimeSpacing
import java.time.LocalDate

private const val HOME_LOCATION_LABEL = "Home"
private const val OFFICE_LOCATION_LABEL = "Office"
private const val COUNTRY_CODE_LENGTH = 2

@Composable
internal fun WorkLocationCard(
    date: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    locations: List<WorkLocationRecord>,
    isSubmitting: Boolean,
    homeCountryCode: String?,
    officeCountryCode: String?,
    onSet: (LocalDate, String, String?) -> Unit,
    onDelete: (LocalDate) -> Unit
) {
    var showOther by rememberSaveable { mutableStateOf(false) }
    var countryCode by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }

    SummaryCard(title = "Work location") {
        content {
            DatePickerField(label = "Date", date = date, onDateSelected = onDateSelected)
            // Wraps, so "Other" stays reachable on a narrow screen or with large text.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)) {
                // Home/Office are momentary actions (set the chosen day's work location), not persistent
                // toggles -- AssistChip has no checkable semantics, unlike FilterChip, so TalkBack
                // won't announce them as an unselected checkable item.
                // Offered only once their country is set, as on the web: a guess from the phone's language
                // would quietly record the wrong country.
                listOf(HOME_LOCATION_LABEL to homeCountryCode, OFFICE_LOCATION_LABEL to officeCountryCode)
                    .forEach { (name, country) ->
                        if (country != null) {
                            AssistChip(
                                onClick = { onSet(date, country, name) },
                                enabled = !isSubmitting,
                                label = { Text("$name · $country") }
                            )
                        }
                    }
                FilterChip(
                    selected = showOther,
                    onClick = { showOther = !showOther },
                    enabled = !isSubmitting,
                    label = { Text("Other") }
                )
            }
            if (homeCountryCode == null || officeCountryCode == null) {
                Text(
                    text = "Set your home and office countries in the web settings to log them with one tap.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (showOther) {
                OtherWorkLocationFields(
                    countryCode = countryCode,
                    onCountryCodeChange = { countryCode = it.take(COUNTRY_CODE_LENGTH).uppercase() },
                    label = label,
                    onLabelChange = { label = it },
                    isSubmitting = isSubmitting,
                    onSave = { onSet(date, countryCode, label.ifBlank { null }) }
                )
            }
            locations.sortedByDescending { it.date }.forEach { location ->
                WorkLocationRow(
                    location = location,
                    isSubmitting = isSubmitting,
                    onEdit = {
                        onDateSelected(LocalDate.parse(location.date))
                        countryCode = location.countryCode
                        label = location.label.orEmpty()
                        showOther = true
                    },
                    onDelete = { onDelete(LocalDate.parse(location.date)) }
                )
            }
        }
    }
}

@Composable
private fun WorkLocationRow(
    location: WorkLocationRecord,
    isSubmitting: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val day = formatRelativeDate(location.date)
    val place = listOfNotNull(location.label?.takeIf { it.isNotBlank() }, location.countryCode).joinToString(" · ")
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$day: $place",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        TextButton(onClick = onEdit) { Text("Edit") }
        IconButton(onClick = onDelete, enabled = !isSubmitting) {
            Icon(imageVector = Icons.Filled.Close, contentDescription = "Remove $day, $place")
        }
    }
}

@Composable
private fun OtherWorkLocationFields(
    countryCode: String,
    onCountryCodeChange: (String) -> Unit,
    label: String,
    onLabelChange: (String) -> Unit,
    isSubmitting: Boolean,
    onSave: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(WorktimeSpacing.inline)) {
        OutlinedTextField(
            value = countryCode,
            onValueChange = onCountryCodeChange,
            modifier = Modifier.weight(1f),
            label = { Text("Country") },
            placeholder = { Text("BE") },
            singleLine = true
        )
        OutlinedTextField(
            value = label,
            onValueChange = onLabelChange,
            modifier = Modifier.weight(2f),
            label = { Text("Place (optional)") },
            singleLine = true
        )
    }
    Button(onClick = onSave, enabled = !isSubmitting && countryCode.length == COUNTRY_CODE_LENGTH) {
        Text("Save location")
    }
}
