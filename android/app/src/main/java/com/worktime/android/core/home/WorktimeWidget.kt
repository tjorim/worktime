package com.worktime.android.core.home

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.worktime.android.app.WorktimeAndroidApplication
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

private const val REFRESH_HOURS = 3L

class WorktimeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Here rather than in onEnabled, so a widget restored from a backup gets its updates as well.
        val request =
            PeriodicWorkRequestBuilder<HomeRefreshWorker>(REFRESH_HOURS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(HomeRefreshWorker.WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        launchWithSurfaces(context) { refreshWidgets() }
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(HomeRefreshWorker.WORK_NAME)
    }
}

/** Keeps the process alive for the short time [block] needs after the broadcast itself has returned. */
internal fun BroadcastReceiver.launchWithSurfaces(context: Context, block: suspend HomeSurfaces.() -> Unit) {
    val application = context.applicationContext as? WorktimeAndroidApplication ?: return
    val pending = goAsync()
    application.applicationScope.launch {
        try {
            application.container.homeSurfaces.block()
        } finally {
            pending?.finish()
        }
    }
}
