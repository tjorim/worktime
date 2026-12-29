package com.worktime.android.feature.log

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.worktime.android.core.auth.activeSessionId
import com.worktime.android.data.model.TaskRecord
import com.worktime.android.data.repository.MutationResult
import com.worktime.android.data.repository.PlannerRepository
import com.worktime.android.data.repository.TaskDraft
import com.worktime.android.data.repository.failure
import com.worktime.android.domain.day
import com.worktime.android.domain.startInstant
import com.worktime.android.domain.stopInstant
import com.worktime.android.domain.weekStart
import com.worktime.android.ui.components.UiMessage
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val MAX_TASK: Duration = Duration.ofHours(24)

/** What the task form edits: local wall-clock times on [date], as on the web. */
data class TaskForm(
    val taskId: String? = null,
    val text: String = "",
    val labelId: String = "",
    val date: LocalDate,
    val start: LocalTime,
    /** Null only while editing the running timer. */
    val stop: LocalTime?,
    val includesBreak: Boolean = false
) {
    val crossesMidnight: Boolean get() = stop != null && stop < start

    fun startInstant(zone: ZoneId): Instant = date.atTime(start).atZone(zone).toInstant()

    /** A stop earlier than the start is on the following day. */
    fun stopInstant(zone: ZoneId): Instant? =
        stop?.let { date.plusDays(if (crossesMidnight) 1 else 0).atTime(it).atZone(zone).toInstant() }

    fun duration(zone: ZoneId): Duration? = stopInstant(zone)?.let { Duration.between(startInstant(zone), it) }

    /** What is wrong with the times, or null when they can be saved. */
    fun timeProblem(zone: ZoneId, now: Instant): String? {
        val duration = duration(zone)
        return when {
            duration == null && startInstant(zone).isAfter(now) -> "A running timer can't start in the future."
            duration == null -> null
            duration.isZero || duration.isNegative -> "Stop must be later than start."
            duration > MAX_TASK -> "A task can last at most 24 hours."
            else -> null
        }
    }
}

data class TaskEditor(
    val form: TaskForm,
    /** The task as stored, null for a new one. Times left alone are sent back exactly as they were. */
    val original: TaskRecord? = null,
    val isSaving: Boolean = false,
    val error: String? = null
) {
    /**
     * The form shows whole minutes, so times the user left alone are kept and sent with their seconds: a mere
     * rename must neither shift a task into its neighbour nor be refused because it lasted under a minute.
     */
    fun timeProblem(zone: ZoneId, now: Instant): String? {
        val unchanged = original != null && form.hasTimesOf(formOf(original, zone))
        return if (unchanged) null else form.timeProblem(zone, now)
    }
}

data class LogUiState(
    val week: LocalDate,
    val selectedDay: LocalDate,
    /** Tasks per week, keyed by its Monday. */
    val weeks: Map<LocalDate, List<TaskRecord>> = emptyMap(),
    val error: String? = null,
    val isRefreshing: Boolean = false,
    val editor: TaskEditor? = null
) {
    /** Null until the week on screen was read once. */
    val tasks: List<TaskRecord>? get() = weeks[week]
}

@Suppress("TooManyFunctions") // the log screen's single state owner
class LogViewModel(
    private val repository: PlannerRepository,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault
) : ViewModel() {
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<LogUiState> = _state.asStateFlow()

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after every write here, because it may have touched the running or the next planned task. */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    private var opened = false
    private var environment = repository.apiEnvironment
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            repository.sessionState.map { it.activeSessionId }.distinctUntilChanged().collect { reset() }
        }
    }

    private fun currentDay(): LocalDate = now().atZone(zone()).toLocalDate()

    private fun initialState() = currentDay().let { LogUiState(week = it.weekStart(), selectedDay = it) }

    private fun reset() {
        loadJob?.cancel()
        environment = repository.apiEnvironment
        _state.value = initialState()
        if (opened) refresh()
    }

    /** The log came on screen. Nothing is read before that, so it costs app start nothing. */
    fun onOpened() {
        if (opened && _state.value.tasks != null) return
        opened = true
        refresh()
    }

    fun refreshFromUser() {
        _state.update { it.copy(isRefreshing = true) }
        refresh()
    }

    fun refresh() {
        if (!opened || repository.sessionState.value.activeSessionId == null) return
        if (environment != repository.apiEnvironment) return reset()
        load(_state.value.week)
    }

    fun showWeek(week: LocalDate) {
        val today = currentDay()
        _state.update { it.copy(week = week, selectedDay = if (today.weekStart() == week) today else week) }
        // The neighbours came along with the last load, so usually this only fetches the next ones.
        load(week)
    }

    fun selectDay(day: LocalDate) {
        _state.update { it.copy(selectedDay = day) }
    }

    /** Reads [week] with the one before and after it in a single request, so stepping through weeks is instant. */
    private fun load(week: LocalDate) {
        loadJob?.cancel()
        val job =
            viewModelScope.launch {
                val zone = zone()
                val weeks = listOf(week.minusWeeks(1), week, week.plusWeeks(1))
                val from = weeks.first().atStartOfDay(zone).toInstant()
                val until = weeks.last().plusWeeks(1).atStartOfDay(zone).toInstant().minusMillis(1)
                val result = repository.listTasks(from, until)
                _state.update { state ->
                    if (result is MutationResult.Success) {
                        val byWeek = result.value.groupBy { it.day(zone)?.weekStart() }
                        state.copy(
                            weeks = state.weeks + weeks.associateWith { byWeek[it].orEmpty() },
                            error = null
                        )
                    } else {
                        state.copy(error = result.failure())
                    }
                }
            }
        loadJob = job
        job.invokeOnCompletion { if (loadJob === job) _state.update { it.copy(isRefreshing = false) } }
    }

    /** Opens a form for the selected day, starting where that day's last task ended. */
    fun addTask() {
        val state = _state.value
        val zone = zone()
        val nowLocal = now().atZone(zone)
        val lastStop =
            state.tasks.orEmpty()
                .filter { it.day(zone) == state.selectedDay }
                .mapNotNull { it.stopInstant()?.atZone(zone) }
                .maxOrNull()
                ?.takeIf { it.toLocalDate() == state.selectedDay && it.isBefore(nowLocal) }
                ?.toLocalTime()
        val start = (lastStop ?: DEFAULT_START).truncatedTo(ChronoUnit.MINUTES)
        val isToday = state.selectedDay == nowLocal.toLocalDate()
        val nowTime = nowLocal.toLocalTime().truncatedTo(ChronoUnit.MINUTES)
        val stop = if (isToday && nowTime > start) nowTime else start.plusHours(1)
        _state.update { it.copy(editor = TaskEditor(TaskForm(date = state.selectedDay, start = start, stop = stop))) }
    }

    fun editTask(task: TaskRecord) {
        val zone = zone()
        val form = formOf(task, zone) ?: return
        _state.update { it.copy(editor = TaskEditor(form, task)) }
    }

    fun onFormChanged(form: TaskForm) {
        _state.update { it.copy(editor = it.editor?.copy(form = form, error = null)) }
    }

    fun closeEditor() {
        _state.update { it.copy(editor = null) }
    }

    fun saveEditor(labelId: String) {
        val editor = _state.value.editor ?: return
        if (editor.isSaving) return
        val draft = editor.toDraft(labelId)
        _state.update { it.copy(editor = editor.copy(isSaving = true, error = null)) }
        viewModelScope.launch {
            val original = editor.original
            val result =
                if (original == null) repository.createTask(draft) else repository.updateTask(original.id, draft)
            if (result is MutationResult.Success) {
                put(result.value)
                _state.update { it.copy(editor = null) }
                _messages.trySend(UiMessage(if (original == null) "Task added" else "Task updated"))
            } else {
                _state.update { state ->
                    state.copy(editor = state.editor?.copy(isSaving = false, error = result.failure()))
                }
            }
        }
    }

    private fun TaskEditor.toDraft(labelId: String): TaskDraft {
        val zone = zone()
        val stored = original?.let { formOf(it, zone) }
        return TaskDraft(
            text = form.text.trim(),
            labelId = labelId,
            start = original?.startInstant()?.takeIf { form.hasStartOf(stored) } ?: form.startInstant(zone),
            stop = original?.stopInstant()?.takeIf { form.hasTimesOf(stored) } ?: form.stopInstant(zone),
            includesBreak = form.includesBreak
        )
    }

    fun deleteTask(task: TaskRecord) {
        _state.update { it.copy(editor = it.editor?.copy(isSaving = true, error = null)) }
        viewModelScope.launch {
            val result = repository.deleteTask(task.id)
            if (result is MutationResult.Success) {
                _state.update { state ->
                    state.copy(
                        weeks = state.weeks.mapValues { (_, tasks) -> tasks.filterNot { it.id == task.id } },
                        editor = null
                    )
                }
                afterWrite()
                _messages.trySend(UiMessage("Task deleted") { restore(task) })
            } else {
                _state.update { it.copy(editor = it.editor?.copy(isSaving = false, error = result.failure())) }
            }
        }
    }

    /** Deleting is final on the server, so undo logs the same task again. */
    private fun restore(task: TaskRecord) {
        val start = task.startInstant() ?: return
        viewModelScope.launch {
            val draft = TaskDraft(task.text, task.labelId.orEmpty(), start, task.stopInstant(), task.includesBreak)
            val result = repository.createTask(draft)
            if (result is MutationResult.Success) put(result.value)
            result.failure()?.let { _messages.trySend(UiMessage(it)) }
        }
    }

    private fun put(task: TaskRecord) {
        val week = task.day(zone())?.weekStart()
        _state.update { state ->
            state.copy(
                weeks =
                state.weeks.mapValues { (start, tasks) ->
                    val others = tasks.filterNot { it.id == task.id }
                    if (start == week) others + task else others
                }
            )
        }
        afterWrite()
    }

    /** A read that began before the write would undo it on screen, so it is replaced by a new one. */
    private fun afterWrite() {
        _changes.tryEmit(Unit)
        refresh()
    }

    companion object {
        private val DEFAULT_START: LocalTime = LocalTime.of(9, 0)

        fun factory(repository: PlannerRepository): ViewModelProvider.Factory =
            viewModelFactory { initializer { LogViewModel(repository) } }
    }
}

/** The form showing [task], in whole minutes, or null when its start can't be read. */
private fun formOf(task: TaskRecord, zone: ZoneId): TaskForm? {
    val start = task.startInstant()?.atZone(zone) ?: return null
    return TaskForm(
        taskId = task.id,
        text = task.text,
        labelId = task.labelId.orEmpty(),
        date = start.toLocalDate(),
        start = start.toLocalTime().truncatedTo(ChronoUnit.MINUTES),
        stop = task.stopInstant()?.atZone(zone)?.toLocalTime()?.truncatedTo(ChronoUnit.MINUTES),
        includesBreak = task.includesBreak
    )
}

private fun TaskForm.hasStartOf(other: TaskForm?) = other != null && date == other.date && start == other.start

private fun TaskForm.hasTimesOf(other: TaskForm?) = hasStartOf(other) && stop == other?.stop
