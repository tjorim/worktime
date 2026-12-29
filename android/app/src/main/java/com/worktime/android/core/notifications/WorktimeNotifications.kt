package com.worktime.android.core.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.worktime.android.MainActivity
import com.worktime.android.R
import com.worktime.android.data.repository.CachedTimer
import com.worktime.android.ui.components.formatInstant
import com.worktime.android.ui.components.parseInstant

const val CHANNEL_PLANNED_TASKS = "planned_tasks"
const val CHANNEL_TIME_TRACKING = "time_tracking"
const val CHANNEL_RUNNING_TIMER = "running_timer"
private const val LEGACY_CHANNEL_SYNC_CONFLICTS = "sync_conflicts"

// IMPORTANCE_MIN (not one of the user-facing channels above): this exists only to satisfy the
// foreground-service notification WorkManager requires for expedited work below Android S -- see
// PlannedTaskReminderReconcileWorker (#1225) -- not to alert the user to anything.
const val CHANNEL_BACKGROUND_SYNC = "background_sync"

class WorktimeNotifications(private val context: Context) {
    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channels =
            listOf(
                privateChannel(CHANNEL_PLANNED_TASKS, "Planned tasks"),
                privateChannel(CHANNEL_TIME_TRACKING, "Time tracking"),
                // Silent: it only mirrors a timer the user started.
                privateChannel(CHANNEL_RUNNING_TIMER, "Running timer", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_BACKGROUND_SYNC, "Background sync", NotificationManager.IMPORTANCE_MIN)
            )
        manager.createNotificationChannels(channels)
        // Older builds posted a "sync checked" notification on every refresh; its channel is gone too.
        manager.deleteNotificationChannel(LEGACY_CHANNEL_SYNC_CONFLICTS)
    }

    /**
     * Removes the reminders this app has posted. Called on sign-out so task names don't outlive the
     * session in the shade. Cancels by id rather than `cancelAll()` so the WorkManager foreground
     * notification used by the background reconcile isn't torn down underneath it.
     */
    fun cancelAll() {
        val manager = NotificationManagerCompat.from(context)
        REMINDER_NOTIFICATION_IDS.forEach(manager::cancel)
    }

    fun showPlannedTaskReminder(message: String) {
        show(
            id = NOTIFICATION_ID_PLANNED_TASK_REMINDER,
            channelId = CHANNEL_PLANNED_TASKS,
            title = "Starting soon",
            message = message,
            destination = "today",
            publicText = PUBLIC_TEXT_PLANNED_TASK
        )
    }

    fun showStaleTimer(message: String) {
        show(
            id = NOTIFICATION_ID_TIMER_REMINDER,
            channelId = CHANNEL_TIME_TRACKING,
            title = "Running timer reminder",
            message = message,
            destination = "today",
            publicText = PUBLIC_TEXT_TIMER
        )
    }

    @Suppress("LongParameterList")
    private fun show(
        id: Int,
        channelId: String,
        title: String,
        message: String,
        destination: String,
        publicText: String
    ) {
        val pendingIntent = openApp(id, destination)
        // Task names are personal, so while the device is locked the shade shows only this generic
        // version; the full text appears once the user unlocks.
        val publicVersion =
            NotificationCompat
                .Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_worktime)
                .setContentTitle(PUBLIC_TITLE)
                .setContentText(publicText)
                .build()
        val notification =
            NotificationCompat
                .Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_stat_worktime)
                .setContentTitle(title)
                .setContentText(message)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
        post(id, notification)
    }

    private fun openApp(id: Int, destination: String): PendingIntent {
        // Statements, not a fluent chain: under the non-Robolectric unit-test stubs Intent's
        // setters return null, which would NPE (see WorktimeNotificationsTest).
        // The tap always opens MainActivity, so the session and app-lock gates run before any content.
        val intent = Intent(context, MainActivity::class.java)
        intent.setPackage(context.packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        intent.putExtra(EXTRA_DESTINATION, destination)
        return PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun canNotify(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // canNotify() is that check
    private fun post(id: Int, notification: Notification) {
        if (canNotify()) NotificationManagerCompat.from(context).notify(id, notification)
    }

    /** The running timer with a live count and Stop. [stop] needs the phone unlocked where Android can ask for it. */
    fun showRunningTimer(timer: CachedTimer, taskName: String, stop: PendingIntent) {
        createChannels()
        val startedAt = parseInstant(timer.startTime)?.toEpochMilli() ?: return cancelRunningTimer()
        val builder =
            runningTimer(startedAt, timer.stopping)
                .setContentTitle(taskName)
                .setContentText(if (timer.stopping) "Stopping…" else "Started ${formatInstant(timer.startTime)}")
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(runningTimer(startedAt, timer.stopping).setContentTitle(PUBLIC_TITLE_TIMER).build())
                .setContentIntent(openApp(NOTIFICATION_ID_RUNNING_TIMER, "today"))
        if (!timer.stopping) {
            builder.addAction(
                NotificationCompat.Action
                    .Builder(R.drawable.ic_stat_worktime, "Stop", stop)
                    .setAuthenticationRequired(true)
                    .build()
            )
        }
        post(NOTIFICATION_ID_RUNNING_TIMER, builder.build())
    }

    private fun runningTimer(startedAt: Long, stopping: Boolean) = NotificationCompat
        .Builder(context, CHANNEL_RUNNING_TIMER)
        .setSmallIcon(R.drawable.ic_stat_worktime)
        .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setWhen(startedAt)
        .setShowWhen(!stopping)
        .setUsesChronometer(!stopping)

    fun cancelRunningTimer() = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_RUNNING_TIMER)

    companion object {
        const val EXTRA_DESTINATION = "destination"
        internal const val PUBLIC_TITLE = "Worktime"
        internal const val PUBLIC_TEXT_PLANNED_TASK = "A planned task starts soon"
        internal const val PUBLIC_TEXT_TIMER = "A running timer needs your attention"
        internal const val PUBLIC_TITLE_TIMER = "Timer running"
        private const val NOTIFICATION_ID_RUNNING_TIMER = 1003
        private const val NOTIFICATION_ID_PLANNED_TASK_REMINDER = 1001
        private const val NOTIFICATION_ID_TIMER_REMINDER = 1002
        internal val REMINDER_NOTIFICATION_IDS =
            listOf(NOTIFICATION_ID_PLANNED_TASK_REMINDER, NOTIFICATION_ID_TIMER_REMINDER)
    }
}

private fun privateChannel(
    id: String,
    name: String,
    importance: Int = NotificationManager.IMPORTANCE_DEFAULT
): NotificationChannel = NotificationChannel(id, name, importance).apply {
    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
}
