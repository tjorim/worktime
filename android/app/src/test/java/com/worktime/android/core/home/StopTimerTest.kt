package com.worktime.android.core.home

import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.repository.CachedTimer
import com.worktime.android.data.repository.DashboardRepository
import com.worktime.android.data.repository.FakePlannerRepository
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.task
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StopTimerTest {
    private val tappedAt = Instant.parse("2026-05-26T09:00:00Z")
    private val running = task("a", "2026-05-26T08:00:00Z", null)
    private val dashboard = mockk<DashboardRepository>()
    private val planner = FakePlannerRepository()

    private suspend fun stop() = stopIfRunning(dashboard, planner, "a", tappedAt)

    @Test
    fun stopsTheTimerAtTheMomentOfTheTap() = runTest {
        coEvery { dashboard.getRunningTask() } returns MutationResult.Success(running)

        assertEquals(StopOutcome.Done(null), stop())
        assertEquals(listOf("a" to tappedAt), planner.stops)
    }

    @Test
    fun leavesATimerAloneThatAlreadyEndedOrWasReplaced() = runTest {
        coEvery { dashboard.getRunningTask() } returns MutationResult.Success(null)
        assertEquals(StopOutcome.Done(null), stop())

        val other = running.copy(id = "b")
        coEvery { dashboard.getRunningTask() } returns MutationResult.Success(other)
        assertEquals(StopOutcome.Done(other), stop())

        assertTrue(planner.stops.isEmpty())
    }

    @Test
    fun aRefusedStopShowsTheTimerRunningAgain() = runTest {
        coEvery { dashboard.getRunningTask() } returns MutationResult.Success(running)
        planner.failure = MutationResult.ValidationError("No.")

        assertEquals(StopOutcome.Done(running), stop())
    }

    @Test
    fun aPendingStopSurvivesReadsUntilItsWorkerSettlesIt() {
        val stopping = CachedTimer("a", running.text, running.startTime, stopping = true)
        fun after(task: TaskRecord?, settled: Boolean = false) =
            timerAfterRead(stopping, task, canNotify = true, stopSettled = settled)

        assertEquals(true, after(running)?.stopping)
        assertEquals(false, after(running, settled = true)?.stopping)
        assertEquals(false, after(running.copy(id = "b"))?.stopping)
        assertEquals(null, after(null))
    }

    @Test
    fun failuresAreRetriedUnlessSignedOut() = runTest {
        coEvery { dashboard.getRunningTask() } returns MutationResult.Error("No connection.")
        assertEquals(StopOutcome.Retry, stop())

        coEvery { dashboard.getRunningTask() } returns MutationResult.Success(running)
        planner.failure = MutationResult.Error("No connection.")
        assertEquals(StopOutcome.Retry, stop())
        planner.failure = MutationResult.LoggedOut
        assertEquals(StopOutcome.SignedOut, stop())
    }
}
