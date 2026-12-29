package com.worktime.android.feature.log

import com.worktime.android.core.auth.SessionState
import com.worktime.android.data.repository.FakePlannerRepository
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.task
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LogViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("Europe/Brussels")
    private val now = Instant.parse("2026-05-26T12:00:00Z")
    private val today = LocalDate.parse("2026-05-26")
    private val monday = LocalDate.parse("2026-05-25")
    private val repository = FakePlannerRepository()

    private fun viewModel() = LogViewModel(repository, now = { now }, zone = { zone })

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun readsNothingUntilTheLogIsOpened() = runTest(dispatcher) {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.refresh()
        advanceUntilIdle()
        assertEquals(0, repository.taskReads)

        viewModel.onOpened()
        advanceUntilIdle()

        assertEquals(1, repository.taskReads)
        assertEquals(emptyList<Any>(), viewModel.state.value.tasks)
        assertNotNull(viewModel.state.value.weeks[monday.minusWeeks(1)])
    }

    @Test
    fun aNewTaskContinuesWhereTheLastOneEnded() = runTest(dispatcher) {
        repository.tasks = listOf(task("a", "2026-05-26T06:00:00Z", "2026-05-26T08:15:30Z"))
        val viewModel = opened()

        viewModel.addTask()

        val form = viewModel.state.value.editor?.form
        assertEquals(today, form?.date)
        assertEquals(LocalTime.of(10, 15), form?.start)
        assertEquals(LocalTime.of(14, 0), form?.stop)
    }

    @Test
    fun renamingATaskKeepsItsExactTimes() = runTest(dispatcher) {
        val original = task("a", "2026-05-26T06:00:12.345Z", "2026-05-26T06:00:40.500Z")
        repository.tasks = listOf(original)
        val viewModel = opened()

        viewModel.editTask(original)
        val editor = requireNotNull(viewModel.state.value.editor)
        assertNull(editor.timeProblem(zone, now))
        viewModel.onFormChanged(editor.form.copy(text = "Renamed"))
        viewModel.saveEditor("label-1")
        advanceUntilIdle()

        val draft = repository.savedDrafts.single()
        assertEquals("Renamed", draft.text)
        assertEquals(Instant.parse("2026-05-26T06:00:12.345Z"), draft.start)
        assertEquals(Instant.parse("2026-05-26T06:00:40.500Z"), draft.stop)
    }

    @Test
    fun aCorrectedStopLeavesTheStartExact() = runTest(dispatcher) {
        val original = task("a", "2026-05-26T06:00:12Z", "2026-05-26T08:00:30Z")
        repository.tasks = listOf(original)
        val viewModel = opened()

        viewModel.editTask(original)
        val form = requireNotNull(viewModel.state.value.editor).form
        viewModel.onFormChanged(form.copy(stop = LocalTime.of(9, 30)))
        viewModel.saveEditor("label-1")
        advanceUntilIdle()

        val draft = repository.savedDrafts.single()
        assertEquals(Instant.parse("2026-05-26T06:00:12Z"), draft.start)
        assertEquals(Instant.parse("2026-05-26T07:30:00Z"), draft.stop)
    }

    @Test
    fun aTaskMovedToAnotherWeekMovesOnScreen() = runTest(dispatcher) {
        val original = task("a", "2026-05-26T06:00:00Z", "2026-05-26T08:00:00Z")
        repository.tasks = listOf(original)
        val viewModel = opened()

        viewModel.editTask(original)
        val form = requireNotNull(viewModel.state.value.editor).form
        viewModel.onFormChanged(form.copy(date = today.minusWeeks(1)))
        viewModel.saveEditor("label-1")
        advanceUntilIdle()

        val weeks = viewModel.state.value.weeks
        assertEquals(emptyList<String>(), weeks[monday]?.map { it.id })
        assertEquals(listOf("a"), weeks[monday.minusWeeks(1)]?.map { it.id })
    }

    @Test
    fun aRejectedTaskStaysInTheForm() = runTest(dispatcher) {
        val viewModel = opened()
        viewModel.addTask()
        repository.failure = MutationResult.ValidationError("That overlaps another task.")

        viewModel.saveEditor("label-1")
        advanceUntilIdle()

        assertEquals("That overlaps another task.", viewModel.state.value.editor?.error)
        assertEquals(false, viewModel.state.value.editor?.isSaving)
    }

    @Test
    fun undoLogsADeletedTaskAgain() = runTest(dispatcher) {
        val original = task("a", "2026-05-26T06:00:12Z", "2026-05-26T08:00:30Z").copy(includesBreak = true)
        repository.tasks = listOf(original)
        val viewModel = opened()

        viewModel.deleteTask(original)
        advanceUntilIdle()
        assertEquals(emptyList<Any>(), viewModel.state.value.tasks)
        viewModel.messages.first().onUndo?.invoke()
        advanceUntilIdle()

        val restored = viewModel.state.value.tasks?.single()
        assertEquals(original.text to original.startTime, restored?.let { it.text to it.startTime })
        assertEquals(original.stopTime to true, restored?.let { it.stopTime to it.includesBreak })
    }

    @Test
    fun aReadThatBeganBeforeASaveDoesNotUndoIt() = runTest(dispatcher) {
        val viewModel = opened()
        val gate = CompletableDeferred<Unit>()
        repository.tasksGate = gate
        viewModel.refresh()
        dispatcher.scheduler.runCurrent()

        viewModel.addTask()
        viewModel.saveEditor("label-1")
        dispatcher.scheduler.runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.tasks?.size)
    }

    @Test
    fun anotherAccountStartsWithAnEmptyLog() = runTest(dispatcher) {
        repository.tasks = listOf(task("a", "2026-05-26T06:00:00Z", "2026-05-26T08:00:00Z"))
        val viewModel = opened()
        repository.tasks = emptyList()

        repository.sessionState.value = SessionState.LoggedOut
        advanceUntilIdle()
        assertNull(viewModel.state.value.tasks)
        repository.sessionState.value = SessionState.Authenticated(true, 2, "account-b")
        advanceUntilIdle()

        assertEquals(emptyList<Any>(), viewModel.state.value.tasks)
    }

    @Test
    fun formTimesAreCheckedInLocalTime() {
        val form = TaskForm(date = today, start = LocalTime.of(22, 0), stop = LocalTime.of(6, 0))

        assertEquals(Instant.parse("2026-05-27T04:00:00Z"), form.stopInstant(zone))
        assertNull(form.timeProblem(zone, now))
        assertEquals("Stop must be later than start.", form.copy(stop = LocalTime.of(22, 0)).timeProblem(zone, now))
        assertEquals("A running timer can't start in the future.", form.copy(stop = null).timeProblem(zone, now))
        assertNull(form.copy(start = LocalTime.of(8, 0), stop = null).timeProblem(zone, now))
    }

    private fun kotlinx.coroutines.test.TestScope.opened(): LogViewModel {
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.onOpened()
        advanceUntilIdle()
        return viewModel
    }
}
