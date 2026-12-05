package app.kadans.ui.todos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kadans.api.KadansApi
import app.kadans.api.KadansApiException
import app.kadans.api.model.PomodoroTemplateResponse
import app.kadans.api.model.TodoOccurrenceResponse
import app.kadans.api.model.TodoResponse
import app.kadans.api.model.UpdateTodo
import app.kadans.ui.Missing
import app.kadans.ui.pomodoro.DefaultCycle
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn

data class EditTodoUiState(
    val todo: TodoResponse? = null,
    val title: String = "",
    val description: String = "",
    val notify: Boolean = false,
    val notifyBefore: Int? = 15,
    /** A recurring todo's rule, as the create form would show it (null for a one-time todo). */
    val rule: CreateTodoUiState? = null,
    /** Every part of the stored rule could be shown; false for a rule made through the API with others. */
    val ruleWorded: Boolean = true,
    /** The rule is sent only once the person changed it: otherwise it stays exactly as stored. */
    val ruleChanged: Boolean = false,
    /**
     * The zone the rule's times are in, its own: shown and sent in it, so a computer set to another zone (a trip, a
     * misconfigured clock) moves nothing. A new todo takes the device's.
     */
    val ruleZone: TimeZone = TimeZone.currentSystemDefault(),
    /** Worked on in focus sessions: it has a cycle, which [cycleId] names (null: the default one, made at "Save"). */
    val focus: Boolean = false,
    val cycleId: String? = null,
    /** The person's cycles, newest first; empty when they have none or the list did not load. */
    val cycles: List<PomodoroTemplateResponse> = emptyList(),
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val errorCode: String? = null,
) {
    val canSave: Boolean get() = todo != null && title.isNotBlank() && !isSaving && (!ruleChanged || rule?.ruleValid == true)

    /** The cycle the form shows as chosen: the todo's own, else the first one the person has. */
    val shownCycleId: String? get() = cycleId ?: cycles.firstOrNull()?.id

    /** What "Save" asks for when pressed too soon: the title, and a changed rule's date and end. */
    fun missing(now: Instant): List<Missing> =
        listOfNotNull(Missing.Title.takeIf { title.isBlank() }) +
            (rule?.takeIf { ruleChanged }?.let { CreateTodoViewModel.ruleMissing(it, ruleZone, now) } ?: emptyList())
}

class EditTodoViewModel(private val api: KadansApi, private val todoId: String) : ViewModel() {
    private val _state = MutableStateFlow(EditTodoUiState())
    val state: StateFlow<EditTodoUiState> = _state.asStateFlow()

    private val _saved = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val saved: SharedFlow<Unit> = _saved.asSharedFlow()

    init {
        viewModelScope.launch {
            try {
                val todo = api.todos.get(todoId)
                val stored = todo.recurrenceRule?.takeUnless { it.isOneTime }
                val zone = stored?.let(RuleDraft::zoneOf) ?: TimeZone.currentSystemDefault()
                val draft = stored?.let {
                    val now = Clock.System.now()
                    RuleDraft.of(it, firstOn(api.todos.occurrences(todoId, pageSize = 20), now, zone))
                }
                // The cycles to choose from; without them the todo's own cycle stays as it is.
                val cycles = try {
                    api.pomodoro.templates()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                _state.value = EditTodoUiState(
                    todo = todo,
                    focus = todo.pomodoroTemplateId != null,
                    cycleId = todo.pomodoroTemplateId,
                    cycles = cycles,
                    title = todo.title,
                    description = todo.description,
                    notify = todo.notificationEnabled,
                    notifyBefore = todo.notifyBeforeInMinutes,
                    rule = draft?.state,
                    ruleWorded = draft?.worded ?: true,
                    ruleZone = zone,
                    isLoading = false,
                )
            } catch (e: KadansApiException) {
                _state.value = EditTodoUiState(isLoading = false, error = e.message, errorCode = e.errorCode)
            } catch (e: Exception) {
                _state.value = EditTodoUiState(isLoading = false, errorCode = "network")
            }
        }
    }

    fun update(transform: (EditTodoUiState) -> EditTodoUiState) {
        _state.value = transform(_state.value)
    }

    /** A change to the rule: from now on it is sent with the rest. */
    fun updateRule(transform: (CreateTodoUiState) -> CreateTodoUiState) {
        val current = _state.value
        val rule = current.rule ?: return
        _state.value = current.copy(rule = transform(rule), ruleChanged = true, error = null, errorCode = null)
    }

    fun save() {
        val current = _state.value
        if (current.todo == null) return
        val now = Clock.System.now()
        val rule = current.rule?.takeIf { current.ruleChanged }
        if (rule != null && !CreateTodoViewModel.ruleReady(rule, current.ruleZone, now)) return
        _state.value = current.copy(isSaving = true, error = null, errorCode = null)
        viewModelScope.launch {
            try {
                // Turned off, the todo loses its cycle; turned on without one picked, it takes the default.
                val cycle = if (!current.focus) null else current.shownCycleId ?: DefaultCycle.of(api, current.cycles).also { made ->
                    _state.value = _state.value.copy(cycles = _state.value.cycles.ifEmpty { listOf(made) })
                }.id
                api.todos.update(
                    todoId,
                    UpdateTodo(
                        title = current.title.trim(),
                        description = current.description.trim(),
                        notificationEnabled = current.notify,
                        pomodoroTemplateId = cycle,
                        // A changed rule replaces the stored one from its first moment; the server keeps every occurrence
                        // someone moved, completed or annotated, and regenerates the rest.
                        recurrenceRule = rule?.let { CreateTodoViewModel.buildRecurring(it, current.ruleZone, now).recurrenceRule },
                        notifyBeforeInMinutes = current.notifyBefore,
                    ),
                )
                // Clear the flag before leaving: even a reused ViewModel must never keep the button stuck.
                _state.value = _state.value.copy(isSaving = false)
                _saved.emit(Unit)
            } catch (e: KadansApiException) {
                val details = e.problem?.errors?.mapNotNull { it.message }?.joinToString("\n")
                _state.value = _state.value.copy(
                    isSaving = false,
                    error = details?.ifBlank { null } ?: e.message,
                    errorCode = if (details.isNullOrBlank()) e.errorCode else null,
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(isSaving = false, errorCode = "network")
            }
        }
    }

    internal companion object {
        /**
         * The day an edited rule starts from: that of the next occurrence nobody moved (pending, still ahead), else today.
         * A moved one keeps its own time, which says nothing of the rule's.
         */
        fun firstOn(pending: List<TodoOccurrenceResponse>, now: Instant, timeZone: TimeZone): LocalDate =
            pending.filter { !it.isRescheduled && it.originalScheduledAt > now }
                .minOfOrNull { it.originalScheduledAt }
                ?.toLocalDateTime(timeZone)?.date
                ?: Clock.System.todayIn(timeZone)
    }
}
