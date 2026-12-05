package app.kadans.ui

import app.kadans.TestMain
import app.kadans.api.KadansApi
import app.kadans.sync.DataChanges
import app.kadans.ui.budget.BudgetCache
import app.kadans.ui.budget.BudgetPrefetch
import app.kadans.ui.budget.BudgetViewModel
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime

/**
 * The budget screen, December 2026: a closed tester found it slow to appear with nothing in it. It waited for six
 * requests one after another, and again at each visit. Now one request, and the months seen lately show at once.
 */
class BudgetOverviewCacheTests {
    private val dispatcher = StandardTestDispatcher()
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @BeforeTest
    fun before() = TestMain.set(dispatcher)

    @AfterTest
    fun after() = TestMain.reset()

    private fun overview(year: Int, month: Int, account: String) =
        """{"summary":{"year":$year,"month":$month,"timeZoneId":"America/Port-au-Prince","totals":[],"accounts":[],"categories":[]},""" +
            """"accounts":[{"id":"a1","name":"$account","currency":"Htg","type":"Cash","initialBalance":0,"balance":0,""" +
            """"createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],"categories":[],"movements":[],""" +
            """"recurring":[],"settings":{"baseCurrency":"Htg","rates":[]}}"""

    /** Answers each overview with [account] as the account's name; records every request; [gate] holds the answers back. */
    private inner class Server(var account: String = "Cash", val gate: CompletableDeferred<Unit>? = null) {
        val calls = Channel<String>(Channel.UNLIMITED)
        val api: KadansApi = KadansApi.create(
            "http://test",
            engine = MockEngine { request ->
                calls.trySend("${request.method.value} ${request.url.encodedPath}")
                gate?.await()
                val year = request.url.parameters["year"]?.toInt() ?: 2026
                val month = request.url.parameters["month"]?.toInt() ?: 12
                respond(overview(year, month, account), HttpStatusCode.OK, jsonHeaders)
            },
        )
    }

    private fun Channel<String>.drain(): List<String> = buildList { while (true) add(tryReceive().getOrNull() ?: break) }

    @Test
    fun the_screen_asks_once_and_a_return_shows_at_once() = runTest(dispatcher) {
        val server = Server()
        val cache = BudgetCache()
        val first = BudgetViewModel(server.api, DataChanges(emptyFlow()), cache)
        assertEquals(true, first.state.value.isLoading)
        first.state.first { !it.isLoading }
        assertEquals(listOf("GET /budget/overview"), server.calls.drain())

        // Back to the budget: the month is on the screen before any answer, then refreshed quietly.
        server.account = "Cash, renamed elsewhere"
        val back = BudgetViewModel(server.api, DataChanges(emptyFlow()), cache)
        assertFalse(back.state.value.isLoading)
        assertEquals("Cash", back.state.value.accounts.single().name)
        back.state.first { it.accounts.single().name == "Cash, renamed elsewhere" }
        assertEquals(listOf("GET /budget/overview"), server.calls.drain())
    }

    @Test
    fun a_month_seen_lately_shows_at_once_when_flipped_back_to() = runTest(dispatcher) {
        val server = Server()
        val budget = BudgetViewModel(server.api, DataChanges(emptyFlow()), BudgetCache())
        val opened = budget.state.first { !it.isLoading }

        budget.previousMonth()
        budget.state.first { !it.isLoading && it.summary?.month != opened.month }
        budget.nextMonth()
        // Back on the first month: shown at once from what was kept, not a spinner.
        assertEquals(opened.month, budget.state.value.month)
        assertFalse(budget.state.value.isLoading)
        assertEquals(opened.month, budget.state.value.summary?.month)
    }

    @Test
    fun the_session_ending_forgets_every_month_kept() = runTest(dispatcher) {
        val server = Server()
        val cache = BudgetCache()
        val opened = BudgetViewModel(server.api, DataChanges(emptyFlow()), cache).state.first { !it.isLoading }
        assertNotNull(cache.get(opened.year, opened.month))

        cache.forget()
        assertNull(cache.get(opened.year, opened.month))
        // The next account on this device starts from nothing: a spinner, then its own budget.
        assertEquals(true, BudgetViewModel(server.api, DataChanges(emptyFlow()), cache).state.value.isLoading)
    }

    @Test
    fun a_load_answered_after_the_session_ended_keeps_nothing() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val server = Server(gate = gate)
        val cache = BudgetCache()
        val budget = BudgetViewModel(server.api, DataChanges(emptyFlow()), cache)
        server.calls.receive() // the request is out

        cache.forget() // signed out while it was on its way
        gate.complete(Unit)
        val shown = budget.state.first { !it.isLoading }
        assertNull(cache.get(shown.year, shown.month))
    }

    @Test
    fun the_month_fetched_as_the_app_opens_shows_the_budget_at_once() = runTest(dispatcher) {
        val server = Server()
        val cache = BudgetCache()
        val prefetch = BudgetPrefetch(server.api, cache)
        val today = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

        prefetch.warm(today)
        assertEquals(listOf("GET /budget/overview"), server.calls.drain())
        // Kept already: nothing asked again.
        prefetch.warm(today)
        assertEquals(emptyList(), server.calls.drain())

        // The first visit of the day: on the screen at once, then refreshed quietly.
        val budget = BudgetViewModel(server.api, DataChanges(emptyFlow()), cache)
        assertFalse(budget.state.value.isLoading)
        assertNotNull(budget.state.value.summary)
    }

    @Test
    fun a_fetch_that_fails_leaves_the_screen_to_ask_for_itself() = runTest(dispatcher) {
        val cache = BudgetCache()
        val down = KadansApi.create("http://test", engine = MockEngine { respond("", HttpStatusCode.ServiceUnavailable) })
        val today = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

        BudgetPrefetch(down, cache).warm(today) // no exception
        assertNull(cache.get(today.year, today.month.number))
    }

    @Test
    fun the_cache_keeps_the_most_recent_months() {
        val cache = BudgetCache()
        val month = BudgetCache.Month(
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(
                app.kadans.api.model.MonthlySummaryResponse.serializer(),
                """{"year":2026,"month":1,"timeZoneId":"UTC","totals":[],"accounts":[],"categories":[]}""",
            ),
            emptyList(), emptyList(), emptyList(), 1, false, emptyList(), null,
        )
        (1..BudgetCache.KEEP + 2).forEach { cache.put(2026, it, month, cache.epoch) }

        assertNull(cache.get(2026, 1))
        assertNull(cache.get(2026, 2))
        assertNotNull(cache.get(2026, 3))
        assertNotNull(cache.get(2026, BudgetCache.KEEP + 2))
    }
}
