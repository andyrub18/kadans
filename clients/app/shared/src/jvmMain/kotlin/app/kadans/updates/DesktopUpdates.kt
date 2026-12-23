package app.kadans.updates

import app.kadans.desktop.DesktopNetwork
import app.kadans.desktop.Distribution
import app.kadans.desktop.LinuxChannel
import app.kadans.desktop.openInBrowser
import app.kadans.i18n.LanguageController
import app.kadans.i18n.UpdateStrings
import app.kadans.notifications.FreedesktopNotifications
import app.kadans.notifications.notificationIcon
import app.kadans.notifications.showSystemNotification
import app.kadans.reminders.DesktopReminderNotices
import app.kadans.ui.currentAppStrings
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * Asks the site what the latest desktop release is. A client of its own, never the API's: it carries no account, no
 * token and nothing about the person, only the request every browser makes. It follows the site's redirect to GitHub.
 */
internal class DesktopUpdateCheck(private val client: HttpClient = defaultClient()) {
    /** The site's answer, or null: unreachable, not found, or too big to be the file. */
    suspend fun fetch(): String? = try {
        val response = client.get(AppUpdates.LATEST_URL)
        val tooBig = (response.contentLength() ?: 0) > AppUpdates.MAX_BODY
        if (response.status == HttpStatusCode.OK && !tooBig) response.bodyAsText().takeIf { it.length <= AppUpdates.MAX_BODY } else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        fun defaultClient() = HttpClient(DesktopNetwork.engine()) {
            expectSuccess = false
            install(HttpTimeout) { requestTimeoutMillis = 30_000 }
        }
    }
}

/** When the installed app first asks (once the window and the reminders are up), then how often: it lives for days. */
private val FIRST_CHECK = 1.minutes
private val CHECK_EVERY = 24.hours
private const val ANNOUNCED = "kadans.updates.announced"
private const val DOWNLOAD = "download"

/**
 * The installed desktop app's update check (ARCHITECTURE → "The desktop app: in the tray, once"), started by its main.
 * A dev run (`./gradlew :desktopApp:run`) never asks: it is built from the newest code there is, nor the Microsoft Store's
 * package: the Store updates it. A version is announced
 * once, by a notification whose click (or its "Download" button on Linux) opens the download page; where the system's
 * package manager brings it ([LinuxChannel]), it says so and there is nothing to press. Settings → This computer shows
 * it for as long as it is out.
 */
fun startUpdateChecks() {
    if (System.getProperty("jpackage.app-path").isNullOrBlank() || Distribution.microsoftStore) return
    val koin = GlobalContext.get()
    val updates = koin.get<AppUpdates>()
    val settings = koin.get<Settings>()
    val check = DesktopUpdateCheck()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        delay(FIRST_CHECK)
        while (isActive) {
            val language = koin.get<LanguageController>().language.value.tag
            val notice = updates.read(check.fetch(), language, fromSystem = LinuxChannel.active())
            AppUpdates.toAnnounce(notice, settings.getStringOrNull(ANNOUNCED))?.let {
                announce(it)
                settings.putString(ANNOUNCED, it.version)
            }
            delay(CHECK_EVERY)
        }
    }
}

private fun announce(notice: UpdateNotice) {
    val s = currentAppStrings().updates
    val title = if (notice.required) s.requiredTitle else s.available(notice.version)
    val body = announcement(notice, s)
    val linux = DesktopReminderNotices.session?.takeIf { it.clickable }
    val shown = if (notice.fromSystem) linux?.show(title, body, notificationIcon)
    else linux?.show(title, body, notificationIcon, listOf(DOWNLOAD to s.download)) { key ->
        if (key == DOWNLOAD || key == FreedesktopNotifications.DEFAULT) runCatching { openInBrowser(AppUpdates.DOWNLOAD_PAGE) }
    }
    if (shown == null) showSystemNotification(title, body)
}

/** What is new, when the release says so; how the update comes, always said when the system brings it. */
internal fun announcement(notice: UpdateNotice, s: UpdateStrings): String = when {
    notice.fromSystem -> listOfNotNull(notice.notes, if (notice.required) s.requiredFromSystem else s.availableFromSystem)
        .joinToString(" ")
    else -> notice.notes ?: if (notice.required) s.requiredText else s.availableText
}
