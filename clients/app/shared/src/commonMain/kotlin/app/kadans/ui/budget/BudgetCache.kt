package app.kadans.ui.budget

import app.kadans.api.model.AccountResponse
import app.kadans.api.model.BudgetOverviewResponse
import app.kadans.api.model.BudgetSettingsResponse
import app.kadans.api.model.BudgetTransactionResponse
import app.kadans.api.model.CategoryResponse
import app.kadans.api.model.MonthlySummaryResponse
import app.kadans.api.model.RecurringTransactionResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The budget months seen lately, kept while the app runs (ARCHITECTURE → "Budget"): a return to the budget, or to a
 * month, shows what it showed at once, and the screen then refreshes quietly. Only in memory, never written anywhere,
 * and emptied when the session ends (`forgetAccount`): another account on this device never sees it.
 *
 * A load started before the session ended and answered after it must not fill the cache again: [put] takes the
 * [epoch] read when the load began, and [forget] moves it on.
 */
class BudgetCache {
    /** What the screen shows of one month. */
    data class Month(
        val summary: MonthlySummaryResponse,
        val categories: List<CategoryResponse>,
        val accounts: List<AccountResponse>,
        val recent: List<BudgetTransactionResponse>,
        val recentPage: Int,
        val recentHasMore: Boolean,
        val recurring: List<RecurringTransactionResponse>,
        val settings: BudgetSettingsResponse?,
    ) {
        companion object {
            /** The month from its overview, with [more] movements when [recentPage] pages of [pageSize] were open. */
            fun of(
                overview: BudgetOverviewResponse,
                pageSize: Int,
                more: List<BudgetTransactionResponse> = emptyList(),
                recentPage: Int = 1,
            ): Month {
                val recent = (overview.movements + more).distinctBy { it.id }
                return Month(
                    summary = overview.summary,
                    categories = overview.categories,
                    accounts = overview.accounts,
                    recent = recent,
                    recentPage = recentPage,
                    recentHasMore = recent.size >= recentPage * pageSize,
                    recurring = overview.recurring,
                    settings = overview.settings,
                )
            }
        }
    }

    private data class Kept(val epoch: Int = 0, val months: Map<Pair<Int, Int>, Month> = emptyMap())

    private val kept = MutableStateFlow(Kept())

    /** Read when a load begins, handed back to [put]. */
    val epoch: Int get() = kept.value.epoch

    fun get(year: Int, month: Int): Month? = kept.value.months[year to month]

    /** The month as loaded by a load that began at [epoch]; the most recent [KEEP] months stay. */
    fun put(year: Int, month: Int, value: Month, epoch: Int) = kept.update { current ->
        if (current.epoch != epoch) current
        else current.copy(months = (current.months - (year to month) + ((year to month) to value)).entries.toList().takeLast(KEEP).associate { it.toPair() })
    }

    /** The session ended: nothing of it stays, and no load begun under it fills the cache again. */
    fun forget() = kept.update { Kept(epoch = it.epoch + 1) }

    companion object {
        /** About half a year of months flipped through: a few kilobytes each. */
        const val KEEP = 6
    }
}
