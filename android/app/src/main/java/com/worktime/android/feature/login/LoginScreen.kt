package com.worktime.android.feature.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.worktime.android.core.auth.SessionState
import com.worktime.android.core.config.AppConfig
import com.worktime.android.ui.components.CenteredScrollPane

private const val PRODUCTION_ENVIRONMENT = "prod"

@Composable
fun LoginScreen(
    sessionState: SessionState,
    appConfig: AppConfig,
    isBusy: Boolean,
    errorMessage: String?,
    onLogin: () -> Unit
) {
    CenteredScrollPane(contentPadding = 24.dp) {
        Text(
            text = "Worktime",
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium
        )
        Card(modifier = Modifier.padding(top = 16.dp)) {
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Your current shift, your team and your timer, on your phone.",
                    style = MaterialTheme.typography.bodyLarge
                )
                // A build that doesn't talk to production says so; the rest is noise when signing in.
                if (appConfig.environment != PRODUCTION_ENVIRONMENT) {
                    Text(
                        text = "${appConfig.environment} build, ${appConfig.apiBaseUrl}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (errorMessage == null && sessionState is SessionState.Error) {
                    Text(
                        text = sessionState.message,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(onClick = onLogin, enabled = !isBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isBusy) "Opening sign-in…" else "Sign in")
                }
            }
        }
    }
}
