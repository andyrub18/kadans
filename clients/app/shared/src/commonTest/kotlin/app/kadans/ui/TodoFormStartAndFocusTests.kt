package app.kadans.ui

import app.kadans.TestMain
import app.kadans.api.KadansApi
import app.kadans.api.model.AccountResponse
import app.kadans.api.model.AccountType
import app.kadans.api.model.BudgetTransactionKind
import app.kadans.api.model.Currency
import app.kadans.api.model.Frequency
import app.kadans.i18n.CreoleStrings
import app.kadans.i18n.EnglishStrings
import app.kadans.i18n.FrenchStrings
import app.kadans.i18n.SpanishStrings
import app.kadans.ui.budget.BudgetAddUiState
import app.kadans.ui.pomodoro.DefaultCycle
import app.kadans.ui.todos.CreateTodoUiState
import app.kadans.ui.todos.CreateTodoViewModel
import app.kadans.ui.todos.EditTodoViewModel
import app.kadans.ui.todos.EndMode
import app.kadans.ui.todos.RuleLimits
import app.kadans.ui.todos.TodoMode
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.content.TextContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What closed testers missed (December 2026): the new-todo form opened without a date and left "Create" grey without a
 * word, and a focus cycle could only be given on the todo's page, after saving. The form now opens on a date and time,
 * its button says what is missing, and the forms choose the cycle.
 */
class TodoFormStartAndFocusTests {
    private val dispatcher = StandardTestDispatcher()
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val portAuPrince = TimeZone.of("America/Port-au-Prince")

    @BeforeTest
    fun before() = TestMain.set(dispatcher)

    @AfterTest
    fun after() = TestMain.reset()

    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Instant = LocalDateTime(date, LocalTime(hour, minute)).toInstant(portAuPrince)

    @Test
    fun a_new_todo_opens_on_the_next_whole_hour_or_the_next_morning() {
        val day = LocalDate(2026, 12, 4)
        val next = LocalDate(2026, 12, 5)
        fun start(hour: Int, minute: Int) = CreateTodoViewModel.defaultStart(at(day, hour, minute), portAuPrince)

        assertEquals(LocalDateTime(day, LocalTime(15, 0)), start(14, 20))
        assertEquals(LocalDateTime(day, LocalTime(15, 0)), start(14, 0)) // never "now": always ahead of it
        assertEquals(LocalDateTime(day, LocalTime(7, 0)), start(6, 10))
        assertEquals(LocalDateTime(day, LocalTime(21, 0)), start(20, 59))
        // At night, the next morning at 9:00: before 7:00 that is the same day's.
        assertEquals(LocalDateTime(day, LocalTime(9, 0)), start(2, 30))
        assertEquals(LocalDateTime(next, LocalTime(9, 0)), start(21, 0))
        assertEquals(LocalDateTime(next, LocalTime(9, 0)), start(23, 45))
        // The last day of a year rolls over.
        assertEquals(
            LocalDateTime(LocalDate(2027, 1, 1), LocalTime(9, 0)),
            CreateTodoViewModel.defaultStart(at(LocalDate(2026, 12, 31), 23, 30), portAuPrince),
        )
    }

    @Test
    fun a_todo_made_from_a_calendar_day_starts_on_that_day() {
        val today = LocalDate(2026, 12, 6)
        fun start(day: LocalDate?, hour: Int, minute: Int = 0) = CreateTodoViewModel.startOn(day, at(today, hour, minute), portAuPrince)

        // A later day: at 9:00.
        assertEquals(LocalDateTime(LocalDate(2026, 12, 18), LocalTime(9, 0)), start(LocalDate(2026, 12, 18), 14, 20))
        // Today, chosen: the next whole hour, at night too; from 23:00 none is left today.
        assertEquals(LocalDateTime(today, LocalTime(15, 0)), start(today, 14, 20))
        assertEquals(LocalDateTime(today, LocalTime(23, 0)), start(today, 22, 10))
        assertEquals(LocalDateTime(LocalDate(2026, 12, 7), LocalTime(9, 0)), start(today, 23, 30))
        // A day gone by, or none: as from Home (a todo cannot start in the past).
        assertEquals(CreateTodoViewModel.defaultStart(at(today, 14, 20), portAuPrince), start(LocalDate(2026, 12, 1), 14, 20))
        assertEquals(CreateTodoViewModel.defaultStart(at(today, 22, 10), portAuPrince), start(null, 22, 10))

        val form = CreateTodoViewModel(KadansApi.create("http://test", engine = MockEngine { respond("[]", HttpStatusCode.OK, jsonHeaders) }),
            null, at(today, 14, 20), portAuPrince, day = LocalDate(2026, 12, 18))
        assertEquals(LocalDate(2026, 12, 18), form.state.value.date)
        assertEquals(LocalTime(9, 0), form.state.value.time)
    }

    @Test
    fun a_few_cycles_are_pills_and_many_a_list() {
        fun cycles(n: Int) = (1..n).map { app.kadans.api.model.PomodoroTemplateResponse("c$it", "Cycle $it", emptyList(), Clock.System.now(), Clock.System.now()) }

        assertFalse(app.kadans.ui.todos.FocusChooser.asList(cycles(0)))
        assertFalse(app.kadans.ui.todos.FocusChooser.asList(cycles(app.kadans.ui.todos.FocusChooser.PILLS_AT_MOST)))
        assertTrue(app.kadans.ui.todos.FocusChooser.asList(cycles(app.kadans.ui.todos.FocusChooser.PILLS_AT_MOST + 1)))
    }

    @Test
    fun the_form_opens_ready_for_a_title_alone() = runTest(dispatcher) {
        val now = at(LocalDate(2026, 12, 4), 14, 20)
        val noCycles = KadansApi.create("http://test", engine = MockEngine { respond("[]", HttpStatusCode.OK, jsonHeaders) })
        val form = CreateTodoViewModel(noCycles, null, now, portAuPrince)
        val state = form.state.value

        assertEquals(LocalDate(2026, 12, 4), state.date)
        assertEquals(LocalTime(15, 0), state.time)
        assertEquals(listOf(Missing.Title), CreateTodoViewModel.missing(state, portAuPrince, now))

        form.update { it.copy(title = "Pay the rent") }
        val titled = form.state.value
        assertTrue(titled.canSubmit && CreateTodoViewModel.ruleReady(titled, portAuPrince, now))
        assertEquals(emptyList(), CreateTodoViewModel.missing(titled, portAuPrince, now))
    }

    private fun recurring() = CreateTodoUiState(
        title = "Water the plants",
        mode = TodoMode.Recurring,
        date = LocalDate(2027, 1, 4),
        time = LocalTime(9, 0),
    )

    @Test
    fun a_press_too_soon_names_what_says_nothing_by_itself() {
        val now = at(LocalDate(2026, 12, 4), 10, 0)
        fun missing(state: CreateTodoUiState) = CreateTodoViewModel.missing(state, portAuPrince, now)

        assertEquals(listOf(Missing.Title, Missing.Date), missing(CreateTodoUiState()))
        assertEquals(listOf(Missing.Count), missing(recurring().copy(endMode = EndMode.AfterCount)))
        assertEquals(listOf(Missing.Count), missing(recurring().copy(endMode = EndMode.AfterCount, count = 0)))
        assertEquals(listOf(Missing.LastDay), missing(recurring().copy(endMode = EndMode.OnDate)))
        assertEquals(listOf(Missing.LastDayOutside), missing(recurring().copy(endMode = EndMode.OnDate, untilDate = LocalDate(2027, 1, 1))))
        // Too many repeats say so under the field already; a one-time todo has no end to ask for.
        assertEquals(emptyList(), missing(recurring().copy(endMode = EndMode.AfterCount, count = RuleLimits.MAX_COUNT + 1)))
        assertEquals(emptyList(), missing(recurring().copy(mode = TodoMode.OneTime, endMode = EndMode.OnDate)))
        assertEquals(emptyList(), missing(recurring().copy(endMode = EndMode.OnDate, untilDate = LocalDate(2027, 2, 1))))
    }

    @Test
    fun an_end_the_first_time_has_moved_past_is_named_too() {
        // Every day at 9:00 from today, ending today, set up at 15:00: the first time is tomorrow, after the end.
        val today = LocalDate(2026, 12, 4)
        val now = at(today, 15, 0)
        val state = recurring().copy(date = today, endMode = EndMode.OnDate, untilDate = today)

        assertEquals(false, CreateTodoViewModel.ruleReady(state, portAuPrince, now))
        assertEquals(listOf(Missing.LastDayOutside), CreateTodoViewModel.missing(state, portAuPrince, now))
    }

    private fun account(id: String, currency: Currency = Currency.Htg) =
        AccountResponse(id = id, name = id, currency = currency, type = AccountType.Bank, initialBalance = 0.0, balance = 0.0,
            createdAt = Instant.parse("2026-01-01T00:00:00Z"), updatedAt = Instant.parse("2026-01-01T00:00:00Z"))

    @Test
    fun the_budget_form_names_its_own() {
        val two = listOf(account("a"), account("b"))
        val expense = BudgetAddUiState(accounts = two, accountId = "a", isLoading = false)

        assertEquals(listOf(Missing.Amount), expense.missing)
        assertEquals(emptyList(), expense.copy(amountText = "250").missing)
        assertEquals(listOf(Missing.Destination), expense.copy(kind = BudgetTransactionKind.Transfer, amountText = "250").missing)
        // With one account the form already says a transfer needs two.
        assertEquals(emptyList(), expense.copy(accounts = two.take(1), kind = BudgetTransactionKind.Transfer, amountText = "250").missing)
        val toDollars = expense.copy(accounts = listOf(account("a"), account("b", Currency.Usd)), kind = BudgetTransactionKind.Transfer,
            transferAccountId = "b", amountText = "13000")
        assertEquals(listOf(Missing.Received), toDollars.missing)
        assertEquals(
            listOf(Missing.Count),
            expense.copy(amountText = "250", repeat = true).ruled { it.copy(endMode = EndMode.AfterCount, frequency = Frequency.Monthly) }.missing,
        )
    }

    private fun BudgetAddUiState.ruled(transform: (CreateTodoUiState) -> CreateTodoUiState) = copy(repeatForm = transform(repeatForm))

    @Test
    fun what_a_form_asks_for_reads_in_each_language() {
        Missing.entries.forEach { missing ->
            listOf(EnglishStrings, FrenchStrings, CreoleStrings, SpanishStrings).forEach { s ->
                assertTrue(s.form.of(missing).isNotBlank(), "$missing")
            }
        }
        assertEquals("Give it a title", EnglishStrings.form.of(Missing.Title))
        assertEquals("Choisissez une date", FrenchStrings.form.of(Missing.Date))
    }

    private val cycleJson =
        """{"id":"c1","name":"Study","phases":[{"id":"p1","order":0,"type":"Focus","durationMinutes":50}],""" +
            """"createdAt":"2026-11-01T00:00:00Z","updatedAt":"2026-11-01T00:00:00Z"}"""

    private fun todoJson(cycle: String?) =
        """{"id":"t1","title":"Write the report","description":"","status":"Scheduled","notificationEnabled":true,""" +
            """"notifyBeforeInMinutes":15,${cycle?.let { "\"pomodoroTemplateId\":\"$it\"," } ?: ""}""" +
            """"createdAt":"2026-09-01T00:00:00Z","updatedAt":"2026-09-01T00:00:00Z"}"""

    /** A server with [cycles] (JSON objects); records what was sent where. */
    private class Server(val cycles: List<String>) {
        val sent = mutableMapOf<String, String>()
        var cyclesMade = 0
    }

    private fun api(server: Server, todoCycle: String? = null): KadansApi = KadansApi.create(
        "http://test",
        engine = MockEngine { request ->
            val path = request.url.encodedPath
            val body = (request.body as? TextContent)?.text
            if (body != null) server.sent["${request.method.value} $path"] = body
            val answer = when {
                path.endsWith("pomodoro/templates") && request.method == HttpMethod.Post -> {
                    server.cyclesMade++
                    cycleJson.replace("\"c1\"", "\"made\"").replace("Study", DefaultCycle.NAME)
                }
                path.endsWith("pomodoro/templates") -> server.cycles.joinToString(",", "[", "]")
                path.contains("occurrences") -> "[]"
                else -> todoJson(todoCycle)
            }
            respond(answer, HttpStatusCode.OK, jsonHeaders)
        },
    )

    /** The cycle a request sent, its method and the end of its path given ("POST todos/one-time"); null when none. */
    private fun cycleSent(server: Server, request: String): String? {
        val (method, path) = request.split(" ")
        val body = server.sent.entries.single { (key, _) -> key.startsWith("$method ") && key.endsWith(path) }.value
        return Json.parseToJsonElement(body).jsonObject["pomodoroTemplateId"]?.jsonPrimitive?.content?.takeUnless { it == "null" }
    }

    @Test
    fun focus_sessions_chosen_in_the_form_go_with_the_new_todo() = runTest(dispatcher) {
        // The person's own cycle, shown first and sent.
        val withCycles = Server(listOf(cycleJson))
        val form = CreateTodoViewModel(api(withCycles), null, Clock.System.now(), portAuPrince)
        form.state.first { it.cycles.isNotEmpty() }
        assertEquals("c1", form.state.value.shownCycleId)
        val created = async { form.created.first() }
        form.update { it.copy(title = "Write the report", focus = true) }
        form.submit()
        created.await()
        assertEquals("c1", cycleSent(withCycles, "POST todos/one-time"))
        assertEquals(0, withCycles.cyclesMade)

        // Nobody's cycle yet: the classic one is made at "Create", once, and the todo has it.
        val none = Server(emptyList())
        val first = CreateTodoViewModel(api(none), null, Clock.System.now(), portAuPrince)
        val done = async { first.created.first() }
        first.update { it.copy(title = "Write the report", focus = true, mode = TodoMode.Recurring) }
        first.submit()
        done.await()
        assertEquals("made", cycleSent(none, "POST todos/recurring"))
        assertEquals(1, none.cyclesMade)
        assertEquals(listOf("made"), first.state.value.cycles.map { it.id })

        // Focus left off: no cycle.
        val off = Server(listOf(cycleJson))
        val plain = CreateTodoViewModel(api(off), null, Clock.System.now(), portAuPrince)
        val saved = async { plain.created.first() }
        plain.update { it.copy(title = "Write the report") }
        plain.submit()
        saved.await()
        assertNull(cycleSent(off, "POST todos/one-time"))
    }

    @Test
    fun the_edit_form_shows_the_todos_cycle_and_can_take_it_away() = runTest(dispatcher) {
        val server = Server(listOf(cycleJson))
        val edit = EditTodoViewModel(api(server, todoCycle = "c1"), "t1")
        val loaded = edit.state.first { !it.isLoading }
        assertEquals(true, loaded.focus)
        assertEquals("c1", loaded.shownCycleId)

        val saved = async { edit.saved.first() }
        edit.update { it.copy(focus = false) }
        edit.save()
        saved.await()
        assertNull(cycleSent(server, "PUT todos/t1"))

        // A todo without a cycle opens with focus off, and saving keeps it so.
        val plainServer = Server(listOf(cycleJson))
        val plain = EditTodoViewModel(api(plainServer), "t1")
        assertEquals(false, plain.state.first { !it.isLoading }.focus)
        val again = async { plain.saved.first() }
        plain.save()
        again.await()
        assertNull(cycleSent(plainServer, "PUT todos/t1"))
    }
}
