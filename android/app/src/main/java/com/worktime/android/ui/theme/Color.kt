package com.worktime.android.ui.theme

import androidx.compose.ui.graphics.Color
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.domain.TimeOffType
import com.worktime.android.domain.isWeekly
import com.worktime.android.domain.type

// --- Brand ---
// Matches the web app's --wt-primary-color (frontend/src/styles/_variables.scss), which
// stays pinned across light/dark there. Android's dark scheme still needs a lighter tone for
// contrast on dark surfaces, so WorktimePrimaryDark mirrors the accent web itself switches to
// in dark mode (--wt-month-calendar-today-border: #6ea8fe) rather than inventing a new color.
val WorktimePrimary = Color(0xFF0D6EFD)
val WorktimePrimaryDark = Color(0xFF6EA8FE)
val WorktimeSurface = Color(0xFFF3F5FA)

/** A shift-status color pair, analogous to a Material 3 container/on-container role. */
data class ShiftColorPair(val container: Color, val onContainer: Color)

/** Per-shift-type color roles, mirrored from web's `--wt-shift-*`/`--wt-shift-*-text` pairs. */
data class ShiftColors(
    val morning: ShiftColorPair,
    val late: ShiftColorPair,
    val day: ShiftColorPair,
    val night: ShiftColorPair,
    val off: ShiftColorPair
)

// Light values mirror frontend/src/styles/_variables.scss's :root --wt-shift-* declarations.
val LightShiftColors =
    ShiftColors(
        morning = ShiftColorPair(Color(0xFF1976D2), Color(0xFFFFFFFF)),
        late = ShiftColorPair(Color(0xFFBF360C), Color(0xFFFFFFFF)),
        day = ShiftColorPair(Color(0xFFF57C00), Color(0xFF111111)),
        night = ShiftColorPair(Color(0xFF7B1FA2), Color(0xFFFFFFFF)),
        off = ShiftColorPair(Color(0xFF616161), Color(0xFFFFFFFF))
    )

// Dark values mirror the same file's [data-bs-theme="dark"] --wt-shift-* declarations, already
// contrast-audited there (see the AA-pass comments next to --wt-shift-day-text/-off-text).
val DarkShiftColors =
    ShiftColors(
        morning = ShiftColorPair(Color(0xFF1565C0), Color(0xFFE3F2FD)),
        late = ShiftColorPair(Color(0xFF8D3200), Color(0xFFFFE0B2)),
        day = ShiftColorPair(Color(0xFFB85500), Color(0xFFFFFFFF)),
        night = ShiftColorPair(Color(0xFF4527A0), Color(0xFFEDE7F6)),
        off = ShiftColorPair(Color(0xFF616161), Color(0xFFFFFFFF))
    )

/** Resolves a `ShiftSummary.code` ("M"/"L"/"D"/"N"/"O") to its color pair. */
fun ShiftColors.forShiftCode(code: String): ShiftColorPair = when (code) {
    "M" -> morning
    "L" -> late
    "D" -> day
    "N" -> night
    else -> off
}

/** Time-off colors per entry type, for the bar next to an entry and under a calendar day. */
data class EventColors(
    val vacation: Color,
    val business: Color,
    val course: Color,
    val inOffice: Color,
    val weekend: Color,
    val recurring: Color,
    val birthday: Color,
    val ill: Color,
    val other: Color
)

// Mirrors the full-day backgrounds in frontend/src/styles/event-palette.css, light then dark.
val LightEventColors =
    EventColors(
        vacation = Color(0xFFEC0000),
        business = Color(0xFFFF9500),
        course = Color(0xFFD9AD00),
        inOffice = Color(0xFF008899),
        weekend = Color(0xFF990099),
        recurring = Color(0xFF8B5A2B),
        birthday = Color(0xFF0000CC),
        ill = Color(0xFF336600),
        other = Color(0xFF6C757D)
    )

val DarkEventColors =
    EventColors(
        vacation = Color(0xFFC62828),
        business = Color(0xFFE68A00),
        course = Color(0xFFC9A100),
        inOffice = Color(0xFF00838F),
        weekend = Color(0xFFA020A0),
        recurring = Color(0xFFA06A3A),
        birthday = Color(0xFF4F5FC9),
        ill = Color(0xFF2E7D32),
        other = Color(0xFF6C757D)
    )

/** The standing day off (a weekly vacation entry) has its own color, as on the web. */
fun EventColors.forEntry(entry: TimeOffEntry): Color = when (entry.type) {
    TimeOffType.Vacation -> if (entry.isWeekly) recurring else vacation
    TimeOffType.Business -> business
    TimeOffType.Course -> course
    TimeOffType.InOffice -> inOffice
    TimeOffType.Weekend -> weekend
    TimeOffType.Birthday -> birthday
    TimeOffType.Ill -> ill
    TimeOffType.Other -> other
}
