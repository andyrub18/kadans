package app.kadans.i18n

import androidx.compose.runtime.staticCompositionLocalOf
import app.kadans.api.model.Frequency
import app.kadans.api.model.OccurrenceStatus
import app.kadans.api.model.TaskStatus
import app.kadans.ui.Missing

/**
 * Strings of one feature area. The flat [StringsCatalog] is nearly full: the JVM allows 255
 * parameter slots per method and a data class spends them on its constructor *and* on the wider
 * synthetic `copy$default`. Past ~245 keys the class still compiles but fails to load
 * (ClassFormatError) — on desktop and Android alike. New areas therefore get their own group,
 * which keeps the guarantee that matters: a missing translation is a compile error.
 */
data class FocusStatsStrings(
    val homeButton: String,
    val title: String,
    val last7Days: String,
    val last30Days: String,
    val last90Days: String,
    val focusTime: String,
    val breakTime: String,
    val sessionsCompleted: String,
    val sessionsCancelled: String,
    val dailyAverage: String,
    val bestDay: String,
    val focusPerDay: String,
    val noFocusYet: String,
    val focusSessions: String,
    val runActive: String,
    val runPaused: String,
    val runCompleted: String,
    val runCancelled: String,
) {
    fun rangeName(range: app.kadans.ui.stats.StatsRange): String = when (range) {
        app.kadans.ui.stats.StatsRange.Week -> last7Days
        app.kadans.ui.stats.StatsRange.Month -> last30Days
        app.kadans.ui.stats.StatsRange.Quarter -> last90Days
    }

    fun runStatusName(status: app.kadans.api.model.PomodoroRunStatus): String = when (status) {
        app.kadans.api.model.PomodoroRunStatus.Active -> runActive
        app.kadans.api.model.PomodoroRunStatus.Paused -> runPaused
        app.kadans.api.model.PomodoroRunStatus.Completed -> runCompleted
        app.kadans.api.model.PomodoroRunStatus.Cancelled -> runCancelled
    }
}

/**
 * Every user-visible string. A data class so the compiler forces each language to provide
 * every key — a missing translation is a build error, not a runtime English leak.
 */
/**
 * Home's own words (ARCHITECTURE → "The look"): how much of today is done, and what comes next. A count that agrees
 * with nothing, so one phrase serves every number ("Done: 1 of 4", "Fait : 1 sur 4"). A feature group.
 */
data class HomeStrings(
    /** The day's card, and what a screen reader says for its ring: `%1` done, `%2` in all. */
    val doneOfFormat: String,
    /** Under the count in the ring: `%d` in all ("of 4"). */
    val ofFormat: String,
    /** `%s` = the title of the next todo still to do today. */
    val nextFormat: String,
    /** Every todo of the day is done. */
    val allDone: String,
    /** After the time of the next todo to do, in its line ("1:15 PM · next"). */
    val next: String,
) {
    fun doneOf(done: Int, total: Int): String = doneOfFormat.replace("%1", "$done").replace("%2", "$total")

    fun of(total: Int): String = ofFormat.replace("%d", "$total")

    fun next(title: String): String = nextFormat.replace("%s", title)
}

/** Settings → email and devices. A feature group, like [FocusStatsStrings] (the flat catalog is full). */
data class AccountStrings(
    val emailSection: String,
    val emailConfirmed: String,
    val emailNotConfirmed: String,
    val noEmailYet: String,
    val resendConfirmation: String,
    val confirmationSent: String,
    val newEmailLabel: String,
    val emailChangeHint: String,
    val sendEmailChangeLink: String,
    /** `%s` = the address the link went to. */
    val emailChangeSentFormat: String,
    val devicesSection: String,
    val devicesHint: String,
    val noDevices: String,
    val thisDevice: String,
    val pushOn: String,
    val pushOff: String,
    val lastSeen: String,
    val removeDevice: String,
    /** On the sign-in screen after the server ended this device's session. */
    val sessionEndedNotice: String,
    /** On the sign-in screen when a session is kept on the device and its protection did not open it; "Retry" follows. */
    val sessionWaitingNotice: String,
) {
    fun emailChangeSent(address: String): String = emailChangeSentFormat.replace("%s", address)
}

/** Settings → time zone: followed from the device, or picked from a list. A feature group (the flat catalog is full). */
data class TimeZoneStrings(
    val section: String,
    val followDevice: String,
    val followDeviceHint: String,
    val manualHint: String,
    val deviceZoneUnusable: String,
    val choose: String,
    val searchHint: String,
    val noMatch: String,
    val saved: String,
)

/** Create and edit todo: how long before the start to remind, and the rule limits. A feature group. */
data class TodoFormStrings(
    val reminderWhen: String,
    val atStart: String,
    /** `%d` = minutes. */
    val minutesBeforeFormat: String,
    /** `%d` = hours. */
    val hoursBeforeFormat: String,
    val oneDayBefore: String,
    /** `%d` = days. */
    val daysBeforeFormat: String,
    /** The switch that gives a todo a focus cycle as it is made (the todo's page and the edit form change it). */
    val focusSessions: String,
    /** Under the cycles: what a cycle changes from the first reminder on. Quotes the reminder's own button. */
    val focusHint: String,
) {
    /** "At the start", "15 min before", "1 h before", "1 day before", "2 days before". */
    fun reminderLead(minutes: Int): String = when {
        minutes <= 0 -> atStart
        minutes % (24 * 60) == 0 -> (minutes / (24 * 60)).let { if (it == 1) oneDayBefore else daysBeforeFormat.replace("%d", "$it") }
        minutes % 60 == 0 -> hoursBeforeFormat.replace("%d", "${minutes / 60}")
        else -> minutesBeforeFormat.replace("%d", "$minutes")
    }
}

/**
 * What a form says when its button is pressed with something missing (`ui/Forms.kt`, `FormActions`): under the field
 * it asks for, or over the button when the reason is said in red elsewhere. A feature group.
 */
data class FormStrings(
    val needsTitle: String,
    val needsName: String,
    val needsAmount: String,
    val needsAccount: String,
    val needsDestination: String,
    val needsReceived: String,
    val needsDate: String,
    val needsCount: String,
    val needsLastDay: String,
    /** The last day comes before the first time, or more than ten years after it. */
    val lastDayOutside: String,
    val somethingAbove: String,
) {
    fun of(missing: Missing): String = when (missing) {
        Missing.Title -> needsTitle
        Missing.Name -> needsName
        Missing.Amount -> needsAmount
        Missing.Account -> needsAccount
        Missing.Destination -> needsDestination
        Missing.Received -> needsReceived
        Missing.Date -> needsDate
        Missing.Count -> needsCount
        Missing.LastDay -> needsLastDay
        Missing.LastDayOutside -> lastDayOutside
    }
}

/**
 * How a rule repeats, in words: the forms' "Every 2 weeks" and a todo's rule. Whole phrases, not a prefix and a unit:
 * French agrees with the unit ("Tous les 2 jours", "Toutes les 2 semaines"). A feature group.
 */
data class RepeatStrings(
    val everyMinute: String,
    val everyHour: String,
    val everyDay: String,
    val everyWeek: String,
    val everyMonth: String,
    val everyYear: String,
    /** `%d` = how many. */
    val everyMinutesFormat: String,
    val everyHoursFormat: String,
    val everyDaysFormat: String,
    val everyWeeksFormat: String,
    val everyMonthsFormat: String,
    val everyYearsFormat: String,
    /** `%d` = the day of the month a monthly rule falls on. */
    val monthDayFormat: String,
    /** A yearly rule's own date: `%d` = the day, `%s` = the month ("15 March", "15 mars", "15 de marzo"). */
    val yearDayFormat: String,
    /** `%d` = how many times in all. */
    val countFormat: String,
    /** `%s` = the last date. */
    val untilFormat: String,
    /** `%s` = the date a weekly rule first falls on, when it is not the date picked. */
    val firstTimeFormat: String,
    /** Monthly and yearly: the day picked by its date ("the 15th") or by its day of the week ("the second Tuesday"). */
    val byDate: String,
    val byWeekday: String,
    /** The day grid's last cell (BYMONTHDAY -1). */
    val lastDay: String,
    /** The rule's words for the last day alone. */
    val onLastDay: String,
    /** `%s` = several days of the month, "1, 15, last". */
    val monthDaysFormat: String,
    /** First to fifth, then last (BYSETPOS 1–5, -1), as written inside a sentence. */
    val ordinals: List<String>,
    /** Monday first, as written inside a sentence. */
    val weekdayNames: List<String>,
    /** What "the second …" counts besides a day of the week (BYDAY): any day, Monday to Friday, Saturday and Sunday. */
    val kindDay: String,
    val kindWeekday: String,
    val kindWeekendDay: String,
    /** `%1` = an ordinal, `%2` = a day: "the second Tuesday", "the last weekday". */
    val onTheFormat: String,
    val monthsLabel: String,
    /** Under the interval: "the second Sunday" in several months can only repeat every year (see buildRecurring). */
    val severalMonthsEveryYear: String,
    /** The rule picked falls on no date the server would keep ("the 30th of February"). */
    val neverFalls: String,
    /** Under the month's days when one picked is missing from some months (30: February): %d the day. */
    val shortMonthsFormat: String,
    /** After the days of a rule whose 29th or 30th moves to a shorter month's last day: "on days 15, 30 (…)". */
    val orShorterMonthsLastDay: String,
    /** Under "How many times": the server's limit. */
    val countLimit: String,
    /** Under the date of a repeating budget movement: the server's limit. */
    val startWithinAYear: String,
    /** Under the date and time: a one-time todo (or an hourly rule) set to a moment already gone. */
    val startPassed: String,
    /** The edit screen, once its rule is changed: what the server keeps (ARCHITECTURE → Recurrence). */
    val editKeepsTouched: String,
    /** The edit screen, for a rule made through the API with parts the form cannot show. */
    val madeElsewhere: String,
) {
    fun every(frequency: Frequency, interval: Int): String {
        if (interval == 1) {
            return when (frequency) {
                Frequency.Minutely -> everyMinute
                Frequency.Hourly -> everyHour
                Frequency.Daily -> everyDay
                Frequency.Weekly -> everyWeek
                Frequency.Monthly -> everyMonth
                Frequency.Yearly -> everyYear
            }
        }
        val format = when (frequency) {
            Frequency.Minutely -> everyMinutesFormat
            Frequency.Hourly -> everyHoursFormat
            Frequency.Daily -> everyDaysFormat
            Frequency.Weekly -> everyWeeksFormat
            Frequency.Monthly -> everyMonthsFormat
            Frequency.Yearly -> everyYearsFormat
        }
        return format.replace("%d", "$interval")
    }

    fun monthDay(day: Int): String = monthDayFormat.replace("%d", "$day")

    fun yearDay(day: Int, month: String): String = yearDayFormat.replace("%d", "$day").replace("%s", month)

    fun shortMonths(day: Int): String = shortMonthsFormat.replace("%d", "$day")

    fun count(times: Int): String = countFormat.replace("%d", "$times")

    fun until(date: String): String = untilFormat.replace("%s", date)

    fun firstTime(date: String): String = firstTimeFormat.replace("%s", date)

    fun monthDays(days: String): String = monthDaysFormat.replace("%s", days)

    fun onThe(ordinal: String, day: String): String = onTheFormat.replace("%1", ordinal).replace("%2", day)
}

/** Pomodoro: when a session ends by itself, and the cycle builder. A feature group (the flat catalog is full). */
data class PomodoroStrings(
    /** `%s` = a clock time. */
    val endsAtFormat: String,
    /** `%s` = a clock time. */
    val endsTomorrowAtFormat: String,
    val endHint: String,
    val chooseEnd: String,
    val builderTitle: String,
    val builderFocus: String,
    val builderShortBreak: String,
    val builderRounds: String,
    val builderLongBreak: String,
    val builderFill: String,
    val cycleLimits: String,
    /** A session's end asks about the occurrence it was for. `%s` = the todo's title. */
    val doneWithFormat: String,
    val markDone: String,
    val notYet: String,
    val markedDone: String,
    /** The session ends when the todo's next occurrence starts, sooner than its own end. `%s` = a clock time. */
    val endsAtNextFormat: String,
    /** `%s` = a clock time. */
    val endsTomorrowAtNextFormat: String,
    /** [endHint] for a todo that repeats: its next occurrence ends the session too. */
    val endHintRepeating: String,
    /** A hands-free session waits at the end of each cycle. `%d` = the cycle just done. */
    val cycleDoneFormat: String,
    val anotherCycleQuestion: String,
    val anotherCycle: String,
) {
    fun endsAt(time: String): String = endsAtFormat.replace("%s", time)

    fun endsTomorrowAt(time: String): String = endsTomorrowAtFormat.replace("%s", time)

    fun endsAtNext(time: String): String = endsAtNextFormat.replace("%s", time)

    fun endsTomorrowAtNext(time: String): String = endsTomorrowAtNextFormat.replace("%s", time)

    fun doneWith(title: String): String = doneWithFormat.replace("%s", title)

    fun cycleDone(cycle: Int): String = cycleDoneFormat.replace("%d", cycle.toString())
}

/** Deleting the account (closed now, erased after 7 days unless kept) and deleting one todo. A feature group. */
data class DeletionStrings(
    val section: String,
    val explanation: String,
    val subscriptionNote: String,
    val deleteAccount: String,
    val confirmTitle: String,
    val confirmText: String,
    /** `%s` = the address the link went to. */
    val linkSentFormat: String,
    /** `%s` = the erasure date. */
    val closedNoticeFormat: String,
    val keepTitle: String,
    /** `%s` = the erasure date. */
    val keepTextFormat: String,
    val keepButton: String,
    val notNow: String,
    val deleteTodo: String,
    val deleteTodoTitle: String,
    val deleteTodoText: String,
    /** January … December. */
    val months: List<String>,
    /** `{d}` day, `{m}` month name, `{y}` year: "October 9, 2026", "9 octobre 2026". */
    val datePattern: String,
) {
    fun date(day: kotlinx.datetime.LocalDate): String =
        datePattern.replace("{d}", "${day.day}").replace("{m}", months[day.month.ordinal]).replace("{y}", "${day.year}")

    fun linkSent(address: String): String = linkSentFormat.replace("%s", address)

    fun closedNotice(date: String): String = closedNoticeFormat.replace("%s", date)

    fun keepText(date: String): String = keepTextFormat.replace("%s", date)
}

/** The paywall on phones, and the subscription in Settings. A feature group. Placeholders: {days}, {price}, {date}. */
data class PaywallStrings(
    val title: String,
    val intro: String,
    val benefitReminders: String,
    val benefitFocus: String,
    val benefitBudget: String,
    val trialPriceFormat: String,
    val priceFormat: String,
    val renewalTerms: String,
    val startTrial: String,
    val subscribe: String,
    val restore: String,
    val manage: String,
    val terms: String,
    val privacy: String,
    val pending: String,
    val nothingToRestore: String,
    val unavailable: String,
    val devFakeTrial: String,
    val settingsSection: String,
    val trialUntilFormat: String,
    val renewsOnFormat: String,
    val endsOnFormat: String,
    val paymentProblem: String,
    val paused: String,
    val notSubscribed: String,
    val freeAccess: String,
    val storeFailed: String,
) {
    fun trialPrice(days: Int, price: String): String = trialPriceFormat.replace("{days}", "$days").replace("{price}", price)

    fun price(price: String): String = priceFormat.replace("{price}", price)

    fun trialUntil(date: String): String = trialUntilFormat.replace("{date}", date)

    fun renewsOn(date: String): String = renewsOnFormat.replace("{date}", date)

    fun endsOn(date: String): String = endsOnFormat.replace("{date}", date)
}

/**
 * Turning two-factor authentication on (Settings): the QR code an authenticator app scans, and on a phone the button
 * that opens that app on the phone itself. A feature group.
 */
data class TwoFactorStrings(
    /** On a computer: the phone's authenticator scans the code. */
    val scanHint: String,
    /** On a phone: the button, or the code scanned from another device. */
    val phoneHint: String,
    /** What a screen reader says for the QR code. */
    val qrDescription: String,
    val openAuthenticator: String,
    val noAuthenticator: String,
    val copyKey: String,
    val keyCopied: String,
)

/**
 * The desktop app's update check: its notification, Settings → This computer, and the dialog when this version no
 * longer works with the server. A feature group.
 */
/**
 * Dates and times as every screen writes them ([app.kadans.ui.Dates]). Patterns: `{wd}` the weekday, `{d}` the day of
 * the month, `{m}` the month, `{y}` the year. A long date takes [weekdays] and [months], a short one [weekdaysShort]
 * and [monthsShort]; the year shows only when it is not this one.
 */
data class DateStrings(
    /** Monday … Sunday, as they read inside a date. */
    val weekdays: List<String>,
    val weekdaysShort: List<String>,
    /** January … December, as they read inside a date. */
    val months: List<String>,
    val monthsShort: List<String>,
    /** The first of the month: "1", "1er", "1ye". */
    val firstOfMonth: String,
    val today: String,
    val tomorrow: String,
    val yesterday: String,
    /** "Thursday, November 5", "jeudi 5 novembre". */
    val dayPattern: String,
    val dayYearPattern: String,
    /** "Thu, Nov 5", "jeu. 5 nov.". */
    val shortPattern: String,
    val shortYearPattern: String,
    /** A date without its weekday, inside a sentence: "until March 31, 2027", "jusqu'au 31 mars 2027". */
    val datePattern: String,
    /** Settings: how times read. */
    val clockSection: String,
    val clock12: String,
    val clock24: String,
    val clockHint: String,
)

/** The four destinations and the bar above them (ui/shell/MainShell), and the Settings pages' names. */
data class NavStrings(
    val home: String,
    val focus: String,
    /** The bell's spoken label with unread notifications; `%d` = how many. */
    val unreadFormat: String,
    val newMovement: String,
    val emailAndPassword: String,
    /** The month arrows' spoken labels (Calendar, Budget). */
    val previousMonth: String,
    val nextMonth: String,
) {
    fun unread(count: Int): String = unreadFormat.replace("%d", "$count")
}

/** Settings → Appearance: light or dark, the system's by default (ui/Theme). */
data class AppearanceStrings(
    val section: String,
    val system: String,
    val light: String,
    val dark: String,
)

data class UpdateStrings(
    /** `%s` = the new version. */
    val availableFormat: String,
    val availableText: String,
    /** In place of [availableText] where the system's package manager updates Kadans (apt, dnf, zypper). */
    val availableFromSystem: String,
    val requiredTitle: String,
    val requiredText: String,
    /** In place of [requiredText], as [availableFromSystem]. */
    val requiredFromSystem: String,
    val download: String,
    val later: String,
    /** `%s` = this app's version. */
    val versionFormat: String,
) {
    fun available(version: String): String = availableFormat.replace("%s", version)

    fun version(version: String): String = versionFormat.replace("%s", version)
}

/** The desktop app's own words: its tray menu, and opening with the session (Settings → This computer). A feature group. */
data class DesktopStrings(
    val trayOpen: String,
    val trayQuit: String,
    val section: String,
    val startAtLogin: String,
    val startAtLoginHint: String,
)

/** The notification centre. A feature group (moved out of the flat catalog to keep it clear of the JVM limit). */
data class NotificationStrings(
    val title: String,
    val markAllRead: String,
    val empty: String,
    val loadMore: String,
)

/**
 * The home-screen widget (ARCHITECTURE → "The home-screen widget"): what it says in place of the day's todos, and for
 * those that do not fit. "Today" and "Tomorrow" are the dates' own words. A feature group.
 */
data class WidgetStrings(
    /** No pending todo is left today (none planned, or all done). */
    val nothingLeft: String,
    /** `%d`: how many todos did not fit under the ones shown. One phrase: nothing agrees with the number. */
    val moreFormat: String,
    val signedOut: String,
    /** The account has no subscription for phones: the widget is behind the paywall, as the app is. */
    val locked: String,
    /** Signed in, nothing fetched yet (the widget was placed while offline). */
    val notLoaded: String,
    /** A line whose circle was just tapped: takes the tap back while its five seconds last. */
    val undo: String,
    /** What a screen reader says for a line's circle. `%s`: the todo's title. */
    val markDoneFormat: String,
    /** Settings, on a phone whose home screen takes a widget when asked: the section, what the widget is, the button. */
    val section: String,
    val sectionHint: String,
    val addToHome: String,
) {
    fun more(count: Int): String = moreFormat.replace("%d", count.toString())

    fun markDone(title: String): String = markDoneFormat.replace("%s", title)
}

/**
 * The phone's calendar beside the todos (ARCHITECTURE → "The phone's calendar"), on a phone that has one Kadans can
 * read: the Settings section, the permission, the Calendar tab's one-time offer, and an event's own words. A feature
 * group.
 */
data class PhoneCalendarStrings(
    val section: String,
    val sectionHint: String,
    /** The switch is on and Android's permission to read the calendar is not given. */
    val needsPermission: String,
    val allow: String,
    /** The Calendar tab's offer, made once. */
    val offerTitle: String,
    val offerText: String,
    val turnOn: String,
    val notNow: String,
    /** In place of an event's hours when it lasts the whole day. */
    val allDay: String,
    /** An event its author gave no title. */
    val untitled: String,
    /** What a screen reader says before an event's title: it is the calendar's, not a todo. */
    val eventLabel: String,
)

/**
 * Share to Kadans (ARCHITECTURE → "Share to Kadans"): what the person reads back in the app they shared from, once the
 * todo made from their text is saved. A feature group.
 */
data class ShareStrings(val saved: String)

/**
 * A bank statement brought into the budget (ARCHITECTURE → "Statements in, data out"): the account and the file, what
 * each column of a CSV file is, the lines to check, the result. A sentence with a number has its own phrase for one
 * and for several. A feature group.
 */
data class StatementImportStrings(
    /** The button over the month's movements, and the screen's title. */
    val title: String,
    val intro: String,
    /** The statement is read on the device: only the lines kept reach the account. */
    val stays: String,
    val intoAccount: String,
    /** No account to book on yet. */
    val noAccount: String,
    val chooseFile: String,
    /** The title of the computer's "Open" dialog. */
    val fileDialogTitle: String,
    /** What a picked file is, when it is not one Kadans reads, and what to do about it. */
    val tooLarge: String,
    val pdf: String,
    val spreadsheet: String,
    val unreadable: String,
    val noLines: String,
    /** A CSV file's columns: Kadans guessed, the person corrects. */
    val columnsTitle: String,
    val columnsHint: String,
    val dateColumn: String,
    val datesWritten: String,
    val dayMonthYear: String,
    val monthDayYear: String,
    val yearMonthDay: String,
    /** The dates say no order themselves (every day before the 13th). */
    val orderUnsure: String,
    val textColumn: String,
    /** In place of a column: there is none for this. */
    val noColumn: String,
    val amountsIn: String,
    val oneColumn: String,
    val twoColumns: String,
    val amountColumn: String,
    val moneyOutColumn: String,
    val moneyInColumn: String,
    /** A card's statement counts purchases above zero. */
    val positiveIsExpense: String,
    val positiveIsExpenseHint: String,
    /** A column of a file without a header. `%d`: its rank. */
    val columnFormat: String,
    val previewTitle: String,
    /** The columns chosen give no line with a date and an amount. */
    val nothingRead: String,
    val oneLineRead: String,
    /** `%d`: how many lines, two or more. */
    val linesReadFormat: String,
    val oneLineNotRead: String,
    val linesNotReadFormat: String,
    /** The file holds more lines than are read at once: the first ones were read, the rest left out. */
    val tooManyLines: String,
    /** The file holds the statements of several accounts (camt): the first account's lines were read. */
    val otherAccounts: String,
    val continueWord: String,
    val reviewTitle: String,
    /** `%s`: the account's name and currency. */
    val intoFormat: String,
    val checking: String,
    /** Beside a line the account already has. */
    val alreadyThere: String,
    val oneAlready: String,
    val alreadyFormat: String,
    /** Nothing new in the file. */
    val allAlready: String,
    /** `%1`: the statement's currency, `%2`: the account's. */
    val currencyDiffersFormat: String,
    val selectAll: String,
    val selectNone: String,
    /** In a line's category dialog: the other lines of the same text. */
    val oneSameToo: String,
    val sameTooFormat: String,
    /** The button when no line is kept: there is nothing to send. */
    val importNone: String,
    val importOne: String,
    val importFormat: String,
    /** `%1`: lines sent so far, `%2`: lines to send. */
    val importingFormat: String,
    val doneTitle: String,
    /** `%s`: the account's name. */
    val oneImportedFormat: String,
    /** `%d`: how many, `%s`: the account's name. */
    val importedFormat: String,
    val noneImported: String,
    val oneSkipped: String,
    val skippedFormat: String,
    val done: String,
) {
    fun column(rank: Int): String = columnFormat.replace("%d", "$rank")

    fun linesRead(count: Int): String = if (count == 1) oneLineRead else linesReadFormat.replace("%d", "$count")

    fun linesNotRead(count: Int): String = if (count == 1) oneLineNotRead else linesNotReadFormat.replace("%d", "$count")

    fun into(account: String): String = intoFormat.replace("%s", account)

    fun already(count: Int): String = if (count == 1) oneAlready else alreadyFormat.replace("%d", "$count")

    fun currencyDiffers(statement: String, account: String): String = currencyDiffersFormat.replace("%1", statement).replace("%2", account)

    fun sameToo(count: Int): String = if (count == 1) oneSameToo else sameTooFormat.replace("%d", "$count")

    fun import(count: Int): String = when (count) {
        0 -> importNone
        1 -> importOne
        else -> importFormat.replace("%d", "$count")
    }

    fun importing(sent: Int, total: Int): String = importingFormat.replace("%1", "$sent").replace("%2", "$total")

    fun imported(count: Int, account: String): String = when (count) {
        0 -> noneImported
        1 -> oneImportedFormat.replace("%s", account)
        else -> importedFormat.replace("%d", "$count").replace("%s", account)
    }

    fun skipped(count: Int): String = if (count == 1) oneSkipped else skippedFormat.replace("%d", "$count")
}

/**
 * "My data" in Settings (ARCHITECTURE → "Statements in, data out"): a copy of what the person put in Kadans, saved
 * where they choose. A feature group.
 */
data class DataExportStrings(
    /** The row in Settings, and the page's title. */
    val section: String,
    val intro: String,
    /** What the file holds, and what opens it. */
    val contents: String,
    val save: String,
    val preparing: String,
    val saved: String,
    /** The place chosen could not take the file. */
    val failed: String,
    /** The title of the computer's "Save" dialog. */
    val fileDialogTitle: String,
    /** Where a bank statement comes in, for whoever looks for it here. */
    val importHint: String,
    /** On the page that deletes the account: the way to this one. */
    val beforeDeleting: String,
)

/**
 * Do Not Disturb during focus (ARCHITECTURE → "Do Not Disturb during focus"), on a phone that can: the Settings
 * section, what Android still has to allow, the session screen's one-time offer, the name of Kadans' mode in Android's
 * own settings, and the notice shown while the phone is quiet. A feature group.
 */
data class QuietStrings(
    /** The Settings section, and the name Android lists the notice under. */
    val section: String,
    val sectionHint: String,
    /** The switch is on and Android's "Do Not Disturb access" is not given yet. */
    val needsDoNotDisturb: String,
    /** The switch is on and Android's "Alarms & reminders" is off: the sound could come back late. */
    val needsExactAlarms: String,
    /** The session screen's offer, made once. */
    val offerTitle: String,
    val offerText: String,
    val turnOn: String,
    val notNow: String,
    /** Kadans' mode, as Android's Do Not Disturb settings list it. */
    val modeName: String,
    /** When that mode turns on by itself, under its name (Android 15 and later). */
    val modeTrigger: String,
    /** The silent notice while the phone is quiet. */
    val noticeTitle: String,
    /** `%s`: the time the focus phase ends, in the account's clock. */
    val noticeUntilFormat: String,
    /** The notice's button: the sound is back for the rest of the session. */
    val soundOn: String,
) {
    fun noticeUntil(time: String): String = noticeUntilFormat.replace("%s", time)
}

/**
 * Settings → My todos in my calendar (ARCHITECTURE → "The calendar feed"): turning the feed on, its secret link, how to
 * give it to a calendar app, and replacing it or turning it off. A feature group.
 */
data class CalendarFeedStrings(
    /** The row in Settings: what the page is for. */
    val section: String,
    /** The page's title, short: the top bar holds one line, and a phone's cuts a longer one. */
    val title: String,
    val intro: String,
    /** What a calendar gets: titles and times, nothing else. */
    val whatItShows: String,
    val turnOn: String,
    /** The feed is part of the phones' subscription: said to an account without one (on the free desktop app). */
    val needsSubscription: String,
    /** With [needsSubscription], when a link was already given to calendars: they show nothing meanwhile. */
    val paused: String,
    val neverRead: String,
    /** `%s`: the day and time a calendar last read the link ("Today · 14:02"). */
    val lastReadFormat: String,
    val linkLabel: String,
    val copyLink: String,
    val linkCopied: String,
    val googleTitle: String,
    /** On a computer: where to paste the link in Google Calendar. */
    val googleOnComputer: String,
    /** On a phone: Google Calendar's app cannot add a calendar from a link; it is done once on a computer. */
    val googleOnPhone: String,
    val openGoogle: String,
    /** After [openGoogle]: the link is in the clipboard, and where to paste it. */
    val googleOpened: String,
    val othersTitle: String,
    val othersSteps: String,
    /** Each calendar reads the link when it decides to: hours for Google, minutes for most others. */
    val delay: String,
    /** The link is a secret: who can read what with it, and what to do if it got out. */
    val secret: String,
    val replace: String,
    val replaceTitle: String,
    val replaceText: String,
    val turnOff: String,
    val turnOffTitle: String,
    val turnOffText: String,
) {
    fun lastRead(moment: String): String = lastReadFormat.replace("%s", moment)
}

/**
 * Reminders this phone rings itself (ARCHITECTURE → "Reminders ring on the phone"): asking for "Alarms & reminders",
 * the Settings section, the name the system lists reminders under, and a reminder's buttons. A feature group.
 */
data class ReminderStrings(
    val permissionTitle: String,
    val permissionText: String,
    val allow: String,
    val notNow: String,
    val section: String,
    val ringsHere: String,
    val exactAlarmsOff: String,
    val notificationsOff: String,
    val openSettings: String,
    val channelName: String,
    /** A reminder's buttons: a focus todo's starts its session, any other's marks it done; both can wait 10 minutes. */
    val startFocus: String,
    val done: String,
    val snooze: String,
    /** A reminder rung again after "In 10 min", read afresh. `%s` = its start, a clock time. */
    val startsAtFormat: String,
    val startedAtFormat: String,
    /** A button whose request failed (offline, signed out): the reminder stays, with its buttons. */
    val actionFailed: String,
    /**
     * What the phone's own settings list Kadans' sounds under, beside [channelName] (ARCHITECTURE → "Sounds"):
     * reminders that ring like an alarm, the end of a focus phase, the end of a break.
     */
    val channelAlarm: String,
    val channelFocusOver: String,
    val channelBreakOver: String,
    /** "Test" in Settings: a sample reminder. */
    val testTitle: String,
    val testBody: String,
) {
    fun startsAt(time: String): String = startsAtFormat.replace("%s", time)

    fun startedAt(time: String): String = startedAtFormat.replace("%s", time)
}

/**
 * How reminders sound (ARCHITECTURE → "Sounds"): Settings' part, on a phone and on a computer, and the question asked
 * once. A feature group.
 */
data class SoundStrings(
    /** Settings, on a phone. */
    val section: String,
    /** What a reminder will do when it rings, as the phone's own settings stand now: one of these is shown. */
    val stateAlarm: String,
    val stateAlarmVolumeOff: String,
    val stateSound: String,
    val statePhoneSilent: String,
    val statePhoneVibrates: String,
    val stateMuted: String,
    val alarmSwitch: String,
    val alarmHint: String,
    val keepRinging: String,
    val keepRingingHint: String,
    /** Opens the phone's own page for the reminders' sound. */
    val chooseSound: String,
    val test: String,
    /** Asked once, when reminders begin to matter: like an alarm, or like a notification. */
    val question: String,
    val likeAlarm: String,
    val likeAlarmHint: String,
    val likeNotification: String,
    val likeNotificationHint: String,
    val questionNote: String,
    /** Settings, on a computer: the app plays the sounds itself. */
    val computerSection: String,
    val computerSwitch: String,
    val computerHint: String,
)

/** A note on one occurrence, "how it went": written under it on the todo's screen, in its history too. A feature group. */
data class NoteStrings(
    val add: String,
    val edit: String,
    val title: String,
    val placeholder: String,
    val remove: String,
    /** The note is longer than the server keeps (4,000 characters), said with the number as the language writes it. */
    val tooLong: String,
)

/** A budget movement opened from the month's list to correct it, and a recurring one changed. A feature group. */
data class MovementStrings(
    /** The month's movements, under the month the screen shows. */
    val listTitle: String,
    val showMore: String,
    val editTitle: String,
    /** Under an edited movement a recurring one booked: the rule stays as it is. */
    val bookedByRule: String,
    /** After an account's name in the edit form: an archived account keeps its old movements. */
    val archived: String,
    val deleteTitle: String,
    val deleteText: String,
    val ruleTitle: String,
    /** A recurring movement changed: what the next bookings carry. */
    val ruleHint: String,
    val deleteRuleTitle: String,
    val deleteRuleText: String,
    /** Under the received amount of a recurring transfer between two currencies. */
    val receivedEachTime: String,
    /** A recurring movement's next booking: %s its date. */
    val nextFormat: String,
) {
    fun next(date: String): String = nextFormat.replace("%s", date)
}

/** A category's spending limit: its dialog, its bar on the budget screen. A feature group. */
data class LimitStrings(
    val set: String,
    val remove: String,
    /** The period chips: how often the limit starts again. */
    val weekly: String,
    val monthly: String,
    val yearly: String,
    /** Under a category's bar: which limit it is ("Monthly limit"); a yearly one counts the year up to the month shown. */
    val weeklyLimit: String,
    val monthlyLimit: String,
    val yearlyLimit: String,
    /** "82%": the language's own spacing. */
    val percentFormat: String,
    /** A limit keeps its currency: %s is it. */
    val currencyFixedFormat: String,
    val alertNote: String,
    /** %s: the currencies priced at the person's rates ("USD, EUR"). */
    val convertedFormat: String,
    /** %s: the currencies spent with no rate set. */
    val missingFormat: String,
) {
    fun percent(value: Int): String = percentFormat.replace("%d", "$value")

    fun currencyFixed(currency: String): String = currencyFixedFormat.replace("%s", currency)

    fun converted(currencies: String): String = convertedFormat.replace("%s", currencies)

    fun missing(currencies: String): String = missingFormat.replace("%s", currencies)
}

data class StringsCatalog(
    // auth
    val signInTitle: String,
    val usernameOrEmail: String,
    val password: String,
    val signIn: String,
    val focusStats: FocusStatsStrings,
    val home: HomeStrings,
    val account: AccountStrings,
    val timeZone: TimeZoneStrings,
    val todoForm: TodoFormStrings,
    val form: FormStrings,
    val repeat: RepeatStrings,
    val pomodoro: PomodoroStrings,
    val deletion: DeletionStrings,
    val paywall: PaywallStrings,
    val reminders: ReminderStrings,
    val notes: NoteStrings,
    val movements: MovementStrings,
    val limits: LimitStrings,
    val notifications: NotificationStrings,
    val desktop: DesktopStrings,
    val twoFactor: TwoFactorStrings,
    val updates: UpdateStrings,
    val dates: DateStrings,
    val nav: NavStrings,
    val appearance: AppearanceStrings,
    val calendarFeed: CalendarFeedStrings,
    val widget: WidgetStrings,
    val quiet: QuietStrings,
    val sound: SoundStrings,
    val share: ShareStrings,
    val phoneCalendar: PhoneCalendarStrings,
    val statementImport: StatementImportStrings,
    val dataExport: DataExportStrings,
    val continueWithGoogle: String,
    val googleWaiting: String,
    val googleReturnToApp: String,
    val createAccount: String,
    val twoFactorTitle: String,
    val mfaCodeLabel: String,
    val verify: String,
    val back: String,
    val registerTitle: String,
    val username: String,
    val email: String,
    val displayNameOptional: String,
    val register: String,
    val backToSignIn: String,
    // home
    val next7Days: String,
    val nothingScheduled: String,
    val allTodos: String,
    val noTodosYet: String,
    val refresh: String,
    val signOut: String,
    val cycles: String,
    val retry: String,
    // create todo
    val newTodo: String,
    val titleLabel: String,
    val descriptionOptional: String,
    val oneTime: String,
    val recurring: String,
    val dueDate: String,
    val firstOn: String,
    val timeLabel: String,
    val pickADate: String,
    val timesThatDay: String,
    val addTime: String,
    val sameMinuteError: String,
    val ends: String,
    val endNever: String,
    val endAfterCount: String,
    val endOnDate: String,
    val howManyTimes: String,
    val lastOccurrenceOn: String,
    val pickLastDay: String,
    val lastOccurrenceAt: String,
    val endOfDay: String,
    val remindMe: String,
    val create: String,
    val cancel: String,
    val ok: String,
    // frequencies + statuses
    val freqMinutely: String,
    val freqHourly: String,
    val freqDaily: String,
    val freqWeekly: String,
    val freqMonthly: String,
    val freqYearly: String,
    val statusScheduled: String,
    val statusStarted: String,
    val statusCompleted: String,
    val statusCancelled: String,
    val occPending: String,
    val occCompleted: String,
    val occCancelled: String,
    // todo detail
    val pendingOccurrences: String,
    val history: String,
    val showPending: String,
    val showHistory: String,
    val nothingHere: String,
    val complete: String,
    val skip: String,
    val moved: String,
    val cancelThisTodo: String,
    val cycleWord: String,
    val cycleDefault: String,
    val change: String,
    val cycleDialogTitle: String,
    val cycleNone: String,
    val close: String,
    val startFocus: String,
    val openFocus: String,
    val repeatUntilFinish: String,
    val handsFree: String,
    // pomodoro
    val focus: String,
    val breakWord: String,
    /** One run of the cycle on the session screen ("Cycle 2 · phase 3 of 8"). The app says "cycle", as the notice
     *  does ("Cycle 2 done"); "lap" is the code's word for it. */
    val lapWord: String,
    val phaseWord: String,
    val ofWord: String,
    val paused: String,
    val pause: String,
    val resume: String,
    val nextPhase: String,
    val finishSession: String,
    val discard: String,
    val endSession: String,
    val pomodoroComplete: String,
    val wellDoneMore: String,
    val startAnotherCycle: String,
    val backToTodo: String,
    val sessionEnded: String,
    val startNewSession: String,
    // templates
    val pomodoroCycles: String,
    val newWord: String,
    val newCycle: String,
    val editCycle: String,
    val nameLabel: String,
    val phasesInOrder: String,
    val minutes: String,
    val addFocus: String,
    val addBreak: String,
    val save: String,
    val deleteCycle: String,
    val noCyclesYet: String,
    // calendar
    val calendar: String,
    val previewLabel: String,
    val monthNames: List<String>,
    val weekdayShort: List<String>,
    // edit & reschedule
    val editTodo: String,
    val saveChanges: String,
    val move: String,
    val rescheduleTitle: String,
    val reasonOptional: String,
    // settings
    val settings: String,
    val profileSection: String,
    val languageLabel: String,
    val saveProfile: String,
    val profileSaved: String,
    val changePasswordTitle: String,
    val currentPassword: String,
    val newPassword: String,
    val changePasswordAction: String,
    val passwordChangedSignInAgain: String,
    val mfaSection: String,
    val mfaEnabledBadge: String,
    val mfaDisabledBadge: String,
    val enableMfa: String,
    val disableMfa: String,
    val mfaManualKey: String,
    val recoveryCodesTitle: String,
    val recoveryCodesHint: String,
    val regenerateRecoveryCodes: String,
    val signOutEverywhere: String,
    // budget
    val budget: String,
    val accountsSection: String,
    val newAccount: String,
    val accountName: String,
    val currencyLabel: String,
    val initialBalanceLabel: String,
    val typeCash: String,
    val typeBank: String,
    val typeMobileMoney: String,
    val typeCard: String,
    val typeSavings: String,
    val typeOther: String,
    val income: String,
    val expense: String,
    val transferWord: String,
    val amountLabel: String,
    val categoryLabel: String,
    val noCategory: String,
    val addTransaction: String,
    val fromAccount: String,
    val toAccount: String,
    val receivedAmount: String,
    val exchangeRateTitle: String,
    val baseCurrencyLabel: String,
    val rateHint: String,
    val atYourRate: String,
    val missingRatesLabel: String,
    val totalBalanceLabel: String,
    val netLabel: String,
    val categoriesSection: String,
    val newCategory: String,
    val categoryName: String,
    val iconOptional: String,
    val recurringSection: String,
    val repeatLabel: String,
    val editAccount: String,
    val archivedLabel: String,
    val transferNeedsTwoAccounts: String,
    val onDaysLabel: String,
    val noTransactionsYet: String,
    val deleteWord: String,
    // forgot / reset password
    val forgotPassword: String,
    val forgotTitle: String,
    val sendResetLink: String,
    val resetEmailSent: String,
    val resetPasswordTitle: String,
    val resetPasswordAction: String,
    val resetDone: String,
    // server address override
    val serverLabel: String,
    val serverHint: String,
    // errors
    val errNetwork: String,
    val errExternalLogin: String,
    val errExternalNotConfigured: String,
    val errInvalidTimeZone: String,
    val errInvalidCredentials: String,
    val errUserInactive: String,
    val errInvalidToken: String,
    val errMfaCode: String,
    val errAlreadyCompleted: String,
    val errAlreadyCancelled: String,
    val errNotFound: String,
    val errInvalidAmount: String,
    val errCurrencyMismatch: String,
    val errSameAccount: String,
    val errCategoryKind: String,
    val errAccountArchived: String,
    val errGeneric: String,
) {
    fun frequencyName(frequency: Frequency): String = when (frequency) {
        Frequency.Minutely -> freqMinutely
        Frequency.Hourly -> freqHourly
        Frequency.Daily -> freqDaily
        Frequency.Weekly -> freqWeekly
        Frequency.Monthly -> freqMonthly
        Frequency.Yearly -> freqYearly
    }

    fun statusName(status: TaskStatus): String = when (status) {
        TaskStatus.Scheduled -> statusScheduled
        TaskStatus.Started -> statusStarted
        TaskStatus.Completed -> statusCompleted
        TaskStatus.Cancelled -> statusCancelled
    }

    fun occurrenceStatusName(status: OccurrenceStatus): String = when (status) {
        OccurrenceStatus.Pending -> occPending
        OccurrenceStatus.Completed -> occCompleted
        OccurrenceStatus.Cancelled -> occCancelled
    }

    fun accountTypeName(type: app.kadans.api.model.AccountType): String = when (type) {
        app.kadans.api.model.AccountType.Cash -> typeCash
        app.kadans.api.model.AccountType.Bank -> typeBank
        app.kadans.api.model.AccountType.MobileMoney -> typeMobileMoney
        app.kadans.api.model.AccountType.Card -> typeCard
        app.kadans.api.model.AccountType.Savings -> typeSavings
        app.kadans.api.model.AccountType.Other -> typeOther
    }

    fun transactionKindName(kind: app.kadans.api.model.BudgetTransactionKind): String = when (kind) {
        app.kadans.api.model.BudgetTransactionKind.Income -> income
        app.kadans.api.model.BudgetTransactionKind.Expense -> expense
        app.kadans.api.model.BudgetTransactionKind.Transfer -> transferWord
    }

    /** Server errors by Kadans errorCode, falling back to the server's own detail text. */
    fun errorFor(code: String?, fallback: String?): String = when (code) {
        "network" -> errNetwork
        "10001", "10024" -> errInvalidCredentials
        "10025" -> errUserInactive
        "10032" -> errInvalidTimeZone
        "10033" -> errInvalidToken
        "10034" -> errMfaCode
        "10035", "google" -> errExternalLogin
        "10036" -> errExternalNotConfigured
        "10005" -> errAlreadyCompleted
        "10020" -> errAlreadyCancelled
        "10019", "10021", "10028", "10043", "10044", "10045", "10046" -> errNotFound
        "10047" -> errCurrencyMismatch
        "10048" -> errInvalidAmount
        "10049" -> errSameAccount
        "10050" -> errCategoryKind
        "10051" -> errAccountArchived
        "10059" -> calendarFeed.needsSubscription
        else -> fallback ?: errGeneric
    }
}

val LocalStrings = staticCompositionLocalOf<StringsCatalog> { EnglishStrings }
