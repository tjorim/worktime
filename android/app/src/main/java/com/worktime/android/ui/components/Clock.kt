package com.worktime.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Instant
import kotlinx.coroutines.delay

const val SECOND_MS = 1_000L
const val MINUTE_MS = 60_000L

/**
 * The current time, updated on every whole [periodMs]. It rests while the app is in the background and
 * is right again the moment it returns. Read the value as deep as possible: every reader recomposes.
 */
@Composable
fun rememberNow(periodMs: Long): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(Instant.now(), periodMs, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = Instant.now()
                delay(periodMs - System.currentTimeMillis() % periodMs)
            }
        }
    }
}
