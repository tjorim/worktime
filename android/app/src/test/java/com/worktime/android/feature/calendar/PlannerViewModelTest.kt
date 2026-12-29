package com.worktime.android.feature.calendar

import com.worktime.android.core.auth.SessionState
import com.worktime.android.data.model.PublicHoliday
import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.FakePlannerRepository
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.shiftDay
import com.worktime.android.data.repository.vacation
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.toDraft
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlannerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val today = LocalDate.parse("2026-05-26")
    private val repository = FakePlannerRepository()

    private fun viewModel() = PlannerViewModel(repository, today = { today })

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun loadsAndCachesTheMonthsAroundToday() = runTest(dispatcher) {
        repository.timeOff = listOf(vacation("a", "$today"))
        repository.holidays =
            listOf(
                PublicHoliday("2026-05-25", "Tweede Pinksterdag", "Whit Monday"),
                PublicHoliday("2026-05-26", "Regional", "Regional", isGlobal = false, counties = listOf("DE-BY"))
            )
        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(LocalDate.parse("2026-04-01") to LocalDate.parse("2026-08-31")), repository.shiftRequests)
        assertEquals("M", state.shifts[today]?.shiftCode)
        assertEquals(mapOf(LocalDate.parse("2026-05-25") to "Tweede Pinksterdag"), state.holidays)
        assertEquals(listOf("a"), state.entriesOn(today).map { it.entryId })
        assertEquals(state.shifts.size, repository.cachedPlan?.shifts?.size)
    }

    @Test
    fun offlineTheCachedPlanStaysOnScreenWithTheReason() = runTest(dispatcher) {
        repository.cachedPlan =
            CachedPlan(listOf(shiftDay(today, "N")), listOf(vacation("a", "$today")), mapOf("$today" to "Holiday"))
        repository.failure = MutationResult.Error("No connection.")
        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("N", state.shifts[today]?.shiftCode)
        assertEquals(1, state.entries.size)
        assertEquals("Holiday", state.holidays[today])
        assertEquals("No connection.", state.error)
        assertFalse(state.isRefreshing)
    }

    @Test
    fun withoutHolidaysTheTargetIsUnknownUntilARetrySucceeds() = runTest(dispatcher) {
        val monday = LocalDate.parse("2026-05-25")
        repository.holidays = listOf(PublicHoliday("2026-05-25", "Tweede Pinksterdag", "Whit Monday"))
        repository.holidayFailure = MutationResult.Error("Worktime is having trouble.")
        val viewModel = viewModel()
        advanceUntilIdle()

        assertEquals("Worktime is having trouble.", viewModel.state.value.holidayError)
        assertNull(viewModel.state.value.error)
        assertNull(viewModel.state.value.targetFor(monday))

        repository.holidayFailure = null
        viewModel.refresh()
        advanceUntilIdle()

        assertNull(viewModel.state.value.holidayError)
        assertEquals(Duration.ofHours(48), viewModel.state.value.targetFor(monday))
    }

    @Test
    fun retryAlsoReadsTheHolidaysOfAYearBrowsedTo() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        repository.holidayFailure = MutationResult.Error("No connection.")
        viewModel.ensureMonth(YearMonth.parse("2028-03"))
        advanceUntilIdle()
        assertFalse(2028 in viewModel.state.value.holidayYears)

        repository.holidayFailure = null
        viewModel.refresh()
        advanceUntilIdle()

        assertTrue(2028 in viewModel.state.value.holidayYears)
        assertNull(viewModel.state.value.holidayError)
    }

    @Test
    fun anotherOfficeCountryReplacesEveryHoliday() = runTest(dispatcher) {
        repository.holidays =
            listOf(
                PublicHoliday("2026-04-27", "Koningsdag", "King's Day"),
                PublicHoliday("2028-04-27", "Koningsdag", "King's Day")
            )
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.ensureMonth(YearMonth.parse("2028-03"))
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.holidays.size)

        repository.holidayCountry = "BE"
        repository.holidays =
            listOf(
                PublicHoliday("2026-05-01", "Dag van de Arbeid", "Labour Day"),
                PublicHoliday("2028-05-01", "Dag van de Arbeid", "Labour Day")
            )
        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("BE", state.holidayCountry)
        assertEquals(setOf(LocalDate.parse("2026-05-01"), LocalDate.parse("2028-05-01")), state.holidays.keys)
        assertTrue(repository.holidayReads.contains("BE" to 2028))
        assertEquals("BE", repository.cachedPlan?.holidayCountry)
    }

    @Test
    fun aMonthLoadedWhileTheCountryChangesGetsTheNewHolidays() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        moveOfficeToBelgium()

        // The refresh has picked its years, but the old country still counts when the month arrives.
        val gate = CompletableDeferred<Unit>().also { repository.timeOffGate = it }
        viewModel.refresh()
        advanceUntilIdle()
        viewModel.ensureMonth(YearMonth.parse("2028-03"))
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf(LocalDate.parse("2028-05-01")), viewModel.state.value.holidays.keys)
    }

    @Test
    fun aMonthArrivingAfterTheCountryChangedGetsTheNewHolidays() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>().also { repository.shiftsGate = it }
        viewModel.ensureMonth(YearMonth.parse("2028-03"))
        advanceUntilIdle()

        repository.shiftsGate = null
        moveOfficeToBelgium()
        viewModel.refresh()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals("BE", viewModel.state.value.holidayCountry)
        assertEquals(setOf(LocalDate.parse("2028-05-01")), viewModel.state.value.holidays.keys)
    }

    private fun moveOfficeToBelgium() {
        repository.holidayCountry = "BE"
        repository.holidays = listOf(PublicHoliday("2028-05-01", "Dag van de Arbeid", "Labour Day"))
    }

    @Test
    fun holidaysOfTheOldCountryAreDroppedWhenTheNewOnesFail() = runTest(dispatcher) {
        repository.holidays = listOf(PublicHoliday("2026-04-27", "Koningsdag", "King's Day"))
        val viewModel = viewModel()
        advanceUntilIdle()

        repository.holidayCountry = "BE"
        repository.holidayFailure = MutationResult.Error("No connection.")
        viewModel.refresh()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.holidays.isEmpty())
        assertEquals("No connection.", viewModel.state.value.holidayError)
        assertNull(viewModel.state.value.targetFor(LocalDate.parse("2026-05-25")))
    }

    @Test
    fun leaveIsNoDayOffWhileTheFeatureIsOff() = runTest(dispatcher) {
        repository.timeOff = listOf(vacation("a", "$today"))
        val viewModel = viewModel()
        advanceUntilIdle()
        assertEquals("Vacation", viewModel.state.value.daysOff.reasonFor(shiftDay(today, "M")))

        repository.timeOffEnabled = false
        viewModel.refresh()
        advanceUntilIdle()

        assertNull(viewModel.state.value.daysOff.reasonFor(shiftDay(today, "M")))
        assertEquals(false, repository.cachedPlan?.timeOffEnabled)
    }

    @Test
    fun pagingLoadsOnlyMissingMonths() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        repository.shiftRequests.clear()

        viewModel.ensureMonth(YearMonth.parse("2026-06"))
        advanceUntilIdle()
        assertTrue(repository.shiftRequests.isEmpty())

        viewModel.ensureMonth(YearMonth.parse("2026-08"))
        viewModel.ensureMonth(YearMonth.parse("2026-08"))
        advanceUntilIdle()
        assertEquals(listOf(LocalDate.parse("2026-09-01") to LocalDate.parse("2026-09-30")), repository.shiftRequests)
    }

    @Test
    fun aChangedRosterDropsMonthsOfTheOldOne() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.ensureMonth(YearMonth.parse("2026-10"))
        advanceUntilIdle()
        assertNotNull(viewModel.state.value.shifts[LocalDate.parse("2026-10-01")])

        repository.shiftCode = { "N" }
        viewModel.refresh()
        advanceUntilIdle()

        assertNull(viewModel.state.value.shifts[LocalDate.parse("2026-10-01")])
        assertFalse(YearMonth.parse("2026-10") in viewModel.state.value.loadedMonths)
        assertEquals("N", viewModel.state.value.shifts[today]?.shiftCode)
    }

    @Test
    fun savingAddsTheEntryAndClosesTheForm() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.edit(TimeOffDraft(start = today))
        viewModel.saveEditor()
        viewModel.saveEditor()
        advanceUntilIdle()

        assertNull(viewModel.state.value.editor)
        assertEquals(1, repository.timeOffRequests.size)
        assertEquals(1, viewModel.state.value.entriesOn(today).size)
        assertEquals(1, repository.cachedPlan?.timeOff?.size)
        assertEquals("Time off added", viewModel.messages.first().text)
    }

    @Test
    fun aFailedSaveKeepsWhatWasEntered() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        repository.failure = MutationResult.Error("No connection.")

        viewModel.edit(TimeOffDraft(start = today, note = "Dentist"))
        viewModel.saveEditor()
        advanceUntilIdle()

        val editor = viewModel.state.value.editor
        assertEquals("Dentist", editor?.draft?.note)
        assertEquals("No connection.", editor?.error)
        assertEquals(false, editor?.isSaving)
    }

    @Test
    fun undoBringsADeletedEntryBackUnderItsOwnId() = runTest(dispatcher) {
        val entry = vacation("a", "$today", "2026-05-28")
        repository.timeOff = listOf(entry)
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.edit(entry.toDraft())
        viewModel.delete(entry)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.entries.isEmpty())
        assertNull(viewModel.state.value.editor)

        viewModel.messages.first().onUndo?.invoke()
        advanceUntilIdle()
        assertEquals(listOf("a"), viewModel.state.value.entries.map { it.entryId })
        assertEquals("a", repository.timeOffRequests.single().entryId)
    }

    @Test
    fun aListReadBeforeASaveDoesNotHideTheSavedEntry() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        repository.timeOffGate = gate
        viewModel.refresh()
        dispatcher.scheduler.runCurrent()

        viewModel.edit(TimeOffDraft(start = today))
        viewModel.saveEditor()
        dispatcher.scheduler.runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.entries.size)
    }

    @Test
    fun signingOutDropsEverythingOnScreen() = runTest(dispatcher) {
        repository.timeOff = listOf(vacation("a", "$today"))
        val viewModel = viewModel()
        advanceUntilIdle()

        repository.sessionState.value = SessionState.LoggedOut
        advanceUntilIdle()

        assertEquals(PlannerUiState(), viewModel.state.value)
    }
}
