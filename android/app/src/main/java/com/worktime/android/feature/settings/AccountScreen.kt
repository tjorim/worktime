package com.worktime.android.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import com.worktime.android.BuildConfig
import com.worktime.android.core.auth.OidcConfig
import com.worktime.android.core.config.AppConfig
import com.worktime.android.core.config.WebEntryPoint
import com.worktime.android.core.storage.BiometricLockPreferences
import com.worktime.android.core.storage.NotificationPreferences
import com.worktime.android.data.model.Identity
import com.worktime.android.feature.dashboard.DashboardUiState
import com.worktime.android.ui.components.ScreenList
import com.worktime.android.ui.components.SummaryCard
import com.worktime.android.ui.components.tryOpenUri

private const val IDLE_TIMEOUT_OPTION_1_MIN = 1
private const val IDLE_TIMEOUT_OPTION_5_MIN = 5
private const val IDLE_TIMEOUT_OPTION_15_MIN = 15
private const val IDLE_TIMEOUT_OPTION_30_MIN = 30
private val IDLE_TIMEOUT_OPTIONS_MINUTES =
    listOf(IDLE_TIMEOUT_OPTION_1_MIN, IDLE_TIMEOUT_OPTION_5_MIN, IDLE_TIMEOUT_OPTION_15_MIN, IDLE_TIMEOUT_OPTION_30_MIN)

@Composable
fun AccountScreen(
    uiState: DashboardUiState,
    appConfig: AppConfig,
    oidcConfig: OidcConfig,
    notificationPreferences: NotificationPreferences,
    apiBaseUrlOverride: String?,
    onApiBaseUrlOverrideSave: (String) -> Unit,
    onApiBaseUrlOverrideClear: () -> Unit,
    onPlannedTaskNotificationsChanged: (Boolean) -> Unit,
    onTimeTrackingNotificationsChanged: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    biometricLockPreferences: BiometricLockPreferences,
    onBiometricLockEnabledChanged: (Boolean) -> Unit,
    onBiometricIdleTimeoutChanged: (Int) -> Unit,
    onLogout: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    var showChangelog by rememberSaveable { mutableStateOf(false) }
    // Shown from the start while an override is active: it explains where the data comes from.
    var showAdvanced by rememberSaveable(apiBaseUrlOverride) { mutableStateOf(apiBaseUrlOverride != null) }
    var webOpenFailed by rememberSaveable { mutableStateOf(false) }
    val webBaseUrl = apiBaseUrlOverride ?: appConfig.apiBaseUrl
    val identity = (uiState as? DashboardUiState.Success)?.dashboard?.identity

    ScreenList(title = "Account") {
        item { SignedInCard(identity, onLogout) }
        item {
            RemindersCard(
                preferences = notificationPreferences,
                onPlannedTasksChanged = onPlannedTaskNotificationsChanged,
                onTimeTrackingChanged = onTimeTrackingNotificationsChanged,
                onOpenNotificationSettings = onOpenNotificationSettings
            )
        }
        item {
            AppLockCard(
                preferences = biometricLockPreferences,
                onLockEnabledChanged = onBiometricLockEnabledChanged,
                onIdleTimeoutChanged = onBiometricIdleTimeoutChanged
            )
        }
        item {
            WebManagementCard(
                showAdministration = identity?.isAdmin == true,
                openFailed = webOpenFailed,
                onOpen = { entryPoint ->
                    webOpenFailed = !uriHandler.tryOpenUri(entryPoint.url(webBaseUrl))
                }
            )
        }
        item {
            AboutCard(
                onShowChangelog = { showChangelog = true },
                onOpenPrivacyPolicy = { uriHandler.tryOpenUri(PRIVACY_POLICY_URL) },
                showAdvanced = showAdvanced,
                onToggleAdvanced = { showAdvanced = !showAdvanced }
            )
        }
        if (showAdvanced) {
            item { EnvironmentCard(appConfig, oidcConfig, apiBaseUrlOverride, webBaseUrl) }
            item {
                ApiBaseUrlOverrideCard(
                    appConfig = appConfig,
                    apiBaseUrlOverride = apiBaseUrlOverride,
                    onSave = onApiBaseUrlOverrideSave,
                    onClear = onApiBaseUrlOverrideClear
                )
            }
        }
    }

    if (showChangelog) {
        ChangelogDialog(onDismiss = { showChangelog = false })
    }
}

@Composable
private fun SignedInCard(identity: Identity?, onLogout: () -> Unit) {
    SummaryCard(title = identity?.displayName ?: "Signed in") {
        if (identity != null) text("Username", identity.username)
        content { OutlinedButton(onClick = onLogout) { Text("Sign out") } }
    }
}

@Composable
private fun RemindersCard(
    preferences: NotificationPreferences,
    onPlannedTasksChanged: (Boolean) -> Unit,
    onTimeTrackingChanged: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Unit
) {
    SummaryCard(title = "Reminders") {
        content {
            SwitchRow("Before a planned task starts", preferences.plannedTasksEnabled, onPlannedTasksChanged)
            SwitchRow("When a timer runs for 8 hours", preferences.timeTrackingEnabled, onTimeTrackingChanged)
            TextButton(onClick = onOpenNotificationSettings) {
                Text("Open notification settings")
            }
        }
    }
}

/** One toggle for the whole row, so the label is part of the touch target and of what is read out. */
@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .minimumInteractiveComponentSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun AppLockCard(
    preferences: BiometricLockPreferences,
    onLockEnabledChanged: (Boolean) -> Unit,
    onIdleTimeoutChanged: (Int) -> Unit
) {
    SummaryCard(title = "App lock") {
        content {
            SwitchRow("Require unlock after idle", preferences.lockEnabled, onLockEnabledChanged)
            Text(
                text =
                "Uses your device's biometric or screen-lock credential to re-confirm it's you " +
                    "after Worktime has been in the background past the idle timeout below.",
                style = MaterialTheme.typography.bodySmall
            )
            if (preferences.lockEnabled) {
                IdleTimeoutDropdown(
                    selectedMinutes = preferences.idleTimeoutMinutes,
                    onSelected = onIdleTimeoutChanged
                )
            }
        }
    }
}

@Composable
private fun EnvironmentCard(
    appConfig: AppConfig,
    oidcConfig: OidcConfig,
    apiBaseUrlOverride: String?,
    webBaseUrl: String
) {
    SummaryCard(title = "Environment") {
        text("Environment", appConfig.environment)
        text("API base URL", webBaseUrl)
        if (apiBaseUrlOverride != null) {
            text("Build default", appConfig.apiBaseUrl)
        }
        text("OIDC config", "${webBaseUrl.trimEnd('/')}/api/auth/oidc-config")
        text("OIDC client ID", oidcConfig.clientId)
        text("OIDC scope", oidcConfig.scope)
    }
}

private const val PRIVACY_POLICY_URL = "https://worktime.tjor.im/privacy"

@Composable
private fun AboutCard(
    onShowChangelog: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    showAdvanced: Boolean,
    onToggleAdvanced: () -> Unit
) {
    SummaryCard(title = "About") {
        text("Version", BuildConfig.VERSION_NAME)
        content {
            TextButton(onClick = onShowChangelog) { Text("What’s new") }
            TextButton(onClick = onOpenPrivacyPolicy) { Text("Privacy policy") }
            TextButton(onClick = onToggleAdvanced) {
                Text(if (showAdvanced) "Hide server details" else "Show server details")
            }
        }
    }
}

/** Time off, settings and administration live on the web; this card is the way there. */
@Composable
internal fun WebManagementCard(showAdministration: Boolean, openFailed: Boolean, onOpen: (WebEntryPoint) -> Unit) {
    SummaryCard(title = "Manage on the web") {
        content {
            Text(
                text =
                "Time off, work location defaults, labels, templates, settings and account deletion " +
                    "are managed in Worktime on the web.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(onClick = { onOpen(WebEntryPoint.TimeOff) }) { Text("Manage time off") }
            Button(onClick = { onOpen(WebEntryPoint.Settings) }) { Text("Open settings") }
            if (showAdministration) {
                Button(onClick = { onOpen(WebEntryPoint.Administration) }) { Text("Open administration") }
            }
            if (openFailed) {
                Text(
                    text = "No app on this device could open the web page.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun IdleTimeoutDropdown(selectedMinutes: Int, onSelected: (Int) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = "$selectedMinutes min",
            onValueChange = {},
            readOnly = true,
            label = { Text("Idle timeout") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(androidx.compose.material3.ExposedDropdownMenuAnchorType.PrimaryNotEditable, true)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            IDLE_TIMEOUT_OPTIONS_MINUTES.forEach { minutes ->
                DropdownMenuItem(
                    text = { Text("$minutes min") },
                    onClick = {
                        onSelected(minutes)
                        expanded = false
                    }
                )
            }
        }
    }
}
