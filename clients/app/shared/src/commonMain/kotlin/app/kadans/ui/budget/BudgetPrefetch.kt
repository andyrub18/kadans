package app.kadans.ui.budget

import app.kadans.api.KadansApi
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime

/**
 * The budget's month fetched a moment after the app opens signed in (ARCHITECTURE → "Budget"), so that even the first
 * visit of the day shows at once: the screen then finds it in [cache] and only refreshes quietly. One request a start,
 * for everyone, whether or not they open the budget (the owner chose it, December 2026); none when the month is kept
 * already. It waits [AFTER_OPENING] so that Home's own requests go first, and gives up quietly: the screen loads the
 * month itself when it opens.
 */
class BudgetPrefetch(private val api: KadansApi, private val cache: BudgetCache) {
    suspend fun warm(today: LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date) {
        val year = today.year
        val month = today.month.number
        if (cache.get(year, month) != null) return
        val epoch = cache.epoch
        try {
            val overview = api.budget.overview(year, month, BudgetViewModel.PAGE_SIZE)
            cache.put(year, month, BudgetCache.Month.of(overview, BudgetViewModel.PAGE_SIZE), epoch)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline, or the server busy: the screen asks for itself when it opens.
        }
    }

    companion object {
        /** Home's requests first: on a phone's round trips they are done well within it. */
        val AFTER_OPENING = 2.seconds
    }
}
