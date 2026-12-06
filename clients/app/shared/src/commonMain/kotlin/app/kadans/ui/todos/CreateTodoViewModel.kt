package app.kadans.ui.todos

import app.kadans.share.TodoDraft
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kadans.api.KadansApi
import app.kadans.api.KadansApiException
import app.kadans.api.model.ApiDayOfWeek
import app.kadans.api.model.CreateOneTimeTodo
import app.kadans.api.model.CreateRecurrenceRule
import app.kadans.api.model.CreateRecurringTodo
import app.kadans.api.model.Frequency
import app.kadans.api.model.PomodoroTemplateResponse
import app.kadans.i18n.StringsCatalog
import app.kadans.ui.Missing
import app.kadans.ui.mondayFirstDays
import app.kadans.ui.pomodoro.DefaultCycle
import app.kadans.ui.toApi
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TodoMode { OneTime, Recurring }

internal val END_OF_DAY = LocalTime(23, 59)

/** Each month's days in its shortest year: February has a 29th one year in four. */
private val SHORTEST_MONTH_LENGTHS = listOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

/** How a recurring todo ends — clients often know the last date, not the count (a treatment course). */
enum class EndMode { Never, AfterCount, OnDate }

data class CreateTodoUiState(
    val title: String = "",
    val description: String = "",
    val notify: Boolean = true,
    /** Minutes before the start the reminder comes ([ReminderLeads]). */
    val notifyBefore: Int = ReminderLeads.DEFAULT,
    val mode: TodoMode = TodoMode.OneTime,
    val date: LocalDate? = null,
    val time: LocalTime = LocalTime(9, 0),
    val frequency: Frequency = Frequency.Daily,
    val interval: Int = 1,
    val count: Int? = null,
    val endMode: EndMode = EndMode.Never,
    val untilDate: LocalDate? = null,
    /** Last moment on [untilDate]; null = the end of that day (what daily-and-slower rules want). */
    val untilTime: LocalTime? = null,
    /** Extra wall-clock times for "N times a day" (daily to yearly); empty = the single [time]. */
    val times: List<LocalTime> = emptyList(),
    /** Weekly only: the days picked ("Monday to Friday"). None picked = the first date's own day, a plain weekly rule. */
    val byDays: Set<ApiDayOfWeek> = emptySet(),
    /** Monthly and yearly: the day picked by its date or by its day of the week. */
    val dayRule: DayRule = DayRule.ByDate,
    /** By date: 1–31, -1 the last day. None picked = the date's own day. */
    val monthDays: Set<Int> = emptySet(),
    /** By day of the week: "the second" and "Tuesday". Null = as the date picked falls (9 October 2026: the second Friday). */
    val ordinal: Ordinal? = null,
    val dayKind: DayKind? = null,
    /** Yearly: 1–12. None picked = the date's own month. */
    val months: Set<Int> = emptySet(),
    /** Worked on in focus sessions: the todo is made with a cycle, and its reminder offers "Start focus". */
    val focus: Boolean = false,
    /** The cycle picked; null = the first of [cycles], or with none the classic one, made at "Create" ([DefaultCycle]). */
    val cycleId: String? = null,
    /** The person's cycles, newest first (as the server lists them); empty until loaded, or for someone with none. */
    val cycles: List<PomodoroTemplateResponse> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    val errorCode: String? = null,
) {
    /** The cycle the form shows as chosen: the one picked, else the first one the person has. */
    val shownCycleId: String? get() = cycleId ?: cycles.firstOrNull()?.id
    val timesShareMinute: Boolean get() = times.map { it.minute }.distinct().size <= 1

    /** The days a weekly rule repeats on, as the day picker shows them: the ones picked, else the first date's. */
    val weekDays: Set<ApiDayOfWeek> get() = byDays.ifEmpty { setOfNotNull(date?.dayOfWeek?.toApi()) }

    /** What the pickers show, the date picked filling in what was not chosen: the rule then falls on that date. */
    val effectiveMonthDays: Set<Int> get() = monthDays.ifEmpty { setOfNotNull(date?.day) }
    val effectiveOrdinal: Ordinal get() = ordinal ?: date?.let(Ordinal::of) ?: Ordinal.First
    val effectiveKind: DayKind get() = dayKind ?: date?.let { DayKind.of(it.dayOfWeek.toApi()) } ?: DayKind.Monday
    val effectiveMonths: Set<Int> get() = months.ifEmpty { setOfNotNull(date?.month?.number) }

    /** Whether the rule can fall on [day], its time aside. */
    fun fallsOn(day: LocalDate): Boolean = when (frequency) {
        Frequency.Weekly -> day.dayOfWeek.toApi() in weekDays
        Frequency.Monthly -> onPickedDay(day)
        Frequency.Yearly -> day.month.number in effectiveMonths && onPickedDay(day)
        Frequency.Minutely, Frequency.Hourly, Frequency.Daily -> true
    }

    private fun onPickedDay(day: LocalDate): Boolean = when (dayRule) {
        DayRule.ByDate -> isMonthDay(day, effectiveMonthDays)
        DayRule.ByWeekday -> isNthOfMonth(day, effectiveOrdinal, effectiveKind)
    }

    /**
     * The day of the first occurrence: the first day from [date] on that the rule falls on ("Monday to Friday" picked on a
     * Saturday starts on Monday, "the last weekday" on the month's last one). RFC 5545 wants the start to be an
     * occurrence, and COUNT counts from it. Null when the rule falls on no day within the ten years a rule may run.
     */
    val firstDate: LocalDate? by lazy {
        val picked = date ?: return@lazy null
        if (mode == TodoMode.OneTime) return@lazy picked
        generateSequence(picked) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= RuleLimits.latestEnd(picked) }
            .firstOrNull(::fallsOn)
    }

    /** The days in the shortest month the rule visits: 28 (February) unless a yearly rule keeps to longer ones. */
    private val shortestMonth: Int
        get() = if (frequency == Frequency.Yearly) effectiveMonths.minOf { SHORTEST_MONTH_LENGTHS[it - 1] } else 28

    /**
     * By date, the smallest day picked that some month the rule visits lacks (the 30th in February, the 31st in April):
     * there it falls on the month's last day ([LateMonthDays]); said under the days. Null when every month has them all.
     */
    val missingMonthDay: Int?
        get() = if (frequency != Frequency.Monthly && frequency != Frequency.Yearly || dayRule != DayRule.ByDate) null
        else effectiveMonthDays.filter { it > shortestMonth }.minOrNull()

    /** By date, the days as the rule sends them: with set positions when a 29th or 30th must move to a last day. */
    internal val monthDayParts: LateMonthDays.Parts get() = LateMonthDays.parts(effectiveMonthDays, shortestMonth)

    /** The day picked takes set positions, which a yearly rule counts across the whole year. */
    internal val bySetPositions: Boolean
        get() = dayRule == DayRule.ByWeekday || monthDayParts.bySetPos != null

    /** A date was picked, but the rule never falls ("the 30th of February"): said under the rule, and not sent. */
    val neverFalls: Boolean get() = mode == TodoMode.Recurring && date != null && firstDate == null

    /**
     * "The second Sunday" (or "the 30th") in several months is each month's, which RFC 5545 can only say as a monthly
     * rule limited to those months (see [CreateTodoViewModel.dayParts]): every year, not every two.
     */
    val severalMonthsNeedEveryYear: Boolean
        get() = frequency == Frequency.Yearly && bySetPositions && effectiveMonths.size > 1 && interval > 1

    /** More repeats than the server accepts: shown under the field, and the form cannot be sent. */
    val countTooHigh: Boolean get() = endMode == EndMode.AfterCount && (count ?: 0) > RuleLimits.MAX_COUNT

    val endValid: Boolean
        get() = when (endMode) {
            EndMode.Never -> true
            EndMode.AfterCount -> (count ?: 0) in 1..RuleLimits.MAX_COUNT
            // The end is a moment, not a day: "every 2 hours until Friday 18:00". It cannot precede the first
            // time, nor come more than ten years after it (the server's limit; the date picker enforces it too).
            EndMode.OnDate -> untilDate != null && firstDate.let { first ->
                first == null ||
                    LocalDateTime(untilDate, untilClock) >= LocalDateTime(first, times.minOrNull() ?: time) &&
                    untilDate <= RuleLimits.latestEnd(first)
            }
        }

    /**
     * What the rule's end lacks, said under its field once the form's button was pressed: no count, no last day, or a
     * last day out of reach. A count above the limit says so by itself ([countTooHigh]).
     */
    val endMissing: Missing?
        get() = if (mode != TodoMode.Recurring) null else when (endMode) {
            EndMode.Never -> null
            EndMode.AfterCount -> if ((count ?: 0) < 1) Missing.Count else null
            EndMode.OnDate -> when {
                untilDate == null -> Missing.LastDay
                !endValid -> Missing.LastDayOutside
                else -> null
            }
        }

    /** The wall-clock time the rule ends at on [untilDate]. */
    val untilClock: LocalTime get() = untilTime ?: END_OF_DAY

    /** The date, time and rule can be sent, whatever the title (the edit screen has its own): see also ruleReady. */
    val ruleValid: Boolean
        get() = date != null && interval >= CreateTodoViewModel.minInterval(frequency) && timesShareMinute &&
            (mode == TodoMode.OneTime || (endValid && !neverFalls && !severalMonthsNeedEveryYear))

    val canSubmit: Boolean get() = title.isNotBlank() && ruleValid && !isLoading
}

/**
 * [draft]: a title and a description to start from (a text another app shared); the person changes them as any other.
 * The form opens on a date and a time already ([startOn] of [day], the day picked in the calendar, at [now] in
 * [zone]): a title is all it needs.
 */
class CreateTodoViewModel(
    private val api: KadansApi,
    draft: TodoDraft? = null,
    now: Instant = Clock.System.now(),
    /** Where the form's wall-clock times are: its start, and what "Create" checks and sends. One zone throughout. */
    private val zone: TimeZone = TimeZone.currentSystemDefault(),
    day: LocalDate? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(
        startOn(day, now, zone).let { start ->
            CreateTodoUiState(title = draft?.title.orEmpty(), description = draft?.description.orEmpty(), date = start.date, time = start.time)
        },
    )
    val state: StateFlow<CreateTodoUiState> = _state.asStateFlow()

    private val _created = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val created: SharedFlow<String> = _created.asSharedFlow()

    init {
        // The cycles to choose from, should the person turn on focus sessions; without them the classic one is offered.
        viewModelScope.launch {
            try {
                val cycles = api.pomodoro.templates()
                _state.update { it.copy(cycles = cycles) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline: the form still works, and "Create" asks for the cycle again (DefaultCycle).
            }
        }
    }

    fun update(transform: (CreateTodoUiState) -> CreateTodoUiState) =
        _state.update { transform(it).copy(error = null, errorCode = null) }

    fun submit() {
        val current = _state.value
        if (!current.canSubmit || !ruleReady(current, zone, Clock.System.now())) return

        _state.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val timeZone = zone
                // A cycle made here is kept in the form: a second press after a failed save does not make another.
                val cycle = if (!current.focus) null else current.shownCycleId ?: DefaultCycle.of(api, current.cycles).also { made ->
                    _state.update { it.copy(cycles = it.cycles.ifEmpty { listOf(made) }) }
                }.id
                val todo = when (current.mode) {
                    TodoMode.OneTime -> api.todos.createOneTime(buildOneTime(current, timeZone, cycle = cycle))
                    TodoMode.Recurring -> api.todos.createRecurring(buildRecurring(current, timeZone, cycle = cycle))
                }
                _state.update { it.copy(isLoading = false) }
                _created.emit(todo.id)
            } catch (e: KadansApiException) {
                val details = e.problem?.errors?.mapNotNull { it.message }?.joinToString("\n")
                _state.update { it.copy(isLoading = false, error = details?.ifBlank { null } ?: e.message, errorCode = if (details.isNullOrBlank()) e.errorCode else null) }
            } catch (e: Exception) {
                _state.update { it.copy(isLoading = false, error = null, errorCode = "network") }
            }
        }
    }

    internal companion object {
        /** The hours a new todo may open on: the next whole hour inside them, else 9:00 the next morning. */
        private val DAYTIME = 7..21
        private val MORNING = LocalTime(9, 0)

        /**
         * Where a new todo's date and time start: the next whole hour (14:20 gives 15:00), or 9:00 the next morning when
         * that hour falls at night (from 21:00 on, and before 7:00). Always ahead of [now]; the person changes it as they
         * like. An empty date left "Create" grey without a word, and a closed tester never saw why.
         */
        fun defaultStart(now: Instant, zone: TimeZone): LocalDateTime {
            val local = now.toLocalDateTime(zone)
            val nextHour = if (local.hour == 23) LocalDateTime(local.date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))
            else LocalDateTime(local.date, LocalTime(local.hour + 1, 0))
            return when {
                nextHour.hour in DAYTIME -> nextHour
                nextHour.hour < DAYTIME.first -> LocalDateTime(nextHour.date, MORNING)
                else -> LocalDateTime(nextHour.date.plus(1, DateTimeUnit.DAY), MORNING)
            }
        }

        /**
         * Where a todo made from a day of the calendar starts: a later day at 9:00; today at the next whole hour, at
         * night too, since today was chosen (from 23:00 on there is none left: 9:00 the next morning). A day gone by,
         * or none, opens as the form does from Home ([defaultStart]): a todo cannot start in the past.
         */
        fun startOn(day: LocalDate?, now: Instant, zone: TimeZone): LocalDateTime {
            val local = now.toLocalDateTime(zone)
            return when {
                day == null || day < local.date -> defaultStart(now, zone)
                day > local.date -> LocalDateTime(day, MORNING)
                local.hour < 23 -> LocalDateTime(day, LocalTime(local.hour + 1, 0))
                else -> defaultStart(now, zone)
            }
        }

        /**
         * What the date and rule lack, said under their fields once the button was pressed: no date, or an end the rule
         * cannot reach (no count, no last day, a last day before the first time). What already shows in red ("already
         * passed", "never falls", the same minutes) is not repeated.
         */
        fun ruleMissing(state: CreateTodoUiState, timeZone: TimeZone, now: Instant): List<Missing> = buildList {
            if (state.date == null) add(Missing.Date)
            val end = state.endMissing ?: run {
                // The first time can move past the date picked (today's times gone): an end before it reaches nothing.
                val until = state.untilDate?.takeIf { state.mode == TodoMode.Recurring && state.endMode == EndMode.OnDate }
                val start = firstStart(state, timeZone, now)
                if (until != null && start != null && LocalDateTime(until, state.untilClock) < start) Missing.LastDayOutside else null
            }
            if (end != null) add(end)
        }

        /** What the create form lacks, in the order it shows it: the title, then the date and the rule's end. */
        fun missing(state: CreateTodoUiState, timeZone: TimeZone, now: Instant): List<Missing> =
            listOfNotNull(Missing.Title.takeIf { state.title.isBlank() }) + ruleMissing(state, timeZone, now)

        /** Every 5 minutes at most; every other frequency starts at 1. */
        fun minInterval(frequency: Frequency): Int = if (frequency == Frequency.Minutely) 5 else 1

        /** The frequencies a day's several times apply to (BYHOUR × BYMINUTE); minute and hourly rules take none. */
        val SEVERAL_TIMES = setOf(Frequency.Daily, Frequency.Weekly, Frequency.Monthly, Frequency.Yearly)

        /** Switching frequency keeps the interval when it is allowed, else moves it up to the smallest one. */
        fun withFrequency(state: CreateTodoUiState, frequency: Frequency): CreateTodoUiState = state.copy(
            frequency = frequency,
            interval = state.interval.coerceAtLeast(minInterval(frequency)),
            times = if (frequency in SEVERAL_TIMES) state.times else emptyList(),
        )

        fun effectiveTime(state: CreateTodoUiState): LocalTime =
            state.times.minOrNull() ?: state.time

        /**
         * The first moment the todo falls on. One-time, minute and hourly: the date and time picked. Daily and slower: the
         * first day the rule falls on from the date picked, at its first time still ahead of [now]. "3 times a day" set up
         * at 15:00 starts at 20:00 that day (BYHOUR covers the rest), and an edited rule keeps the day's times to come.
         * Null when nothing is ahead within the ten years a rule may run.
         */
        fun firstStart(state: CreateTodoUiState, timeZone: TimeZone, now: Instant): LocalDateTime? {
            val picked = state.date ?: return null
            if (state.mode == TodoMode.OneTime || state.frequency == Frequency.Minutely || state.frequency == Frequency.Hourly) {
                return LocalDateTime(picked, state.time)
            }
            val clock = state.times.ifEmpty { listOf(state.time) }.sorted()
            return generateSequence(picked) { it.plus(1, DateTimeUnit.DAY) }
                .takeWhile { it <= RuleLimits.latestEnd(picked) }
                .filter(state::fallsOn)
                .flatMap { day -> clock.asSequence().map { LocalDateTime(day, it) } }
                .firstOrNull { it.toInstant(timeZone) > now }
        }

        /** The first moment as the API takes it: an instant, the wall clock meant in the user's zone. */
        fun startInstant(state: CreateTodoUiState, timeZone: TimeZone, now: Instant = Clock.System.now()): Instant =
            firstStart(state, timeZone, now)!!.toInstant(timeZone)

        /** Picked for a moment already gone: a one-time todo or a minute or hourly rule (the others move to one ahead). */
        fun startPassed(state: CreateTodoUiState, timeZone: TimeZone, now: Instant): Boolean =
            firstStart(state, timeZone, now)?.let { it.toInstant(timeZone) <= now } ?: false

        /** The date, time and rule can go at [now]: valid, starting ahead of now, and not ending before they start. */
        fun ruleReady(state: CreateTodoUiState, timeZone: TimeZone, now: Instant): Boolean {
            if (!state.ruleValid) return false
            val start = firstStart(state, timeZone, now) ?: return false
            if (start.toInstant(timeZone) <= now) return false
            val until = state.untilDate?.let { LocalDateTime(it, state.untilClock) }
            return state.mode == TodoMode.OneTime || state.endMode != EndMode.OnDate || until == null || until >= start
        }

        /** A tap on a day picks or drops it, starting from the days shown; the last one stays. */
        fun toggleDay(state: CreateTodoUiState, day: ApiDayOfWeek): CreateTodoUiState {
            val days = state.weekDays.let { if (day in it) it - day else it + day }
            return if (days.isEmpty()) state else state.copy(byDays = days)
        }

        /** The same for a day of the month (-1 the last day). */
        fun toggleMonthDay(state: CreateTodoUiState, day: Int): CreateTodoUiState {
            val days = state.effectiveMonthDays.let { if (day in it) it - day else it + day }
            return if (days.isEmpty()) state else state.copy(monthDays = days)
        }

        /** The same for a month (1–12). */
        fun toggleMonth(state: CreateTodoUiState, month: Int): CreateTodoUiState {
            val months = state.effectiveMonths.let { if (month in it) it - month else it + month }
            return if (months.isEmpty()) state else state.copy(months = months)
        }

        /** The rule's day parts (RFC 5545), and its frequency: "the second Sunday" in several months is a monthly rule. */
        internal data class DayParts(
            val frequency: Frequency,
            val byDay: List<ApiDayOfWeek>? = null,
            val byMonthDay: List<Int>? = null,
            val bySetPos: List<Int>? = null,
            val byMonth: List<Int>? = null,
        )

        internal fun dayParts(state: CreateTodoUiState): DayParts {
            fun DayParts.picked() = when (state.dayRule) {
                DayRule.ByDate -> state.monthDayParts.let { copy(byMonthDay = it.byMonthDay, bySetPos = it.bySetPos) }
                DayRule.ByWeekday -> copy(byDay = state.effectiveKind.days, bySetPos = listOf(state.effectiveOrdinal.setPos))
            }
            return when (state.frequency) {
                Frequency.Weekly -> DayParts(Frequency.Weekly, byDay = mondayFirstDays.filter { it in state.weekDays })
                Frequency.Monthly -> DayParts(Frequency.Monthly).picked()
                Frequency.Yearly -> {
                    val months = state.effectiveMonths.sorted()
                    // A yearly BYSETPOS counts across all the year's matching days ("the second Sunday" of March and June
                    // would be March's only). Limiting a monthly rule to those months makes it each month's second Sunday
                    // (and each month's 30th or last day).
                    val each = if (state.bySetPositions && months.size > 1) Frequency.Monthly else Frequency.Yearly
                    DayParts(each, byMonth = months).picked()
                }
                Frequency.Minutely, Frequency.Hourly, Frequency.Daily -> DayParts(state.frequency)
            }
        }

        /** The rule as it would be sent, in words, once it falls on a date; an end still being filled in is left out. */
        fun ruleInWords(
            state: CreateTodoUiState,
            s: StringsCatalog,
            timeZone: TimeZone,
            now: Instant = Clock.System.now(),
            clock: app.kadans.api.model.ClockFormat = app.kadans.api.model.ClockFormat.TwentyFourHour,
        ): String? {
            if (state.mode != TodoMode.Recurring || firstStart(state, timeZone, now) == null) return null
            val complete = if (state.endMode == EndMode.OnDate && state.untilDate == null) state.copy(endMode = EndMode.Never) else state
            return RuleSummary.describe(buildRecurring(complete, timeZone, now).recurrenceRule, s, clock)
        }

        /** [cycle]: the focus cycle the todo is made with, null for none. */
        fun buildOneTime(state: CreateTodoUiState, timeZone: TimeZone, now: Instant = Clock.System.now(), cycle: String? = null) = CreateOneTimeTodo(
            title = state.title.trim(),
            description = state.description.trim(),
            notificationEnabled = state.notify,
            notifyBeforeInMinutes = state.notifyBefore,
            dueDate = startInstant(state, timeZone, now),
            pomodoroTemplateId = cycle,
        )

        fun buildRecurring(
            state: CreateTodoUiState,
            timeZone: TimeZone,
            now: Instant = Clock.System.now(),
            cycle: String? = null,
        ): CreateRecurringTodo {
            // "3 times a day": RRULE's BYHOUR×BYMINUTE is a cross product, so the UI keeps
            // all times on the same minute and we send the hour list once.
            val severalTimes = state.frequency in SEVERAL_TIMES && state.times.size > 1
            val days = dayParts(state)
            return CreateRecurringTodo(
                title = state.title.trim(),
                description = state.description.trim(),
                notificationEnabled = state.notify,
                notifyBeforeInMinutes = state.notifyBefore,
                pomodoroTemplateId = cycle,
                recurrenceRule = CreateRecurrenceRule(
                    frequency = days.frequency,
                    startDate = startInstant(state, timeZone, now),
                    interval = state.interval,
                    byHour = if (severalTimes) state.times.map { it.hour }.distinct().sorted() else null,
                    byMinute = if (severalTimes) listOf(state.times.first().minute) else null,
                    byDayOfWeek = days.byDay,
                    byMonthDay = days.byMonthDay,
                    bySetPos = days.bySetPos,
                    byMonth = days.byMonth,
                    count = if (state.endMode == EndMode.AfterCount) state.count else null,
                    // RRULE's UNTIL is inclusive. Without a picked time it is the end of that day in the
                    // user's zone, so the whole last day counts; with one, an occurrence at exactly that
                    // time is the last.
                    until = if (state.endMode == EndMode.OnDate)
                        LocalDateTime(state.untilDate!!, state.untilClock).toInstant(timeZone)
                    else null,
                    timeZone = timeZone.id,
                ),
            )
        }
    }
}
