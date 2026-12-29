package com.worktime.android.ui.components

import android.content.ActivityNotFoundException
import androidx.compose.ui.platform.UriHandler

/** Opens [url] and reports whether a handler existed, rather than crashing on a device without a browser. */
internal fun UriHandler.tryOpenUri(url: String): Boolean = try {
    openUri(url)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: IllegalArgumentException) {
    false
}
