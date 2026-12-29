package com.worktime.android.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.worktime.android.core.auth.activeSessionId
import com.worktime.android.data.model.PublicHoliday
import com.worktime.android.data.model.ShiftDay
import com.worktime.android.data.model.TimeOffEntry
import com.worktime.android.data.repository.CachedPlan
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.PlannerRepository
import com.worktime.android.data.repository.failure
import com.worktime.android.data.repository.planWindow
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.covers
import com.worktime.android.domain.toRestoreRequest
import com.worktime.android.ui.components.UiMessage
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** An open time-off form. It lives here so it survives rotation and stays open when saving fails. */
data class TimeOffEditor(val draft: TimeOffDraft, val isSaving: Boolean = false, val error: String? = null)

data class PlannerUiState(
    val shifts: Map<LocalDate, ShiftDay> = emptyMap(),
    /** Months whose every day was asked for, so a day missing from [shifts] means "no schedule". */
    val loadedMonths: Set<YearMonth> = emptySet(),
    val holidays: Map<LocalDate, String> = emptyMap(),
    /** Null until the entries were read once. */
    val timeOff: List<TimeOffEntry>? = null,
    /** Why the latest read failed; whatever was loaded before stays on screen. */
    val error: String? = null,
    val isRefreshing: Boolean = false,
    val editor: TimeOffEditor? = null
) {
    val entries: List<TimeOffEntry> get() = timeOff.orEmpty()

    fun entriesOn(day: LocalDate): List<TimeOffEntry> = entries.filter { it.covers(day) }
}

@Suppress("TooManyFunctions") // one owner for the calendar and the time-off list, which show the same entries
class PlannerViewModel(
    private val repository: PlannerRepository,
    private val today: () -> LocalDate = LocalDate::now,
    private val onPlanSaved: () -> Unit = {}
) : ViewModel() {
    private val _state = MutableStateFlow(PlannerUiState())
    val state: StateFlow<PlannerUiState> = _state.asStateFlow()

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    private var environment = repository.apiEnvironment
    private var refreshJob: Job? = null
    private var monthsInFlight = emptySet<YearMonth>()

    // Raised by every write, so a list read that began before it can't bring the old entries back.
    private var timeOffVersion = 0

    init {
        viewModelScope.launch {
            repository.sessionState.map { it.activeSessionId }.distinctUntilChanged().collect { sessionId ->
                reset()
                if (sessionId != null) refresh()
            }
        }
    }

    private fun reset() {
        refreshJob?.cancel()
        monthsInFlight = emptySet()
        environment = repository.apiEnvironment
        _state.value = PlannerUiState()
    }

    fun refreshFromUser() {
        _state.update { it.copy(isRefreshing = true) }
        refresh()
    }

    /** Reloads the months around today plus all time off; other months are dropped if the roster changed. */
    fun refresh() {
        if (repository.sessionState.value.activeSessionId == null) return
        if (environment != repository.apiEnvironment) reset()
        refreshJob?.cancel()
        val job =
            viewModelScope.launch {
                if (_state.value.shifts.isEmpty()) showCachedPlan()
                val window = planWindow(today())
                val version = timeOffVersion
                coroutineScope {
                    val shifts = async { repository.loadShifts(window.first().atDay(1), window.last().atEndOfMonth()) }
                    val timeOff = async { repository.listTimeOff() }
                    val holidays = window.map { it.year }.distinct().map { async { repository.loadHolidays(it) } }
                    val loadedShifts = shifts.await()
                    val loadedTimeOff = timeOff.await()
                    val loadedHolidays = holidays.awaitAll()
                    _state.update { current ->
                        current
                            .withShifts(loadedShifts, window)
                            .withTimeOff(loadedTimeOff.takeIf { version == timeOffVersion })
                            .withHolidays(loadedHolidays)
                            .copy(error = loadedShifts.failure() ?: loadedTimeOff.failure())
                    }
                    if (loadedShifts is MutationResult.Success && loadedTimeOff is MutationResult.Success) savePlan()
                }
            }
        refreshJob = job
        job.invokeOnCompletion { if (refreshJob === job) _state.update { it.copy(isRefreshing = false) } }
    }

    private suspend fun showCachedPlan() {
        val cached = repository.loadCachedPlan() ?: return
        _state.update { current ->
            current.copy(
                shifts = cached.shifts.associateBy { LocalDate.parse(it.date) },
                timeOff = current.timeOff ?: cached.timeOff,
                holidays = cached.holidays.mapKeys { LocalDate.parse(it.key) }
            )
        }
    }

    private suspend fun savePlan() {
        val current = _state.value
        val window = planWindow(today())
        repository.saveCachedPlan(
            CachedPlan(
                shifts = current.shifts.filterKeys { YearMonth.from(it) in window }.values.toList(),
                timeOff = current.entries,
                holidays = current.holidays.mapKeys { it.key.toString() }
            )
        )
        onPlanSaved()
    }

    /** Loads [month] and its neighbours unless they are there already, so paging finds the next one ready. */
    fun ensureMonth(month: YearMonth) {
        val needed = listOf(month.minusMonths(1), month, month.plusMonths(1))
        val missing = needed.filter { it !in _state.value.loadedMonths && it !in monthsInFlight }
        if (missing.isEmpty() || refreshJob?.isActive == true && month in planWindow(today())) return
        monthsInFlight = monthsInFlight + missing
        viewModelScope.launch {
            coroutineScope {
                val years = missing.map { it.year }.distinct().filter { year -> !hasHolidays(year) }
                val holidays = years.map { async { repository.loadHolidays(it) } }
                val shifts = repository.loadShifts(missing.first().atDay(1), missing.last().atEndOfMonth())
                val loadedHolidays = holidays.awaitAll()
                _state.update { current ->
                    current
                        .withShifts(shifts, missing)
                        .withHolidays(loadedHolidays)
                        .copy(error = shifts.failure() ?: current.error)
                }
            }
        }.invokeOnCompletion { monthsInFlight = monthsInFlight - missing.toSet() }
    }

    private fun hasHolidays(year: Int) = _state.value.holidays.keys.any { it.year == year }

    fun edit(draft: TimeOffDraft) {
        _state.update { it.copy(editor = TimeOffEditor(draft)) }
    }

    fun onDraftChanged(draft: TimeOffDraft) {
        _state.update { it.copy(editor = it.editor?.copy(draft = draft, error = null)) }
    }

    fun closeEditor() {
        _state.update { it.copy(editor = null) }
    }

    fun saveEditor() {
        val editor = _state.value.editor ?: return
        if (editor.isSaving || editor.draft.endsBeforeStart) return
        _state.update { it.copy(editor = editor.copy(isSaving = true, error = null)) }
        val entryId = editor.draft.entryId
        viewModelScope.launch {
            val request = editor.draft.toRequest()
            val result =
                if (entryId == null) repository.createTimeOff(request) else repository.updateTimeOff(entryId, request)
            if (result is MutationResult.Success) {
                applyEntry(result.value)
                _state.update { it.copy(editor = null) }
                _messages.trySend(UiMessage(if (entryId == null) "Time off added" else "Time off updated"))
            } else {
                _state.update { state ->
                    state.copy(editor = state.editor?.copy(isSaving = false, error = result.failure()))
                }
            }
        }
    }

    fun delete(entry: TimeOffEntry) {
        _state.update { it.copy(editor = it.editor?.copy(isSaving = true, error = null)) }
        viewModelScope.launch {
            val result = repository.deleteTimeOff(entry.entryId)
            if (result is MutationResult.Success) {
                timeOffVersion++
                _state.update { state ->
                    state.copy(timeOff = state.timeOff?.filterNot { it.entryId == entry.entryId }, editor = null)
                }
                savePlan()
                _messages.trySend(UiMessage("Time off deleted") { restore(entry) })
            } else {
                val failure = result.failure()
                val editorOpen = _state.value.editor != null
                _state.update { it.copy(editor = it.editor?.copy(isSaving = false, error = failure)) }
                if (!editorOpen && failure != null) _messages.trySend(UiMessage(failure))
            }
        }
    }

    private fun restore(entry: TimeOffEntry) {
        viewModelScope.launch {
            val result = repository.createTimeOff(entry.toRestoreRequest())
            if (result is MutationResult.Success) applyEntry(result.value)
            result.failure()?.let { _messages.trySend(UiMessage(it)) }
        }
    }

    private suspend fun applyEntry(entry: TimeOffEntry) {
        timeOffVersion++
        _state.update { state ->
            state.copy(timeOff = state.entries.filterNot { it.entryId == entry.entryId } + entry)
        }
        savePlan()
    }

    companion object {
        fun factory(repository: PlannerRepository, onPlanSaved: () -> Unit): ViewModelProvider.Factory =
            viewModelFactory { initializer { PlannerViewModel(repository, onPlanSaved = onPlanSaved) } }
    }
}

private fun PlannerUiState.withShifts(result: MutationResult<List<ShiftDay>>, months: List<YearMonth>): PlannerUiState {
    if (result !is MutationResult.Success) return this
    val loaded = result.value.associateBy { LocalDate.parse(it.date) }
    // A different answer for a day already shown means the schedule or team changed: keep nothing of the old one.
    val rosterChanged =
        shifts.any { (day, shift) -> YearMonth.from(day) in months && loaded[day]?.shiftCode != shift.shiftCode }
    return if (rosterChanged) {
        copy(shifts = loaded, loadedMonths = months.toSet())
    } else {
        copy(shifts = shifts + loaded, loadedMonths = loadedMonths + months)
    }
}

private fun PlannerUiState.withTimeOff(result: MutationResult<List<TimeOffEntry>>?): PlannerUiState =
    if (result is MutationResult.Success) copy(timeOff = result.value) else this

private fun PlannerUiState.withHolidays(results: List<MutationResult<List<PublicHoliday>>>): PlannerUiState {
    val loaded =
        results
            .filterIsInstance<MutationResult.Success<List<PublicHoliday>>>()
            .flatMap { it.value }
            .filter { it.isNationwide }
            .associate { LocalDate.parse(it.date) to it.localName }
    return copy(holidays = holidays + loaded)
}
