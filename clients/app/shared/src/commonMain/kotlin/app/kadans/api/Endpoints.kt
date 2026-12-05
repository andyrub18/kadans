package app.kadans.api

import app.kadans.api.model.*
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.isSuccess
import kotlin.time.Instant
import kotlinx.serialization.Serializable

@Serializable
data class Success(val dummy: String? = null)

class AuthApi internal constructor(private val api: KadansApi) {
    /** Saves the session on success; an MFA challenge saves nothing until [verifyMfa]. */
    suspend fun login(username: String, password: String): LoginResponse =
        api.http.post("auth/login") { setBody(LoginRequest(username, password)) }
            .orThrow<LoginResponse>()
            .also { api.adopt(it) }

    /** "Keep my account": the offer a sign-in made for an account awaiting erasure. Starts a session. */
    suspend fun restoreAccount(restoreToken: String): LoginResponse =
        api.http.post("auth/restore-account") { setBody(RestoreAccountRequest(restoreToken)) }
            .orThrow<LoginResponse>()
            .also { api.adopt(it) }

    suspend fun verifyMfa(mfaToken: String, code: String): LoginResponse =
        api.http.post("auth/mfa/verify") { setBody(MfaVerifyRequest(mfaToken, code)) }
            .orThrow<LoginResponse>()
            .also { api.adopt(it) }

    suspend fun loginExternal(provider: String, idToken: String): LoginResponse =
        // Zone and language only matter if this sign-in creates the account.
        api.http.post("auth/external") { setBody(ExternalLoginRequest(provider, idToken, api.newAccountTimeZone(), api.newAccountLanguage(), api.newAccountClock())) }
            .orThrow<LoginResponse>()
            .also { api.adopt(it) }

    /** Desktop: the authorization code from Google's loopback redirect, plus its PKCE verifier. */
    suspend fun loginGoogleCode(code: String, codeVerifier: String, redirectUri: String): LoginResponse =
        api.http.post("auth/external/google/code") {
            setBody(GoogleCodeLoginRequest(code, codeVerifier, redirectUri, api.newAccountTimeZone(), api.newAccountLanguage(), api.newAccountClock()))
        }
            .orThrow<LoginResponse>()
            .also { api.adopt(it) }

    /** Which external sign-ins the server is configured for (public client ids, never a secret). */
    suspend fun providers(): AuthProvidersResponse = api.http.get("auth/providers").orThrow()

    /** The account starts with this device's time zone, language and clock, unless the request names them. */
    suspend fun register(request: RegisterUserRequest): UserResponse =
        api.http.post("auth/register") {
            setBody(
                request.copy(
                    timeZone = request.timeZone ?: api.newAccountTimeZone(),
                    language = request.language ?: api.newAccountLanguage(),
                    clockFormat = request.clockFormat ?: api.newAccountClock(),
                )
            )
        }.orThrow()

    suspend fun forgotPassword(email: String) {
        api.http.post("auth/forgot-password") { setBody(ForgotPasswordRequest(email)) }.orThrow<Success>()
    }

    suspend fun resetPassword(request: ResetPasswordRequest) {
        api.http.post("auth/reset-password") { setBody(request) }.orThrow<Success>()
    }

    /** Ends this session on the server (its access, and this device's push) and forgets it here. */
    suspend fun logout() {
        val tokens = api.tokenStore.load()
        if (tokens != null) {
            try {
                api.http.post("auth/revoke") { setBody(RevokeRefreshTokenRequest(tokens.refreshToken)) }
                    .orThrow<Success>()
            } finally {
                api.tokenStore.save(null)
                api.invalidateTokenCache()
            }
        }
    }
}

class AccountApi internal constructor(private val api: KadansApi) {
    suspend fun me(): UserResponse = api.http.get("users/me").orThrow()

    suspend fun update(request: UpdateSelfUserRequest): UserResponse =
        api.http.put("users/me") { setBody(request) }.orThrow<UserResponse>()
            .also { if (request.language != null || request.timeZone != null || request.clockFormat != null) api.profileChanged() }

    suspend fun changePassword(currentPassword: String, newPassword: String) {
        api.http.put("users/me/password") { setBody(ChangePasswordRequest(currentPassword, newPassword)) }
            .orThrow<Success>()
        api.tokenStore.save(null)
        api.invalidateTokenCache()
    }

    /**
     * "Export my data": one zip with what the person put in Kadans (the budget as CSV, the todos as a calendar file and
     * as CSV). Its bytes, for the person to save where they choose; nothing of it is kept here.
     */
    suspend fun export(): ByteArray {
        val response = api.http.get("users/me/export")
        if (!response.status.isSuccess()) response.orThrow<Success>()
        return response.body()
    }

    /** Sends a confirmation link to [newEmail]; the address changes once that link is opened. */
    suspend fun requestEmailChange(newEmail: String, currentPassword: String? = null) {
        api.http.post("users/me/email") { setBody(ChangeEmailRequest(newEmail, currentPassword)) }.orThrow<Success>()
    }

    /** Sends the "confirm your email" link again (always answers OK, whether or not the address exists). */
    suspend fun resendConfirmation(email: String) {
        api.http.post("auth/resend-confirmation") { setBody(ResendConfirmationRequest(email)) }.orThrow<Success>()
    }

    /**
     * With the password the account closes now (this session too, so it is forgotten here) and is erased after 7 days;
     * an account without one gets a confirmation link instead.
     */
    suspend fun deleteAccount(currentPassword: String?): DeleteAccountResponse =
        api.http.post("users/me/delete") { setBody(DeleteAccountRequest(currentPassword)) }
            .orThrow<DeleteAccountResponse>()
            .also {
                if (it.eraseAfter != null) {
                    api.tokenStore.save(null)
                    api.invalidateTokenCache()
                }
            }

    /** Ends every session of the account, this one included: each device signs in again. */
    suspend fun revokeAllSessions() {
        api.http.post("users/me/sessions/revoke-all").orThrow<Success>()
    }

    suspend fun mfaEnroll(): MfaEnrollResponse =
        api.http.post("users/me/mfa/enroll").orThrow()

    suspend fun mfaEnable(code: String): RecoveryCodesResponse =
        api.http.post("users/me/mfa/enable") { setBody(MfaCodeRequest(code)) }.orThrow()

    /** Accepts a TOTP code or a recovery code. */
    suspend fun mfaDisable(code: String) {
        api.http.post("users/me/mfa/disable") { setBody(MfaCodeRequest(code)) }.orThrow<Success>()
    }

    suspend fun regenerateRecoveryCodes(code: String): RecoveryCodesResponse =
        api.http.post("users/me/mfa/recovery-codes") { setBody(MfaCodeRequest(code)) }.orThrow()

    suspend fun registerDevice(installationId: String, request: RegisterDeviceRequest): DeviceResponse =
        api.http.put("users/me/devices/$installationId") { setBody(request) }.orThrow()

    suspend fun devices(): List<DeviceResponse> = api.http.get("users/me/devices").orThrow()

    suspend fun removeDevice(installationId: String) {
        api.http.delete("users/me/devices/$installationId").orThrow<Success>()
    }
}

class TodosApi internal constructor(private val api: KadansApi) {
    companion object {
        /** The longest note an occurrence keeps (`TodoOccurrence.MaxNoteLength` on the server). */
        const val NOTE_LENGTH = 4000

        /** The longest title and description a todo keeps (the server's `Todo.MaxTitleLength`, `MaxDescriptionLength`). */
        const val TITLE_LENGTH = 500
        const val DESCRIPTION_LENGTH = 4000
    }

    suspend fun list(page: Int = 1, pageSize: Int = 20, status: TaskStatus? = null): List<TodoResponse> =
        api.http.get("todos") {
            parameter("page", page)
            parameter("pageSize", pageSize)
            if (status != null) parameter("status", status.name)
        }.orThrow()

    suspend fun get(id: String): TodoResponse = api.http.get("todos/$id").orThrow()

    suspend fun createOneTime(request: CreateOneTimeTodo): TodoResponse =
        api.http.post("todos/one-time") { setBody(request) }.orThrow<TodoResponse>().also { api.remindersChanged() }

    suspend fun createRecurring(request: CreateRecurringTodo): TodoResponse =
        api.http.post("todos/recurring") { setBody(request) }.orThrow<TodoResponse>().also { api.remindersChanged() }

    suspend fun update(id: String, request: UpdateTodo): TodoResponse =
        api.http.put("todos/$id") { setBody(request) }.orThrow<TodoResponse>().also { api.remindersChanged() }

    /** For good, with its occurrences, remarks and focus history (unlike [cancel]). */
    suspend fun delete(id: String) {
        api.http.delete("todos/$id").orThrow<Success>()
        api.remindersChanged()
    }

    suspend fun cancel(id: String, reason: String = "") {
        api.http.put("todos/$id/cancel") { setBody(CancelRequest(reason)) }.orThrow<Success>()
        api.remindersChanged()
    }

    suspend fun rescheduleNext(id: String, request: RescheduleOccurrence): TodoOccurrenceResponse =
        api.http.put("todos/$id/reschedule") { setBody(request) }.orThrow<TodoOccurrenceResponse>().also { api.remindersChanged() }

    /** An occurrence's note, whatever its status (at most [NOTE_LENGTH] characters); null or blank removes it. */
    suspend fun setOccurrenceNote(occurrenceId: String, note: String?) {
        api.http.put("occurrences/$occurrenceId/remark") { setBody(SetOccurrenceRemark(note?.trim()?.ifEmpty { null })) }
            .orThrow<Success>()
    }

    suspend fun occurrences(todoId: String, page: Int = 1, pageSize: Int = 20): List<TodoOccurrenceResponse> =
        api.http.get("todos/$todoId/occurrences") {
            parameter("page", page)
            parameter("pageSize", pageSize)
        }.orThrow()

    suspend fun history(todoId: String, page: Int = 1, pageSize: Int = 20): List<TodoOccurrenceResponse> =
        api.http.get("todos/$todoId/history") {
            parameter("page", page)
            parameter("pageSize", pageSize)
        }.orThrow()

    /**
     * Pending rows plus computed previews (`isPreview`) beyond the horizon; [withCompleted]: the completed ones of the
     * window too, for a list that keeps what was done (Home). Never the cancelled ones.
     */
    suspend fun occurrencesBetween(from: Instant, to: Instant, withCompleted: Boolean = false): List<TodoOccurrenceResponse> =
        api.http.get("occurrences") {
            parameter("from", from.toString())
            parameter("to", to.toString())
            if (withCompleted) parameter("completed", true)
        }.orThrow()

    /** One occurrence, whatever its status (a focus session's end asks whether it is done). */
    suspend fun occurrence(occurrenceId: String): TodoOccurrenceResponse = api.http.get("occurrences/$occurrenceId").orThrow()

    suspend fun completeOccurrence(occurrenceId: String) {
        api.http.put("occurrences/$occurrenceId/complete").orThrow<Success>()
        api.remindersChanged()
    }

    suspend fun cancelOccurrence(occurrenceId: String, reason: String = "") {
        api.http.put("occurrences/$occurrenceId/cancel") { setBody(CancelRequest(reason)) }.orThrow<Success>()
        api.remindersChanged()
    }

    suspend fun rescheduleOccurrence(occurrenceId: String, request: RescheduleOccurrence): TodoOccurrenceResponse =
        api.http.put("occurrences/$occurrenceId/reschedule") { setBody(request) }.orThrow<TodoOccurrenceResponse>().also { api.remindersChanged() }
}

class PomodoroApi internal constructor(private val api: KadansApi) {
    suspend fun templates(): List<PomodoroTemplateResponse> = api.http.get("pomodoro/templates").orThrow()

    suspend fun createTemplate(request: CreatePomodoroTemplate): PomodoroTemplateResponse =
        api.http.post("pomodoro/templates") { setBody(request) }.orThrow()

    suspend fun updateTemplate(templateId: String, request: CreatePomodoroTemplate): PomodoroTemplateResponse =
        api.http.put("pomodoro/templates/$templateId") { setBody(request) }.orThrow()

    suspend fun deleteTemplate(templateId: String) {
        api.http.delete("pomodoro/templates/$templateId").orThrow<Success>()
    }

    suspend fun attachTemplate(todoId: String, templateId: String?) {
        api.http.put("todos/$todoId/pomodoro-template") { setBody(UpdateTodoPomodoro(templateId)) }
            .orThrow<Success>()
    }

    /** [finishAt]: when the session ends by itself; null leaves the server's default (12 hours after the start). */
    /** [occurrenceId]: the one the session is for (a reminder's "Start focus"); without it the server finds the nearest. */
    suspend fun start(
        todoId: String,
        autoAdvance: Boolean = false,
        loop: Boolean = false,
        finishAt: Instant? = null,
        occurrenceId: String? = null,
    ): PomodoroRunResponse = api.seen(
        api.http.post("todos/$todoId/pomodoro/start") {
            parameter("autoAdvance", autoAdvance)
            parameter("loop", loop)
            finishAt?.let { parameter("finishAt", it.toString()) }
            occurrenceId?.let { parameter("occurrenceId", it) }
        }.orThrow()
    )

    suspend fun changeFinishAt(runId: String, finishAt: Instant): PomodoroRunResponse =
        api.seen(api.http.put("pomodoro/runs/$runId/finish-at") { setBody(ChangePomodoroFinishAt(finishAt)) }.orThrow())

    suspend fun finish(runId: String): PomodoroRunResponse =
        api.seen(api.http.put("pomodoro/runs/$runId/finish").orThrow())

    suspend fun activeRun(todoId: String): PomodoroRunResponse =
        api.seen(api.http.get("todos/$todoId/pomodoro/active-run").orThrow())

    /**
     * The account's sessions that are running or paused (one per todo at most): what "Do Not Disturb during focus"
     * reads (`FocusQuiet.refresh`).
     */
    suspend fun activeRuns(): List<PomodoroRunResponse> = api.http.get("pomodoro/active-runs").orThrow()

    suspend fun runs(todoId: String, page: Int = 1, pageSize: Int = 20): List<PomodoroRunResponse> =
        api.http.get("todos/$todoId/pomodoro/runs") {
            parameter("page", page)
            parameter("pageSize", pageSize)
        }.orThrow()

    suspend fun pause(runId: String): PomodoroRunResponse =
        api.seen(api.http.put("pomodoro/runs/$runId/pause").orThrow())

    suspend fun resume(runId: String): PomodoroRunResponse =
        api.seen(api.http.put("pomodoro/runs/$runId/resume").orThrow())

    /** [onlyIfEnded]: the phase ran out on this device's clock; false is "Next phase", which skips at once. */
    suspend fun advance(runId: String, expectedPhaseIndex: Int? = null, onlyIfEnded: Boolean = false): PomodoroRunResponse =
        api.seen(
            api.http.put("pomodoro/runs/$runId/advance") { setBody(AdvancePomodoroRun(expectedPhaseIndex, onlyIfEnded)) }.orThrow()
        )

    suspend fun cancel(runId: String): PomodoroRunResponse =
        api.seen(api.http.put("pomodoro/runs/$runId/cancel").orThrow())

    suspend fun stats(from: Instant? = null, to: Instant? = null): PomodoroStatsResponse =
        api.http.get("pomodoro/stats") {
            if (from != null) parameter("from", from.toString())
            if (to != null) parameter("to", to.toString())
        }.orThrow()
}

class BudgetApi internal constructor(private val api: KadansApi) {
    companion object {
        /** The longest note a movement keeps (the server's `Transaction.MaxNoteLength`). */
        const val NOTE_LENGTH = 1000

        /** The most lines of a statement one request books (the server's `TransactionImportService.MaxPerRequest`). */
        const val IMPORT_AT_ONCE = 500
    }

    /** The budget screen's month in one request: see [BudgetOverviewResponse]. [pageSize]: its first movements, 1 to 100. */
    suspend fun overview(year: Int, month: Int, pageSize: Int = 50): BudgetOverviewResponse =
        api.http.get("budget/overview") {
            parameter("year", year)
            parameter("month", month)
            parameter("pageSize", pageSize)
        }.orThrow()

    suspend fun accounts(includeArchived: Boolean = false): List<AccountResponse> =
        api.http.get("budget/accounts/") { parameter("includeArchived", includeArchived) }.orThrow()

    suspend fun createAccount(request: CreateAccount): AccountResponse =
        api.http.post("budget/accounts/") { setBody(request) }.orThrow()

    suspend fun updateAccount(id: String, request: UpdateAccount): AccountResponse =
        api.http.put("budget/accounts/$id") { setBody(request) }.orThrow()

    suspend fun categories(includeArchived: Boolean = false): List<CategoryResponse> =
        api.http.get("budget/categories/") { parameter("includeArchived", includeArchived) }.orThrow()

    suspend fun createCategory(request: CreateCategory): CategoryResponse =
        api.http.post("budget/categories/") { setBody(request) }.orThrow()

    suspend fun updateCategory(id: String, request: UpdateCategory): CategoryResponse =
        api.http.put("budget/categories/$id") { setBody(request) }.orThrow()

    suspend fun setCategoryLimit(categoryId: String, request: SetCategoryLimit): CategoryLimitResponse =
        api.http.put("budget/categories/$categoryId/budget") { setBody(request) }.orThrow()

    suspend fun removeCategoryLimit(categoryId: String) {
        api.http.delete("budget/categories/$categoryId/budget").orThrow<Success>()
    }

    suspend fun transactions(
        accountId: String? = null,
        categoryId: String? = null,
        kind: BudgetTransactionKind? = null,
        from: Instant? = null,
        to: Instant? = null,
        page: Int = 1,
        pageSize: Int = 50,
    ): List<BudgetTransactionResponse> =
        api.http.get("budget/transactions/") {
            if (accountId != null) parameter("accountId", accountId)
            if (categoryId != null) parameter("categoryId", categoryId)
            if (kind != null) parameter("kind", kind.name)
            if (from != null) parameter("from", from.toString())
            if (to != null) parameter("to", to.toString())
            parameter("page", page)
            parameter("pageSize", pageSize)
        }.orThrow()

    suspend fun transaction(id: String): BudgetTransactionResponse =
        api.http.get("budget/transactions/$id").orThrow()

    suspend fun createTransaction(request: CreateBudgetTransaction): BudgetTransactionResponse =
        api.http.post("budget/transactions/") { setBody(request) }.orThrow()

    suspend fun updateTransaction(id: String, request: UpdateBudgetTransaction): BudgetTransactionResponse =
        api.http.put("budget/transactions/$id") { setBody(request) }.orThrow()

    suspend fun deleteTransaction(id: String) {
        api.http.delete("budget/transactions/$id").orThrow<Success>()
    }

    /**
     * What an account already has of its statements (their keys), and the person's texts with their categories: the
     * app compares a statement's lines with them on the device. Nothing of the statement is sent to ask.
     */
    suspend fun importKnown(accountId: String): ImportKnownResponse =
        api.http.get("budget/transactions/import/known") { parameter("accountId", accountId) }.orThrow()

    /** Books a statement's lines, [IMPORT_AT_ONCE] at most; those the account already has are skipped. */
    suspend fun import(request: ImportTransactions): ImportTransactionsResponse =
        api.http.post("budget/transactions/import/") { setBody(request) }.orThrow()

    suspend fun recurring(): List<RecurringTransactionResponse> =
        api.http.get("budget/recurring/").orThrow()

    suspend fun createRecurring(request: CreateRecurringTransaction): RecurringTransactionResponse =
        api.http.post("budget/recurring/") { setBody(request) }.orThrow()

    suspend fun updateRecurring(id: String, request: UpdateRecurringTransaction): RecurringTransactionResponse =
        api.http.put("budget/recurring/$id") { setBody(request) }.orThrow()

    suspend fun deleteRecurring(id: String) {
        api.http.delete("budget/recurring/$id").orThrow<Success>()
    }

    suspend fun settings(): BudgetSettingsResponse = api.http.get("budget/settings/").orThrow()

    suspend fun setBaseCurrency(base: Currency): BudgetSettingsResponse =
        api.http.put("budget/settings/base-currency") { setBody(SetBaseCurrency(base)) }.orThrow()

    suspend fun setRate(currency: Currency, rateInBase: Double): BudgetSettingsResponse =
        api.http.put("budget/settings/rates/${currency.name}") { setBody(SetCurrencyRate(rateInBase)) }.orThrow()

    suspend fun deleteRate(currency: Currency) {
        api.http.delete("budget/settings/rates/${currency.name}").orThrow<Success>()
    }

    suspend fun summary(year: Int, month: Int): MonthlySummaryResponse =
        api.http.get("budget/summary") {
            parameter("year", year)
            parameter("month", month)
        }.orThrow()
}

class NotificationsApi internal constructor(private val api: KadansApi) {
    suspend fun list(unreadOnly: Boolean = false, page: Int = 1, pageSize: Int = 20): List<NotificationResponse> =
        api.http.get("notifications") {
            parameter("unreadOnly", unreadOnly)
            parameter("page", page)
            parameter("pageSize", pageSize)
        }.orThrow()

    suspend fun unreadCount(): Int = api.http.get("notifications/unread-count").orThrow<UnreadCountResponse>().unread

    suspend fun markRead(id: String) {
        api.http.put("notifications/$id/read").orThrow<Success>()
    }

    suspend fun markAllRead() {
        api.http.put("notifications/read-all").orThrow<Success>()
    }
}

/** The reminders this device rings itself (ARCHITECTURE → "Reminders ring on the phone"). */
class RemindersApi internal constructor(private val api: KadansApi) {
    /** The next days' reminders; the server then pushes this device only what it may not have. */
    suspend fun sync(installationId: String, days: Int? = null): ReminderWindowResponse =
        api.http.post("reminders/sync") { setBody(ReminderSyncRequest(installationId, days)) }.orThrow()

    /** Asked as an alarm rings: is this reminder still due? */
    /** Does the reminder at [at] (its time on the server) still ring? */
    suspend fun check(occurrenceId: String, at: Instant): ReminderCheckResponse =
        api.http.get("reminders/$occurrenceId") { parameter("at", at.toString()) }.orThrow()

    /** This device rings nothing itself any more: the server pushes every reminder to it again. */
    suspend fun stop(installationId: String) {
        api.http.delete("reminders/sync/$installationId").orThrowNoContent()
    }
}

/** Subscriptions: the phone apps need one (when the server says so), the desktop app is free. */
class BillingApi internal constructor(private val api: KadansApi) {
    suspend fun status(): SubscriptionStatusResponse = api.http.get("billing/subscription").orThrow()

    /** A Google Play purchase made (or found again) on this phone: the server checks it with Google and keeps it. */
    suspend fun linkGoogle(purchaseToken: String): SubscriptionStatusResponse =
        api.http.post("billing/google/purchases") { setBody(GooglePurchaseRequest(purchaseToken)) }.orThrow()

    /** Development only: a subscription without a store. */
    suspend fun fake(state: SubscriptionState = SubscriptionState.Trial, days: Int = 14): SubscriptionStatusResponse =
        api.http.post("billing/fake/purchases") { setBody(FakePurchaseRequest(state, days)) }.orThrow()
}

/** Store a completed login (never an MFA challenge) and refresh Ktor's cached bearer. */
internal suspend fun KadansApi.adopt(login: LoginResponse) {
    if (!login.mfaRequired && login.accessToken != null && login.refreshToken != null) {
        tokenStore.save(AuthTokens(login.accessToken, login.refreshToken))
        invalidateTokenCache()
    }
}

/** The calendar feed (ARCHITECTURE → "The calendar feed"): the todos, read by a calendar app through a secret link. */
class CalendarFeedApi internal constructor(private val api: KadansApi) {
    suspend fun get(): CalendarFeedResponse = api.http.get("calendar-feed").orThrow()

    /** On, with the link it already has when it was on. */
    suspend fun turnOn(): CalendarFeedResponse = api.http.put("calendar-feed").orThrow()

    /** A new link: the old one stops at once. */
    suspend fun reset(): CalendarFeedResponse = api.http.post("calendar-feed/reset").orThrow()

    suspend fun turnOff() {
        api.http.delete("calendar-feed").orThrowNoContent()
    }
}
