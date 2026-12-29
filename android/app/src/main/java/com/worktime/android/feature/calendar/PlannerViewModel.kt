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
import com.worktime.android.data.repository.PlanSettings
import com.worktime.android.data.repository.PlannerRepository
import com.worktime.android.data.repository.failure
import com.worktime.android.data.repository.planWindow
import com.worktime.android.domain.DEFAULT_HOLIDAY_COUNTRY
import com.worktime.android.domain.DaysOff
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.covers
import com.worktime.android.domain.toRestoreRequest
import com.worktime.android.domain.weeklyTarget
import com.worktime.android.ui.components.UiMessage
import java.time.Duration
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

/** The holidays read for [country], per year that succeeded out of those [asked] for, and why any are missing. */
private data class HolidayRead(
    val country: String?,
    val asked: Set<Int>,
    val years: List<Pair<Int, List<PublicHoliday>>>,
    val error: String?
)

data class PlannerUiState(
    val shifts: Map<LocalDate, ShiftDay> = emptyMap(),
    /** Months whose every day was asked for, so a day missing from [shifts] means "no schedule". */
    val loadedMonths: Set<YearMonth> = emptySet(),
    val holidays: Map<LocalDate, String> = emptyMap(),
    /** Whose public holidays [holidays] are, or null until that is known. */
    val holidayCountry: String? = null,
    /** Years whose holidays are known, so "none on this day" can be told from "not read". */
    val holidayYears: Set<Int> = emptySet(),
    /** Why holidays are missing. Apart from [error], since time off can be read and changed without them. */
    val holidayError: String? = null,
    /** Null until the entries were read once. */
    val timeOff: List<TimeOffEntry>? = null,
    /** Whether leave makes a day off. The entries stay when the feature is turned off on the web. */
    val timeOffEnabled: Boolean = true,
    /** Why the latest read failed; whatever was loaded before stays on screen. */
    val error: String? = null,
    val isRefreshing: Boolean = false,
    val editor: TimeOffEditor? = null
) {
    val entries: List<TimeOffEntry> get() = timeOff.orEmpty()

    val daysOff: DaysOff get() = DaysOff(holidays, holidayCountry, if (timeOffEnabled) entries else emptyList())

    fun entriesOn(day: LocalDate): List<TimeOffEntry> = entries.filter { it.covers(day) }

    /** The hours scheduled in the week from [monday], or null while anything they depend on is unknown. */
    fun targetFor(monday: LocalDate): Duration? {
        // Up to the Monday after: a night shift on Sunday counts for that day's holiday.
        val years = setOf(monday.year, monday.plusWeeks(1).year)
        if (timeOff == null || !holidayYears.containsAll(years)) return null
        return weeklyTarget(monday, shifts, holidays, timeOff)
    }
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

    // Whose data the state holds, so it is never saved under an account that signed in since.
    private var owner = repository.owner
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
        owner = repository.owner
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
                    val settings = async { repository.loadPlanSettings() }
                    val holidays = async { readHolidays(window, settings.await()) }
                    val loadedShifts = shifts.await()
                    val loadedTimeOff = timeOff.await()
                    val loadedHolidays = holidays.await()
                    val timeOffEnabled = (settings.await() as? MutationResult.Success)?.value?.timeOffEnabled
                    _state.update { current ->
                        current
                            .withShifts(loadedShifts, window)
                            .withTimeOff(loadedTimeOff.takeIf { version == timeOffVersion })
                            .withHolidays(loadedHolidays)
                            .copy(
                                timeOffEnabled = timeOffEnabled ?: current.timeOffEnabled,
                                error = loadedShifts.failure() ?: loadedTimeOff.failure()
                            )
                    }
                    if (loadedShifts is MutationResult.Success && loadedTimeOff is MutationResult.Success) savePlan()
                    readMissedHolidays(alreadyAsked = loadedHolidays.asked)
                }
            }
        refreshJob = job
        job.invokeOnCompletion { if (refreshJob === job) _state.update { it.copy(isRefreshing = false) } }
    }

    private suspend fun showCachedPlan() {
        val cached = repository.loadCachedPlan() ?: return
        _state.update { current ->
            current.copy(
                holidayYears = cached.holidays.keys.map { LocalDate.parse(it).year }.toSet(),
                shifts = cached.shifts.associateBy { LocalDate.parse(it.date) },
                timeOff = current.timeOff ?: cached.timeOff,
                holidays = cached.holidays.mapKeys { LocalDate.parse(it.key) },
                holidayCountry = cached.holidayCountry,
                timeOffEnabled = cached.timeOffEnabled
            )
        }
    }

    private suspend fun savePlan() {
        val current = _state.value
        val window = planWindow(today())
        repository.saveCachedPlan(
            owner,
            CachedPlan(
                shifts = current.shifts.filterKeys { YearMonth.from(it) in window }.values.toList(),
                timeOff = current.entries,
                holidays = current.holidays.mapKeys { it.key.toString() },
                holidayCountry = current.holidayCountry ?: DEFAULT_HOLIDAY_COUNTRY,
                timeOffEnabled = current.timeOffEnabled
            )
        )
        onPlanSaved()
    }

    /** Loads [month] and its neighbours unless they are there already, so paging finds the next one ready. */
    fun ensureMonth(month: YearMonth) {
        val needed = listOf(month.minusMonths(1), month, month.plusMonths(1))
        val missing = needed.filter { it !in _state.value.loadedMonths && it !in monthsInFlight }
        val years = needed.map { it.year }.distinct() - _state.value.holidayYears
        val nothingToLoad = missing.isEmpty() && (years.isEmpty() || monthsInFlight.isNotEmpty())
        val refreshLoadsIt = refreshJob?.isActive == true && month in planWindow(today())
        if (nothingToLoad || refreshLoadsIt) return
        monthsInFlight = monthsInFlight + needed
        viewModelScope.launch {
            coroutineScope {
                // Without a country there is nothing to read yet; refresh() finds it out and reads these years too.
                val country = _state.value.holidayCountry
                val holidays = country?.let { async { loadHolidays(it, years) } }
                if (missing.isNotEmpty()) {
                    val shifts = repository.loadShifts(missing.first().atDay(1), missing.last().atEndOfMonth())
                    _state.update { it.withShifts(shifts, missing).copy(error = shifts.failure() ?: it.error) }
                }
                val loadedHolidays = holidays?.await()
                // The country can have changed meanwhile, and then these are the wrong ones.
                _state.update { if (it.holidayCountry == country) it.withHolidays(loadedHolidays) else it }
                if (_state.value.holidayCountry != country) readMissedHolidays()
            }
        }.invokeOnCompletion { monthsInFlight = monthsInFlight - needed.toSet() }
    }

    /** Reads the holidays of [window] and of the years browsed to that are missing, for the current office country. */
    private suspend fun readHolidays(window: List<YearMonth>, answer: MutationResult<PlanSettings>): HolidayRead {
        val country = (answer as? MutationResult.Success)?.value?.holidayCountry ?: _state.value.holidayCountry
        if (country == null) return HolidayRead(null, emptySet(), emptyList(), answer.failure())
        val known = _state.value.holidayYears.takeIf { country == _state.value.holidayCountry }.orEmpty()
        val browsed = _state.value.loadedMonths.map { it.year } - known
        val read = loadHolidays(country, (window.map { it.year } + browsed).distinct())
        return read.copy(error = answer.failure() ?: read.error)
    }

    /**
     * Reads the holidays of browsed years that are still missing. A refresh picks its years before a month that loads
     * at the same time is there, so when it finds another country that month's year would stay without holidays.
     */
    private suspend fun readMissedHolidays(alreadyAsked: Set<Int> = emptySet()) {
        val current = _state.value
        val country = current.holidayCountry ?: return
        val missed = current.loadedMonths.map { it.year }.toSet() - current.holidayYears - alreadyAsked
        if (missed.isEmpty()) return
        val read = loadHolidays(country, missed.toList())
        _state.update {
            if (it.holidayCountry == country) it.withHolidays(read.copy(error = read.error ?: it.holidayError)) else it
        }
    }

    private suspend fun loadHolidays(country: String, years: List<Int>): HolidayRead = coroutineScope {
        val results = years.map { year -> async { year to repository.loadHolidays(country, year) } }.awaitAll()
        HolidayRead(
            country = country,
            asked = years.toSet(),
            years = results.mapNotNull { (year, read) -> (read as? MutationResult.Success)?.let { year to it.value } },
            error = results.firstNotNullOfOrNull { it.second.failure() }
        )
    }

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

private fun PlannerUiState.withHolidays(read: HolidayRead?): PlannerUiState {
    if (read == null) return this
    // Another office country: keep nothing of the old one, also when the new holidays could not be read.
    val base =
        if (read.country == holidayCountry) this else copy(holidays = emptyMap(), holidayYears = emptySet())
    return base.copy(
        holidays =
        base.holidays +
            read.years
                .flatMap { it.second }
                .filter { it.isNationwide }
                .associate { LocalDate.parse(it.date) to it.localName },
        holidayCountry = read.country,
        holidayYears = base.holidayYears + read.years.map { it.first },
        holidayError = read.error
    )
}
