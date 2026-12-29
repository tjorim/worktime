package com.worktime.android.core.home

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.worktime.android.app.WorktimeAndroidApplication
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.repository.DashboardRepository
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.PlannerRepository
import java.time.Instant
import java.util.concurrent.TimeUnit

private const val EXTRA_TASK_ID = "task_id"
private const val KEY_STOPPED_AT = "stopped_at"
private const val REQUEST_STOP = 3002
private const val RETRY_SECONDS = 10L

/**
 * The Stop button of the notification and the widget. The moment of the tap is recorded here and sent by a
 * worker, so without a connection the timer still ends when the user stopped it, not when it got through.
 */
class StopTimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val input =
            Data.Builder().putString(EXTRA_TASK_ID, taskId).putLong(KEY_STOPPED_AT, System.currentTimeMillis()).build()
        val request =
            OneTimeWorkRequestBuilder<StopTimerWorker>()
                .setInputData(input)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, RETRY_SECONDS, TimeUnit.SECONDS)
                .build()
        // KEEP: a second tap on the same timer must not move the stop time.
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork("stop_timer_$taskId", ExistingWorkPolicy.KEEP, request)
        launchWithSurfaces(context) { onStopRequested(taskId) }
    }

    companion object {
        fun pendingIntent(context: Context, taskId: String): PendingIntent {
            val intent = Intent(context, StopTimerReceiver::class.java)
            intent.putExtra(EXTRA_TASK_ID, taskId)
            return PendingIntent.getBroadcast(
                context,
                REQUEST_STOP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

class StopTimerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as? WorktimeAndroidApplication)?.container ?: return Result.failure()
        val owner = container.plannerRepository.owner
        val taskId = inputData.getString(EXTRA_TASK_ID) ?: return Result.failure()
        val stoppedAt = Instant.ofEpochMilli(inputData.getLong(KEY_STOPPED_AT, System.currentTimeMillis()))
        val outcome = stopIfRunning(container.dashboardRepository, container.plannerRepository, taskId, stoppedAt)
        if (outcome is StopOutcome.Retry) return Result.retry()
        if (outcome is StopOutcome.Done) container.homeSurfaces.onTimerRead(outcome.running, owner, stopSettled = true)
        container.notifyExternalChange()
        return Result.success()
    }
}

internal sealed interface StopOutcome {
    /** The server's answer is known: [running] is the timer that is still on, if any. */
    data class Done(val running: TaskRecord?) : StopOutcome

    data object Retry : StopOutcome

    data object SignedOut : StopOutcome
}

/**
 * Stops [taskId] unless something else already did; the server makes the same check, so a stop in between
 * keeps its own time. A stop the server refuses leaves the timer running, and showing it running again says so.
 */
internal suspend fun stopIfRunning(
    dashboard: DashboardRepository,
    planner: PlannerRepository,
    taskId: String,
    stoppedAt: Instant
): StopOutcome {
    val running =
        when (val result = dashboard.getRunningTask()) {
            is MutationResult.Success -> result.value
            MutationResult.LoggedOut -> return StopOutcome.SignedOut
            else -> return StopOutcome.Retry
        }
    if (running?.id != taskId) return StopOutcome.Done(running)
    return when (planner.stopTask(taskId, stoppedAt)) {
        is MutationResult.Success -> StopOutcome.Done(null)
        is MutationResult.ValidationError -> StopOutcome.Done(running)
        MutationResult.LoggedOut -> StopOutcome.SignedOut
        else -> StopOutcome.Retry
    }
}
