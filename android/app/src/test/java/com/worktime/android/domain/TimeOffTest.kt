package com.worktime.android.domain

import com.worktime.android.data.repository.vacation
import com.worktime.android.data.repository.weekly
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeOffTest {
    private val tuesday = LocalDate.parse("2026-05-26")

    @Test
    fun coversItsDaysInclusive() {
        val entry = vacation("a", "2026-05-26", "2026-05-28")

        assertFalse(entry.covers(tuesday.minusDays(1)))
        assertTrue(entry.covers(tuesday))
        assertTrue(entry.covers(tuesday.plusDays(2)))
        assertFalse(entry.covers(tuesday.plusDays(3)))
        assertTrue(weekly("w", weekday = 2).covers(tuesday.plusWeeks(9)))
        assertFalse(weekly("w", weekday = 2).covers(tuesday.plusDays(1)))
    }

    @Test
    fun leaveShareCombinesHalvesAndCountsOverlapsOnce() {
        val day = "2026-05-26"
        val morning = vacation("a", day, flag = "half_am")
        val afternoon = vacation("b", day, flag = "half_pm")

        assertEquals(0.5, leaveShare(tuesday, listOf(morning, morning)), 0.0)
        assertEquals(1.0, leaveShare(tuesday, listOf(morning, afternoon)), 0.0)
        assertEquals(1.0, leaveShare(tuesday, listOf(vacation("c", day), morning)), 0.0)
    }

    @Test
    fun workingEntriesAreNotLeave() {
        val course = vacation("a", "2026-05-26").copy(entryType = "course")
        val onsite = vacation("b", "2026-05-26", flag = "onsite")

        assertEquals(0.0, leaveShare(tuesday, listOf(course, onsite)), 0.0)
    }

    @Test
    fun aDraftBecomesTheKindItsDaysDescribe() {
        val single = TimeOffDraft(start = tuesday, note = " Dentist ").toRequest()
        val range = TimeOffDraft(start = tuesday, end = tuesday.plusDays(1)).toRequest()
        val repeating = TimeOffDraft(weekly = true, start = tuesday, weekday = 5).toRequest()

        assertEquals(listOf("date", "2026-05-26", null, null, null), single.shape())
        assertEquals("Dentist", single.note)
        assertEquals(listOf("range", null, "2026-05-26", "2026-05-27", null), range.shape())
        assertEquals(listOf("weekly", null, null, null, 5), repeating.shape())
    }

    private fun com.worktime.android.data.model.TimeOffMutationRequest.shape() =
        listOf(entryKind, date, startDate, endDate, weekday)

    @Test
    fun restoringKeepsTheEntryAndItsId() {
        val entry = weekly("w", weekday = 3).copy(note = "Parental leave")

        val request = entry.toRestoreRequest()

        assertEquals("w", request.entryId)
        assertEquals(listOf("weekly", null, null, null, 3), request.shape())
        assertEquals("Parental leave", request.note)
    }

    @Test
    fun overlapsAreFoundAcrossKindsButNotWithItself() {
        val range = vacation("range", "2026-05-20", "2026-05-26")
        val wednesdays = weekly("weekly", weekday = 3)
        val entries = listOf(range, wednesdays)
        fun overlaps(draft: TimeOffDraft) = draft.overlapping(entries).map { it.entryId }

        assertEquals(listOf("range"), overlaps(TimeOffDraft(start = tuesday)))
        assertEquals(listOf("weekly"), overlaps(TimeOffDraft(start = tuesday.plusDays(1))))
        assertEquals(listOf("range", "weekly"), overlaps(TimeOffDraft(weekly = true, start = tuesday, weekday = 3)))
        assertEquals(emptyList<String>(), overlaps(range.toDraft().copy(start = tuesday)))
    }

    @Test
    fun aPeriodCannotEndBeforeItStarts() {
        val draft = TimeOffDraft(start = tuesday, end = tuesday.minusDays(1))

        assertTrue(draft.endsBeforeStart)
        assertFalse(draft.copy(weekly = true).endsBeforeStart)
    }

    @Test
    fun unknownWireValuesFallBackInsteadOfCrashing() {
        assertEquals(TimeOffType.Other, TimeOffType.of("sabbatical"))
        assertEquals(TimeOffFlag.FullDay, TimeOffFlag.of("quarter"))
    }
}
