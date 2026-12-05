package app.kadans.ui.budget

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kadans.api.KadansApi
import app.kadans.api.KadansApiException
import app.kadans.api.model.AccountResponse
import app.kadans.api.model.AccountType
import app.kadans.api.model.BudgetTransactionResponse
import app.kadans.api.model.CategoryKind
import app.kadans.api.model.CategoryResponse
import app.kadans.api.model.CreateAccount
import app.kadans.api.model.CreateCategory
import app.kadans.api.model.Currency
import app.kadans.api.model.BudgetSettingsResponse
import app.kadans.api.model.MonthlySummaryResponse
import app.kadans.api.model.RecurringTransactionResponse
import app.kadans.api.model.LimitPeriod
import app.kadans.api.model.SetCategoryLimit
import app.kadans.api.model.UpdateAccount
import app.kadans.api.model.UpdateRecurringTransaction
import app.kadans.sync.DataArea
import app.kadans.sync.DataChanges
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

data class BudgetUiState(
    val year: Int,
    val month: Int,
    val summary: MonthlySummaryResponse? = null,
    val settings: BudgetSettingsResponse? = null,
    /** Every category and account, archived ones too: the month's movements name theirs. */
    val categories: List<CategoryResponse> = emptyList(),
    val accounts: List<AccountResponse> = emptyList(),
    /** The movements of the month shown, newest first, [recentPage] pages of them. */
    val recent: List<BudgetTransactionResponse> = emptyList(),
    val recentPage: Int = 1,
    val recentHasMore: Boolean = false,
    val recurring: List<RecurringTransactionResponse> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val errorCode: String? = null,
    val actionError: String? = null,
    val actionErrorCode: String? = null,
) {
    /** The month as it was kept ([BudgetCache]): shown at once, refreshed quietly. */
    fun showing(kept: BudgetCache.Month): BudgetUiState = copy(
        summary = kept.summary, categories = kept.categories, accounts = kept.accounts, recent = kept.recent,
        recentPage = kept.recentPage, recentHasMore = kept.recentHasMore, recurring = kept.recurring, settings = kept.settings,
        isLoading = false, error = null, errorCode = null,
    )

    /** What [BudgetCache] keeps of the month shown, once it has loaded. */
    val kept: BudgetCache.Month?
        get() = summary?.let { BudgetCache.Month(it, categories, accounts, recent, recentPage, recentHasMore, recurring, settings) }
}

/**
 * The budget screen: one request a month ([KadansApi.budget]'s overview), and the months seen lately in [cache], so
 * coming back shows them at once while they refresh quietly.
 */
class BudgetViewModel(
    private val api: KadansApi,
    private val dataChanges: DataChanges,
    private val cache: BudgetCache = BudgetCache(),
) : ViewModel() {
    private val _state: MutableStateFlow<BudgetUiState>
    val state: StateFlow<BudgetUiState>

    init {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val kept = cache.get(today.year, today.month.number)
        val opening = BudgetUiState(year = today.year, month = today.month.number)
        _state = MutableStateFlow(kept?.let(opening::showing) ?: opening)
        state = _state.asStateFlow()
        if (kept != null) viewModelScope.launch { load(quiet = true) } else refresh()
        // Recorded or changed elsewhere (another device, a recurring rule), or back in front: shown as it is now.
        dataChanges.reloadOn(viewModelScope, DataArea.Budget) { load(quiet = true) }
    }

    fun previousMonth() = move(-1)

    fun nextMonth() = move(1)

    fun refresh() {
        _state.value = _state.value.copy(isLoading = true, error = null, errorCode = null)
        viewModelScope.launch { load() }
    }

    fun createAccount(name: String, currency: Currency, type: AccountType, initialBalance: Double) =
        act { api.budget.createAccount(CreateAccount(name, currency, type, initialBalance)) }

    fun updateAccount(id: String, name: String, type: AccountType, isArchived: Boolean) =
        act { api.budget.updateAccount(id, UpdateAccount(name, type, isArchived)) }

    fun createCategory(name: String, kind: CategoryKind, icon: String?) =
        act { api.budget.createCategory(CreateCategory(name, kind, icon?.ifBlank { null })) }

    /** A category's limit set, or its amount and period changed (its currency stays the one it was set in). */
    fun setCategoryLimit(categoryId: String, amount: Double, currency: Currency, period: LimitPeriod) =
        act { api.budget.setCategoryLimit(categoryId, SetCategoryLimit(amount, currency, period)) }

    fun removeCategoryLimit(categoryId: String) = act { api.budget.removeCategoryLimit(categoryId) }

    fun setBaseCurrency(base: Currency) = act { api.budget.setBaseCurrency(base) }

    fun setRate(currency: Currency, rateInBase: Double) = act { api.budget.setRate(currency, rateInBase) }

    fun deleteRate(currency: Currency) = act { api.budget.deleteRate(currency) }

    // A transfer between two currencies sends its received amount back, or the server refuses the pause.
    fun toggleRecurring(rule: RecurringTransactionResponse) =
        act {
            api.budget.updateRecurring(
                rule.id,
                UpdateRecurringTransaction(rule.amount, rule.categoryId, rule.note, isActive = !rule.isActive, transferAmount = rule.transferAmount),
            )
        }

    /** What the rule's next bookings carry; [received] only between two currencies. Paused or not, it stays so. */
    fun updateRecurring(rule: RecurringTransactionResponse, amount: Double, received: Double?, categoryId: String?, note: String) =
        act {
            api.budget.updateRecurring(
                rule.id,
                UpdateRecurringTransaction(amount, categoryId, note.trim(), isActive = rule.isActive, transferAmount = received),
            )
        }

    fun deleteRecurring(id: String) = act { api.budget.deleteRecurring(id) }

    /** The month's next page of movements. */
    fun showMore() {
        val current = _state.value
        val zone = current.summary?.timeZoneId ?: return
        val (from, to) = monthWindow(current.year, current.month, zone)
        val epoch = cache.epoch
        viewModelScope.launch {
            try {
                val next = api.budget.transactions(from = from, to = to, page = current.recentPage + 1, pageSize = PAGE_SIZE)
                val shown = _state.value
                if (shown.year != current.year || shown.month != current.month) return@launch
                _state.value = shown.copy(
                    // A movement recorded meanwhile shifts the pages by one: never show one twice.
                    recent = (shown.recent + next).distinctBy { it.id },
                    recentPage = current.recentPage + 1,
                    recentHasMore = next.size == PAGE_SIZE,
                )
                _state.value.kept?.let { cache.put(current.year, current.month, it, epoch) }
            } catch (e: KadansApiException) {
                _state.value = _state.value.copy(actionError = e.message, actionErrorCode = e.errorCode)
            } catch (e: Exception) {
                _state.value = _state.value.copy(actionError = null, actionErrorCode = "network")
            }
        }
    }

    private fun move(delta: Int) {
        val current = _state.value
        var year = current.year
        var month = current.month + delta
        if (month == 0) { month = 12; year -= 1 }
        if (month == 13) { month = 1; year += 1 }
        // A month seen lately shows at once, and refreshes quietly.
        val kept = cache.get(year, month)
        _state.value = if (kept != null) current.copy(year = year, month = month).showing(kept)
        else current.copy(year = year, month = month, recentPage = 1, isLoading = true)
        viewModelScope.launch { load(quiet = kept != null) }
    }

    private fun act(action: suspend () -> Any?) {
        viewModelScope.launch {
            try {
                action()
                _state.value = _state.value.copy(actionError = null, actionErrorCode = null)
                load()
            } catch (e: KadansApiException) {
                _state.value = _state.value.copy(actionError = e.message, actionErrorCode = e.errorCode)
            } catch (e: Exception) {
                _state.value = _state.value.copy(actionError = null, actionErrorCode = "network")
            }
        }
    }

    /**
     * The month in one request (the screen used to wait for six, one after another, each a round trip). More pages of
     * movements were open (a reload after "Show more"): the others come together, after it. [quiet]: nobody asked; a
     * failure (offline) keeps what is shown.
     */
    private suspend fun load(quiet: Boolean = false) {
        val snapshot = _state.value
        val epoch = cache.epoch
        try {
            val overview = api.budget.overview(snapshot.year, snapshot.month, PAGE_SIZE)
            val more = if (snapshot.recentPage <= 1) emptyList() else {
                // The month the screen shows, bounded as its totals are (the account's time zone).
                val (from, to) = monthWindow(snapshot.year, snapshot.month, overview.summary.timeZoneId)
                coroutineScope {
                    (2..snapshot.recentPage).map { page ->
                        async { api.budget.transactions(from = from, to = to, page = page, pageSize = PAGE_SIZE) }
                    }.awaitAll().flatten()
                }
            }
            val month = BudgetCache.Month.of(overview, PAGE_SIZE, more, snapshot.recentPage)
            cache.put(snapshot.year, snapshot.month, month, epoch)
            // Moved to another month meanwhile: that month's own load shows it.
            if (_state.value.year != snapshot.year || _state.value.month != snapshot.month) return
            _state.value = _state.value.showing(month)
        } catch (e: CancellationException) {
            throw e
        } catch (e: KadansApiException) {
            if (!quiet) _state.value = _state.value.copy(isLoading = false, error = e.message, errorCode = e.errorCode)
        } catch (e: Exception) {
            if (!quiet) _state.value = _state.value.copy(isLoading = false, error = null, errorCode = "network")
        }
    }

    internal companion object {
        /** Movements a page; the month's list shows one, then more on demand. */
        const val PAGE_SIZE = 50

        /** A month from its 1st to the next, in [timeZoneId] (the summary's; the device's when it is unknown here). */
        fun monthWindow(year: Int, month: Int, timeZoneId: String): Pair<Instant, Instant> {
            val zone = runCatching { TimeZone.of(timeZoneId) }.getOrElse { TimeZone.currentSystemDefault() }
            val first = LocalDate(year, month, 1)
            return first.atStartOfDayIn(zone) to first.plus(1, DateTimeUnit.MONTH).atStartOfDayIn(zone)
        }
    }
}
