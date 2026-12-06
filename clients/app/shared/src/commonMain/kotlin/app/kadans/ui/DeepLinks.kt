package app.kadans.ui

import app.kadans.api.TodosApi
import app.kadans.share.SharedText
import app.kadans.share.TodoDraft
import io.ktor.http.Url
import io.ktor.http.formUrlEncode
import io.ktor.http.parametersOf
import kotlin.uuid.Uuid
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/** The host of the emailed links, the one the app's App Links filter claims (AndroidManifest, the server's `AppLinks`). */
private const val EMAILED_LINKS_HOST = "api.kadansplanning.com"

/**
 * Maps a link (a reminder's or the widget's `kadans://`, the emailed password reset) to the route it opens.
 * Unknown or malformed links resolve to null — the app just opens normally.
 */
fun parseDeepLink(link: String?): Any? {
    if (link.isNullOrBlank()) return null
    val url = runCatching { Url(link) }.getOrNull() ?: return null
    if (url.protocol.name == "https") return emailedLink(url)
    if (url.protocol.name != "kadans") return null
    val path = url.encodedPath.trim('/')
    return when (url.host) {
        // A reminder's todo, or its focus session. Only an id: anything else in the path is not a link this app made.
        "todos" -> {
            // The widget's "+": a new todo. With a title or a description: another app's share, the form filled in.
            if (path == "new") return sharedTodo(url) ?: CreateTodoRoute()
            val parts = path.split('/')
            val todoId = Uuid.parseOrNull(parts[0])?.toString() ?: return null
            when (parts.drop(1)) {
                emptyList<String>() -> TodoDetailRoute(todoId)
                listOf("focus") -> PomodoroRoute(todoId, startsOne = false)
                else -> null
            }
        }
        // A category limit's alert: the budget.
        "budget" -> if (path.isEmpty()) BudgetRoute else null
        // The widget's header, and whatever on it is not a todo: the day's list.
        "home" -> if (path.isEmpty()) HomeRoute else null
        // Android's Do Not Disturb settings, on Kadans' mode: Settings, where its switch is.
        "settings" -> if (path.isEmpty()) SettingsRoute else null
        else -> null
    }
}

/**
 * The form filled in from a share ([sharedTodoLink]). Whatever the link carries is cut to what a todo holds: the app
 * makes these links itself, but an activity that takes links takes them from anyone.
 */
private fun sharedTodo(url: Url): SharedTodoRoute? {
    val title = url.parameters["title"].orEmpty()
    val description = url.parameters["description"].orEmpty()
    if (title.isBlank() && description.isBlank()) return null
    return SharedTodoRoute(SharedText.within(title, TodosApi.TITLE_LENGTH), SharedText.within(description, TodosApi.DESCRIPTION_LENGTH))
}

/** The emailed password reset, from its own host. A reset token never comes through `kadans://`, which any app can claim. */
private fun emailedLink(url: Url): Any? {
    if (url.host != EMAILED_LINKS_HOST || url.encodedPath != "/auth/reset-password") return null
    val email = url.parameters["email"] ?: return null
    val token = url.parameters["token"] ?: return null
    return ResetPasswordRoute(email, token)
}

/** What a reminder opens when tapped: its todo. */
fun todoLink(todoId: String): String = "kadans://todos/$todoId"

/** What a focus session started from a reminder opens: the session (it shows the one running). */
fun focusLink(todoId: String): String = "kadans://todos/$todoId/focus"

/** What the home-screen widget opens when tapped anywhere but on a todo or "+": Home, whatever screen the app was left on. */
const val HOME_LINK = "kadans://home"

/** What the home-screen widget's "+" opens: the form for a new todo. */
const val NEW_TODO_LINK = "kadans://todos/new"

/** What a text shared by another app opens ("Share to Kadans"): the form for a new todo, filled in with [draft]. */
fun sharedTodoLink(draft: TodoDraft): String =
    NEW_TODO_LINK + "?" + parametersOf("title" to listOf(draft.title), "description" to listOf(draft.description)).formUrlEncode()

/** What Android's Do Not Disturb settings open for Kadans' mode ("Do Not Disturb during focus"): Settings, where its switch is. */
const val SETTINGS_LINK = "kadans://settings"

/** What a category limit's alert opens: the budget. */
const val BUDGET_LINK = "kadans://budget"

/** Whether [route] may open now: Home, a todo, a new one, its session, the budget or Settings needs a session, a password reset does not. */
fun opensWith(route: Any, signedIn: Boolean): Boolean =
    (route !is HomeRoute && route !is TodoDetailRoute && route !is CreateTodoRoute && route !is SharedTodoRoute && route !is PomodoroRoute &&
        route !is BudgetRoute && route !is SettingsRoute) || signedIn

/**
 * Links that reach the app while it runs (Android: a reminder tapped with the app open). Kept until the navigation
 * takes it: Android may have stopped the app in the background, and then the link arrives while it starts again,
 * before any screen listens.
 */
object IncomingLinks {
    private val pending = Channel<String>(Channel.CONFLATED)
    val links: Flow<String> = pending.receiveAsFlow()

    fun open(link: String) {
        pending.trySend(link)
    }
}
