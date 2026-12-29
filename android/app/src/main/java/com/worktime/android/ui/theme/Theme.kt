package com.worktime.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Every role a screen uses is set: Material fills the rest with its purple baseline, which clashed
// with the brand blue in the tab bar and on cards.
private val LightColors =
    lightColorScheme(
        primary = WorktimePrimary,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD9E7FF),
        onPrimaryContainer = Color(0xFF00296B),
        secondary = WorktimePrimary,
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFD9E7FF),
        onSecondaryContainer = Color(0xFF00296B),
        background = WorktimeSurface,
        onBackground = Color(0xFF212529),
        surface = WorktimeSurface,
        onSurface = Color(0xFF212529),
        surfaceVariant = Color(0xFFE9ECEF),
        onSurfaceVariant = Color(0xFF495057),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color.White,
        surfaceContainer = Color.White,
        surfaceContainerHigh = Color(0xFFE8ECF4),
        // Cards: white on the tinted page, as on the web.
        surfaceContainerHighest = Color.White,
        outline = Color(0xFF6C757D),
        outlineVariant = Color(0xFFDEE2E6)
    )

private val DarkColors =
    darkColorScheme(
        primary = WorktimePrimaryDark,
        onPrimary = Color(0xFF00296B),
        primaryContainer = Color(0xFF16407F),
        onPrimaryContainer = Color(0xFFD9E7FF),
        secondary = WorktimePrimaryDark,
        onSecondary = Color(0xFF00296B),
        secondaryContainer = Color(0xFF16407F),
        onSecondaryContainer = Color(0xFFD9E7FF),
        background = Color(0xFF0F1216),
        onBackground = Color(0xFFDEE2E6),
        surface = Color(0xFF0F1216),
        onSurface = Color(0xFFDEE2E6),
        surfaceVariant = Color(0xFF343A40),
        onSurfaceVariant = Color(0xFFADB5BD),
        surfaceContainerLowest = Color(0xFF0B0D10),
        surfaceContainerLow = Color(0xFF181C22),
        surfaceContainer = Color(0xFF14181D),
        surfaceContainerHigh = Color(0xFF232931),
        surfaceContainerHighest = Color(0xFF1A1F26),
        outline = Color(0xFF868E96),
        outlineVariant = Color(0xFF495057)
    )

// 20dp cards, 24dp for the shift hero; pill shapes stay reserved for filter/status
// chips, which already default to extraLarge in Material 3. See the design system proposal
// in docs/archive/android-audit-2026-08.md.
private val WorktimeShapes =
    Shapes(
        extraSmall = RoundedCornerShape(4.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(20.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(28.dp)
    )

private val Base = Typography()

/** Heavier headings and evenly spaced digits, so times line up and a running timer doesn't jitter. */
private val WorktimeTypography =
    Typography(
        displayMedium = Base.displayMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    )

private val LocalEventColors = staticCompositionLocalOf { LightEventColors }
private val LocalShiftColors = staticCompositionLocalOf { LightShiftColors }

/** 4dp-based spacing scale — see docs/archive/android-audit-2026-08.md's proposed design system. */
object WorktimeSpacing {
    val tight = 4.dp
    val inline = 8.dp
    val compactCard = 12.dp
    val standard = 16.dp
    val section = 24.dp
    val majorSeparation = 32.dp
}

/** Named tokens that live alongside `MaterialTheme` rather than replacing it. */
object WorktimeTheme {
    val shiftColors: ShiftColors
        @Composable
        get() = LocalShiftColors.current
    val eventColors: EventColors
        @Composable
        get() = LocalEventColors.current
}

@Composable
fun WorktimeTheme(content: @Composable () -> Unit) {
    val darkTheme = isSystemInDarkTheme()
    CompositionLocalProvider(
        LocalShiftColors provides if (darkTheme) DarkShiftColors else LightShiftColors,
        LocalEventColors provides if (darkTheme) DarkEventColors else LightEventColors
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            shapes = WorktimeShapes,
            typography = WorktimeTypography,
            content = content
        )
    }
}
