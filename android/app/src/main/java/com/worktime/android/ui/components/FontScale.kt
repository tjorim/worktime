package com.worktime.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

private const val LARGE_TEXT = 1.3f

/** Whether text is so large that things which normally sit side by side need a line of their own. */
@Composable
fun isLargeText(): Boolean = LocalDensity.current.fontScale > LARGE_TEXT

/** For labels in a fixed space, such as five tabs in one bar: they grow until they would be cut off. */
@Composable
fun CappedFontScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(LARGE_TEXT)),
        content = content
    )
}
