package com.worktime.android.core.home

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.worktime.android.app.WorktimeAndroidApplication
import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.PlannerRepository
import com.worktime.android.data.repository.planWindow
import java.time.LocalDate

/** Brings the widget up to date now and then, for days on which the app itself is never opened. */
class HomeRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as? WorktimeAndroidApplication)?.container ?: return Result.failure()
        refreshCachedPlan(container.plannerRepository, LocalDate.now())
        val owner = container.plannerRepository.owner
        val running = container.dashboardRepository.getRunningTask()
        if (running is MutationResult.Success) container.homeSurfaces.onTimerRead(running.value, owner)
        container.homeSurfaces.refreshWidgets()
        // A failed read keeps what is on the phone; the next period tries again.
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "home_refresh"
    }
}

internal suspend fun refreshCachedPlan(repository: PlannerRepository, today: LocalDate) {
    // Every read below must be of the same account as the save, also when the user switches meanwhile.
    val owner = repository.owner
    val window = planWindow(today)
    val shifts = repository.loadShifts(window.first().atDay(1), window.last().atEndOfMonth())
    val timeOff = repository.listTimeOff()
    val settings = repository.loadPlanSettings()
    if (shifts !is MutationResult.Success || timeOff !is MutationResult.Success) return
    // Holidays hardly change and come along whenever the app itself loads.
    val cached = repository.loadCachedPlan()
    if (owner != repository.owner) return
    val plan =
        cached?.copy(shifts = shifts.value, timeOff = timeOff.value)
            ?: CachedPlan(shifts.value, timeOff.value, holidays = emptyMap())
    val timeOffEnabled = (settings as? MutationResult.Success)?.value?.timeOffEnabled ?: plan.timeOffEnabled
    repository.saveCachedPlan(owner, plan.copy(timeOffEnabled = timeOffEnabled))
}
