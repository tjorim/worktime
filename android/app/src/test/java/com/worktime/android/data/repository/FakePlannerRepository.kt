package com.worktime.android.data.repository

import com.worktime.android.core.auth.SessionState
import com.worktime.android.data.model.PublicHoliday
import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.ShiftSummary
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.data.model.TimeOffMutationRequest
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** An in-memory backend. Set [failure] to make every call fail, or a gate to hold one back. */
internal class FakePlannerRepository : PlannerRepository {
    override val sessionState = MutableStateFlow<SessionState>(SessionState.Authenticated(true, 1, "account-a"))
    override var apiEnvironment = "production"

    var shiftCode: (LocalDate) -> String = { "M" }
    var holidays = listOf<PublicHoliday>()
    var holidayCountry = "NL"
    var timeOffEnabled = true
    val holidayReads = mutableListOf<Pair<String, Int>>()
    var timeOff = listOf<TimeOffEntry>()
    var tasks = listOf<TaskRecord>()
    var cachedPlan: CachedPlan? = null
    var failure: MutationResult<Nothing>? = null
    var holidayFailure: MutationResult<Nothing>? = null
    var duringLoadCachedPlan: () -> Unit = {}
    var shiftsGate: CompletableDeferred<Unit>? = null
    var timeOffGate: CompletableDeferred<Unit>? = null
    var tasksGate: CompletableDeferred<Unit>? = null

    val shiftRequests = mutableListOf<Pair<LocalDate, LocalDate>>()
    val savedDrafts = mutableListOf<TaskDraft>()
    val timeOffRequests = mutableListOf<TimeOffMutationRequest>()
    val stops = mutableListOf<Pair<String, Instant>>()
    var taskReads = 0
    private var nextId = 1

    private fun <T> answer(value: () -> T): MutationResult<T> = failure ?: MutationResult.Success(value())

    override suspend fun loadShifts(from: LocalDate, to: LocalDate): MutationResult<List<ShiftDay>> {
        shiftRequests += from to to
        shiftsGate?.await()
        return answer {
            generateSequence(from) {
                it.plusDays(1)
            }.takeWhile { it <= to }.map { shiftDay(it, shiftCode(it)) }.toList()
        }
    }

    override suspend fun loadPlanSettings() = answer { PlanSettings(holidayCountry, timeOffEnabled) }

    override suspend fun loadHolidays(country: String, year: Int): MutationResult<List<PublicHoliday>> {
        holidayReads += country to year
        return holidayFailure ?: answer { holidays.filter { YearMonth.from(LocalDate.parse(it.date)).year == year } }
    }

    override suspend fun listTimeOff(): MutationResult<List<TimeOffEntry>> {
        val read = timeOff
        timeOffGate?.await()
        return answer { read }
    }

    override suspend fun createTimeOff(entry: TimeOffMutationRequest) = answer {
        timeOffRequests += entry
        entry.toEntry(entry.entryId ?: "new-${nextId++}").also { timeOff = timeOff + it }
    }

    override suspend fun updateTimeOff(entryId: String, entry: TimeOffMutationRequest) = answer {
        timeOffRequests += entry
        entry.toEntry(entryId).also { saved -> timeOff = timeOff.filterNot { it.entryId == entryId } + saved }
    }

    override suspend fun deleteTimeOff(entryId: String) =
        answer { timeOff = timeOff.filterNot { it.entryId == entryId } }

    override suspend fun listTasks(from: Instant, to: Instant): MutationResult<List<TaskRecord>> {
        taskReads++
        val read = tasks
        tasksGate?.await()
        return answer { read }
    }

    override suspend fun createTask(draft: TaskDraft) = answer {
        savedDrafts += draft
        draft.toTask("new-${nextId++}").also { tasks = tasks + it }
    }

    override suspend fun updateTask(taskId: String, draft: TaskDraft) = answer {
        savedDrafts += draft
        draft.toTask(taskId).also { saved -> tasks = tasks.filterNot { it.id == taskId } + saved }
    }

    override suspend fun deleteTask(taskId: String) = answer { tasks = tasks.filterNot { it.id == taskId } }

    override suspend fun stopTask(taskId: String, at: Instant): MutationResult<TaskRecord> {
        stops += taskId to at
        return answer { task(taskId, "2026-05-26T08:00:00Z", at.toString()) }
    }

    override suspend fun loadCachedPlan(): CachedPlan? {
        duringLoadCachedPlan()
        return cachedPlan
    }

    override val owner: String?
        get() = (sessionState.value as? SessionState.Authenticated)?.accountKey

    override suspend fun saveCachedPlan(owner: String?, plan: CachedPlan) {
        if (owner != null && owner == this.owner) cachedPlan = plan
    }
}

private fun TimeOffMutationRequest.toEntry(id: String) =
    TimeOffEntry(id, entryKind, date, startDate, endDate, weekday, entryType, entryFlag, note.ifEmpty { null })

private fun TaskDraft.toTask(id: String) =
    task(id, start.toString(), stop?.toString()).copy(text = text, labelId = labelId, includesBreak = includesBreak)

internal fun task(id: String, start: String, stop: String?, label: String? = "label-1") = TaskRecord(
    id = id,
    labelId = label,
    text = "Task $id",
    startTime = start,
    stopTime = stop,
    includesBreak = false,
    createdAt = start
)

internal fun shiftDay(date: LocalDate, code: String): ShiftDay {
    val shift =
        when (code) {
            "M" -> ShiftSummary("M", "M", "Morning", 7.0, 15.0, true)
            "N" -> ShiftSummary("N", "N", "Night", 23.0, 7.0, true)
            else -> ShiftSummary("O", "O", "Off", isWorking = false)
        }
    return ShiftDay(date.toString(), code, shift)
}

internal fun vacation(id: String, first: String, last: String = first, flag: String = "full_day") = TimeOffEntry(
    entryId = id,
    entryKind = "range",
    startDate = first,
    endDate = last,
    entryType = "vacation",
    entryFlag = flag
)

internal fun weekly(id: String, weekday: Int, flag: String = "full_day") =
    TimeOffEntry(id, "weekly", weekday = weekday, entryType = "vacation", entryFlag = flag)
