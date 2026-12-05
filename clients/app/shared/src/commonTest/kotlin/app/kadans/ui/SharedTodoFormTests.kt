package app.kadans.ui

import app.kadans.TestMain
import app.kadans.api.KadansApi
import app.kadans.share.TodoDraft
import app.kadans.ui.todos.CreateTodoViewModel
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.datetime.TimeZone

/** The form for a new todo, opened by a text another app shared (ARCHITECTURE → "Share to Kadans"). */
class SharedTodoFormTests {
    @BeforeTest
    fun before() = TestMain.set(StandardTestDispatcher())

    @AfterTest
    fun after() = TestMain.reset()

    @Test
    fun the_form_starts_from_what_was_shared_and_saves_nothing_by_itself() {
        val now = Instant.parse("2026-12-04T19:20:00Z")
        val zone = TimeZone.of("America/Port-au-Prince")
        val api = KadansApi.create("http://test")
        val form = CreateTodoViewModel(api, TodoDraft("How to read a balance sheet", "https://example.com/a"), now, zone).state.value

        assertEquals("How to read a balance sheet", form.title)
        assertEquals("https://example.com/a", form.description)
        // Everything else is the form's own start: its date and time, and "Create" still to press.
        assertEquals(CreateTodoViewModel(api, null, now, zone).state.value.copy(title = form.title, description = form.description), form)
        assertFalse(form.isLoading)
    }
}
