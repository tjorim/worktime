package com.worktime.android.data.repository

import com.worktime.android.core.auth.SessionState
import com.worktime.android.data.api.WorktimeApi
import com.worktime.android.data.model.PublicHoliday
import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.TaskMutationRequest
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.model.TaskStopRequest
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.data.model.TimeOffMutationRequest
import com.worktime.android.domain.holidayCountry
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow

/** Everything needed to save a task from the time log. [stop] is null for the running timer only. */
data class TaskDraft(
    val text: String,
    val labelId: String,
    val start: Instant,
    val stop: Instant?,
    val includesBreak: Boolean
)

/** The calendar, time-off and time-log side of the backend, next to the dashboard's own repository. */
@Suppress("TooManyFunctions") // one facade shared by the calendar, time-off and log screens
interface PlannerRepository {
    val sessionState: StateFlow<SessionState>
    val apiEnvironment: String

    suspend fun loadShifts(from: LocalDate, to: LocalDate): MutationResult<List<ShiftDay>>

    /** What the web settings say about days off. */
    suspend fun loadPlanSettings(): MutationResult<PlanSettings>

    suspend fun loadHolidays(country: String, year: Int): MutationResult<List<PublicHoliday>>

    suspend fun listTimeOff(): MutationResult<List<TimeOffEntry>>

    /** Creates the entry, or brings back a deleted one when [TimeOffMutationRequest.entryId] names it. */
    suspend fun createTimeOff(entry: TimeOffMutationRequest): MutationResult<TimeOffEntry>

    suspend fun updateTimeOff(entryId: String, entry: TimeOffMutationRequest): MutationResult<TimeOffEntry>

    suspend fun deleteTimeOff(entryId: String): MutationResult<Unit>

    suspend fun listTasks(from: Instant, to: Instant): MutationResult<List<TaskRecord>>

    suspend fun createTask(draft: TaskDraft): MutationResult<TaskRecord>

    suspend fun updateTask(taskId: String, draft: TaskDraft): MutationResult<TaskRecord>

    suspend fun deleteTask(taskId: String): MutationResult<Unit>

    /**
     * Stops the timer at the moment the user asked for it, which can be earlier than the request goes out.
     * A timer that was already stopped elsewhere keeps its own stop time.
     */
    suspend fun stopTask(taskId: String, at: Instant): MutationResult<TaskRecord>

    suspend fun loadCachedPlan(): CachedPlan? = null

    /** Whose data is being read now: the account and server, or null while signed out. */
    val owner: String? get() = null

    /** Saves [plan] unless [owner], the one it was read for, is no longer the current one. */
    suspend fun saveCachedPlan(owner: String?, plan: CachedPlan) = Unit
}

@Suppress("TooManyFunctions") // implements the single PlannerRepository facade
class WorktimePlannerRepository(
    private val api: WorktimeApi,
    private val requests: WorktimeRepository,
    private val cache: PlanCache? = null
) : PlannerRepository {
    override val sessionState: StateFlow<SessionState> = requests.sessionState
    override val apiEnvironment: String get() = requests.apiEnvironment

    override suspend fun loadShifts(from: LocalDate, to: LocalDate) = requests.withAuthorizedToken { token ->
        api.getShiftCalendar(bearer(token), from.toString(), to.toString()).items
    }

    override suspend fun loadPlanSettings(): MutationResult<PlanSettings> =
        when (val preferences = requests.loadWorkLocationPreferences()) {
            is MutationResult.Success -> MutationResult.Success(
                PlanSettings(holidayCountry(preferences.value.officeCountry), preferences.value.timeOffEnabled)
            )
            is MutationResult.Error -> preferences
            is MutationResult.ValidationError -> preferences
            MutationResult.LoggedOut -> MutationResult.LoggedOut
            MutationResult.Superseded -> MutationResult.Superseded
        }

    override suspend fun loadHolidays(country: String, year: Int) = requests.withAuthorizedToken { token ->
        api.listPublicHolidays(bearer(token), country, year)
    }

    override suspend fun listTimeOff() = requests.withAuthorizedToken { token -> api.listTimeOff(bearer(token)).items }

    override suspend fun createTimeOff(entry: TimeOffMutationRequest) = requests.withAuthorizedToken { token ->
        api.createTimeOff(bearer(token), entry)
    }

    override suspend fun updateTimeOff(entryId: String, entry: TimeOffMutationRequest) =
        requests.withAuthorizedToken { token -> api.updateTimeOff(bearer(token), entryId, entry) }

    override suspend fun deleteTimeOff(entryId: String) = requests.withAuthorizedToken { token ->
        api.deleteTimeOff(bearer(token), entryId)
    }

    override suspend fun listTasks(from: Instant, to: Instant) = requests.withAuthorizedToken { token ->
        api.listTasks(bearer(token), from.toString(), to.toString()).items
    }

    override suspend fun createTask(draft: TaskDraft) = requests.withAuthorizedToken { token ->
        api.createTask(bearer(token), draft.toRequest())
    }

    override suspend fun updateTask(taskId: String, draft: TaskDraft) = requests.withAuthorizedToken { token ->
        api.updateTask(bearer(token), taskId, draft.toRequest())
    }

    override suspend fun deleteTask(taskId: String) = requests.deleteTask(taskId)

    override suspend fun stopTask(taskId: String, at: Instant) = requests.withAuthorizedToken { token ->
        api.stopTask(bearer(token), taskId, TaskStopRequest(at.toString()))
    }

    override suspend fun loadCachedPlan(): CachedPlan? = requests.cacheKey?.let { cache?.loadPlan(it) }

    override val owner: String? get() = requests.cacheKey

    override suspend fun saveCachedPlan(owner: String?, plan: CachedPlan) {
        if (owner != null && owner == requests.cacheKey) cache?.savePlan(owner, plan)
    }

    private fun bearer(token: String) = "Bearer $token"
}

private fun TaskDraft.toRequest() = TaskMutationRequest(
    text = text,
    labelId = labelId,
    startTime = start.toString(),
    stopTime = stop?.toString(),
    includesBreak = includesBreak
)

/** The copy to show for a failed call, or null when it succeeded or its outcome no longer matters. */
fun MutationResult<*>.failure(): String? = when (this) {
    is MutationResult.Error -> message
    is MutationResult.ValidationError -> message
    MutationResult.LoggedOut -> "Session expired. Sign in again."
    is MutationResult.Success, MutationResult.Superseded -> null
}
