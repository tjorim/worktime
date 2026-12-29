package com.worktime.android.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.worktime.android.ui.theme.WorktimeSpacing

/**
 * The floating "+ label" button. The overload with separate icon and text slots hides its text from
 * screen readers, which leaves a decorative icon and so a button without a name; this one doesn't.
 */
@Composable
fun AddButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ExtendedFloatingActionButton(onClick = onClick, modifier = modifier) {
        Icon(Icons.Filled.Add, contentDescription = null)
        Spacer(Modifier.width(WorktimeSpacing.compactCard))
        Text(label)
    }
}
