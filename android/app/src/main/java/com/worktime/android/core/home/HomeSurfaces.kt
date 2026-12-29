package com.worktime.android.core.home

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.worktime.android.MainActivity
import com.worktime.android.R
import com.worktime.android.core.notifications.WorktimeNotifications
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.CachedTimer
import com.worktime.android.data.repository.PlanCache
import com.worktime.android.ui.components.parseInstant
import java.time.LocalDateTime
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Everything Worktime shows outside its own window: the home-screen widget and the running-timer
 * notification. Both draw from what is stored on the phone, so they work without a connection.
 */
class HomeSurfaces(
    private val context: Context,
    private val cache: PlanCache,
    /** The signed-in account's cache key, or null while signed out. */
    private val accountKey: () -> String?,
    /** With the app lock on, task names stay inside the app. */
    private val hideTaskNames: suspend () -> Boolean
) {
    private val notifications = WorktimeNotifications(context)
    private val mutex = Mutex()

    /**
     * The server said which timer runs, or that none does. [owner] is the account it was read for; an answer
     * for another one is dropped. [stopSettled] is set by the stop worker only, see [timerAfterRead].
     */
    suspend fun onTimerRead(task: TaskRecord?, owner: String? = accountKey(), stopSettled: Boolean = false) =
        mutex.withLock {
            val key = accountKey()?.takeIf { it == owner } ?: return@withLock
            val shown = cache.loadTimer(key)
            val timer = timerAfterRead(shown, task, notifications.canNotify(), stopSettled)
            // Unchanged: leave the notification alone, also when the user swiped it away.
            if (timer == shown) return@withLock
            cache.saveTimer(key, timer)
            showTimer(timer)
            drawWidgets()
        }

    /** Stop was tapped: say so at once, while the request may still be waiting for a connection. */
    suspend fun onStopRequested(taskId: String) = mutex.withLock {
        val key = accountKey() ?: return@withLock
        val timer = cache.loadTimer(key)?.takeIf { it.taskId == taskId }?.copy(stopping = true) ?: return@withLock
        cache.saveTimer(key, timer)
        showTimer(timer)
        drawWidgets()
    }

    /** Puts the notification back after a reboot, which clears it while the timer keeps running. */
    suspend fun restore() = mutex.withLock {
        accountKey()?.let { cache.loadTimer(it) }?.let { showTimer(it) }
        drawWidgets()
    }

    suspend fun refreshWidgets() = mutex.withLock { drawWidgets() }

    /** Signed out: the widget asks to sign in and no task name is left in the shade. */
    suspend fun clear() = mutex.withLock {
        notifications.cancelRunningTimer()
        drawWidgets()
    }

    private suspend fun showTimer(timer: CachedTimer?) {
        if (timer == null) return notifications.cancelRunningTimer()
        val name = if (hideTaskNames()) WorktimeNotifications.PUBLIC_TITLE_TIMER else timer.text
        notifications.showRunningTimer(timer, name, StopTimerReceiver.pendingIntent(context, timer.taskId))
    }

    private suspend fun drawWidgets() {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, WorktimeWidget::class.java))
        if (ids.isEmpty()) return
        val key = accountKey()
        val plan: CachedPlan? = key?.let { cache.loadPlan(it) }
        val timer = key?.let { cache.loadTimer(it) }
        val model = widgetModel(key != null, plan, timer, LocalDateTime.now())
        manager.updateAppWidget(ids, widgetViews(model, hideTaskNames()))
    }

    private fun widgetViews(model: WidgetModel, hideTaskName: Boolean): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_worktime)
        val (background, textColor) = shiftStyle(model.shiftCode)
        views.setTextViewText(R.id.widget_code, model.shiftLetter)
        views.setInt(R.id.widget_code, "setBackgroundResource", background)
        views.setTextColor(R.id.widget_code, context.getColor(textColor))
        views.setViewVisibility(R.id.widget_code, if (model.shiftCode == null) View.GONE else View.VISIBLE)
        views.setTextOrHide(R.id.widget_title, model.title)
        views.setTextOrHide(R.id.widget_status, model.status)
        views.setTextOrHide(R.id.widget_next, model.next)
        views.setTimer(model.timer, hideTaskName)
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        views.setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(context, REQUEST_OPEN, open, PendingIntent.FLAG_IMMUTABLE)
        )
        return views
    }

    private fun RemoteViews.setTimer(timer: CachedTimer?, hideTaskName: Boolean) {
        val start = timer?.let { parseInstant(it.startTime) }
        setViewVisibility(R.id.widget_timer, if (start == null) View.GONE else View.VISIBLE)
        // A hidden chronometer that keeps counting would wake the launcher every second.
        if (timer == null || start == null) return setChronometer(R.id.widget_elapsed, 0, null, false)
        val base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - start.toEpochMilli())
        setChronometer(R.id.widget_elapsed, base, null, !timer.stopping)
        setTextViewText(
            R.id.widget_task,
            when {
                timer.stopping -> "Stopping…"
                hideTaskName -> context.getString(R.string.widget_timer)
                else -> timer.text
            }
        )
        setViewVisibility(R.id.widget_stop, if (timer.stopping) View.GONE else View.VISIBLE)
        setOnClickPendingIntent(R.id.widget_stop, StopTimerReceiver.pendingIntent(context, timer.taskId))
    }

    private fun RemoteViews.setTextOrHide(id: Int, text: String) {
        setTextViewText(id, text)
        setViewVisibility(id, if (text.isEmpty()) View.GONE else View.VISIBLE)
    }

    private companion object {
        const val REQUEST_OPEN = 3001
    }
}

/**
 * The timer to show after a read. A Stop that is still waiting to be sent stays "Stopping…", because the server
 * doesn't know about it yet; only the worker that sends it knows ([stopSettled]) that it was refused.
 */
internal fun timerAfterRead(
    shown: CachedTimer?,
    task: TaskRecord?,
    canNotify: Boolean,
    stopSettled: Boolean
): CachedTimer? = task?.let {
    val stopping = !stopSettled && shown?.taskId == it.id && shown.stopping
    CachedTimer(it.id, it.text, it.startTime, stopping = stopping, notified = canNotify)
}

private fun shiftStyle(code: String?): Pair<Int, Int> = when (code) {
    "M" -> R.drawable.widget_shift_morning to R.color.shift_on_morning
    "L" -> R.drawable.widget_shift_late to R.color.shift_on_late
    "D" -> R.drawable.widget_shift_day to R.color.shift_on_day
    "N" -> R.drawable.widget_shift_night to R.color.shift_on_night
    else -> R.drawable.widget_shift_off to R.color.shift_on_off
}
