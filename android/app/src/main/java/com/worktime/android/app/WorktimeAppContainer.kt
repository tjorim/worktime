package com.worktime.android.app

import android.content.Context
import com.worktime.android.BuildConfig
import com.worktime.android.core.auth.OidcConfig
import com.worktime.android.core.auth.OidcSessionManager
import com.worktime.android.core.config.AppConfig
import com.worktime.android.core.home.HomeSurfaces
import com.worktime.android.core.network.AndroidConnectivityObserver
import com.worktime.android.core.network.CertificatePinnerProvider
import com.worktime.android.core.network.ConnectivityObserver
import com.worktime.android.core.network.DynamicBaseUrlInterceptor
import com.worktime.android.core.storage.ApiBaseUrlOverrideStore
import com.worktime.android.core.storage.BiometricLockPreferencesStore
import com.worktime.android.core.storage.DashboardCacheStore
import com.worktime.android.core.storage.NotificationPreferencesStore
import com.worktime.android.core.sync.SseSyncSignalTransport
import com.worktime.android.core.sync.SyncSignalTransport
import com.worktime.android.data.api.WorktimeApi
import com.worktime.android.data.repository.PlannerRepository
import com.worktime.android.data.repository.WorktimePlannerRepository
import com.worktime.android.data.repository.WorktimeRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class WorktimeAppContainer(
    context: Context,
    val appConfig: AppConfig,
    val oidcConfig: OidcConfig,
    val apiBaseUrlOverrideStore: ApiBaseUrlOverrideStore,
    val sessionManager: OidcSessionManager,
    private val applicationScope: CoroutineScope
) {
    val notificationPreferencesStore = NotificationPreferencesStore(context)
    val biometricLockPreferencesStore = BiometricLockPreferencesStore(context)
    val connectivityObserver: ConnectivityObserver = AndroidConnectivityObserver(context)
    private val dashboardCacheStore = DashboardCacheStore(context)
    private val api =
        WorktimeApi.create(
            baseUrl = appConfig.apiBaseUrl,
            enableNetworkLogging = BuildConfig.DEBUG,
            certificatePinner = CertificatePinnerProvider.fromConfig(appConfig),
            baseUrlOverrideProvider = apiBaseUrlOverrideStore::currentOverrideBlocking
        )
    val dashboardRepository =
        WorktimeRepository(
            api = api,
            sessionController = sessionManager,
            cache = dashboardCacheStore,
            environmentKey = { apiBaseUrlOverrideStore.currentOverrideBlocking() ?: appConfig.apiBaseUrl }
        )

    val plannerRepository: PlannerRepository = WorktimePlannerRepository(api, dashboardRepository, dashboardCacheStore)
    val homeSurfaces =
        HomeSurfaces(
            context = context,
            cache = dashboardCacheStore,
            accountKey = { dashboardRepository.cacheKey },
            hideTaskNames = { biometricLockPreferencesStore.preferences.first().lockEnabled }
        )
    private val _externalChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when something outside the window, such as the widget's Stop button, changed data on the server. */
    val externalChanges: SharedFlow<Unit> = _externalChanges.asSharedFlow()

    fun notifyExternalChange() {
        _externalChanges.tryEmit(Unit)
    }

    /** The shifts or time off on the phone changed, which the widget shows too. */
    fun onPlanSaved() {
        applicationScope.launch { homeSurfaces.refreshWidgets() }
    }

    // Only alive while at least one SyncSignalTransport.subscribe() is active (foregrounded +
    // authenticated, see DashboardViewModel) -- SupervisorJob keeps a failed connect attempt from
    // poisoning the scope for the next one.
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // A dedicated client, not the Retrofit one: the SSE connection is held open indefinitely
    // between the server's 15s keepalive comments (see AGENTS.md "Live updates"), which a normal
    // finite read timeout would tear down as a stall.
    private val sseClient =
        OkHttpClient
            .Builder()
            .certificatePinner(CertificatePinnerProvider.fromConfig(appConfig))
            .addInterceptor(DynamicBaseUrlInterceptor(apiBaseUrlOverrideStore::currentOverrideBlocking))
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    private val normalizedApiBaseUrl =
        if (appConfig.apiBaseUrl.endsWith("/")) appConfig.apiBaseUrl else "${appConfig.apiBaseUrl}/"
    val syncSignalTransport: SyncSignalTransport =
        SseSyncSignalTransport(
            url = "${normalizedApiBaseUrl}api/sync/events",
            client = sseClient,
            tokenProvider = sessionManager::getFreshAccessToken,
            scope = syncScope,
            // The endpoint itself rejecting an ostensibly-fresh token (rather than tokenProvider
            // returning null) means the local session doesn't yet know it's dead -- end it the
            // same way every other 401 from this backend is handled, instead of leaving this
            // transport silently stopped for the rest of the (still "authenticated") session.
            onFatalAuthFailure = sessionManager::logout
        )
}
