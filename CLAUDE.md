# Kadans

Personal "life cadence" app: scheduled & recurring tasks with attached Pomodoro sessions,
notifications, and a personal budget (multi-currency: HTG, USD, EUR, CAD, DOP, MXN; each account in its own). Backend is ASP.NET Core
(.NET 10) + Postgres; the client is a Compose Multiplatform app (Android, iOS, desktop) in
`clients/app`. V1 is public in Google Play and the Microsoft Store since 2026-12-23; the work now is
the road to V2 (see `docs/ROADMAP.md`, Phase 9).

Read `docs/ARCHITECTURE.md` (target design and the rules that keep it a modular monolith) and
`docs/ROADMAP.md` (phases, known bugs, what is next) before making structural changes.

## Layout

- `src/Kadans.Api` – host only: Serilog, OpenAPI/Scalar, JSON, authorization fallback, rate limiting and admission
  control (load shedding), metrics, module wiring.
- `src/Kadans.Modules.Identity` – users, auth, tokens, profile, "export my data" (`identity` schema).
- `src/Kadans.Modules.Tasks` – todos, occurrences, pomodoro, Quartz jobs, the calendar feed (`tasks` schema).
- `src/Kadans.Modules.Notifications` – notification log, SignalR hub `/hubs/kadans`, push (FCM) (`notifications` schema).
- `src/Kadans.Modules.Budget` – accounts, categories, transactions/transfers, recurring money, monthly
  summary, base currency + rates, a bank statement's lines imported once (`budget` schema).
- `src/Kadans.Modules.Billing` – subscriptions as the stores report them (Google Play now, Apple with the iPhone app),
  phone access for push and for the calendar feed (`billing` schema). `Billing:Required` is off until the store product is live.
- `src/Kadans.SharedKernel` – errors/ProblemDetails, `ICurrentUserService`, snake_case naming,
  and the recurrence engine (`Recurrence/RecurrenceSchedule`, RRULE + IANA tz via Ical.Net).
- `tests/Kadans.Api.Tests` (startup configuration guard), `tests/Kadans.Tasks.Tests`, `tests/Kadans.Budget.Tests`, `tests/Kadans.Billing.Tests`,
  `tests/Kadans.Identity.Tests`, `tests/Kadans.Notifications.Tests`,
  `tests/Kadans.SharedKernel.Tests` – TUnit unit tests (modules expose internals via `InternalsVisibleTo`). Identity
  also runs external sign-in against the real `UserManager` on in-memory SQLite (`ExternalSignInTests`); Identity and
  Notifications are otherwise thin: the smoke scripts cover the rest. `tests/Kadans.Admin.Tests` drives the admin
  console's menus with Spectre's `TestConsole` against a fake API (`FakeKadans`).
- `tools/Kadans.Admin` – the admin console (Spectre.Console): one sign-in, then a menu over the API's admin endpoints;
  never the database (DEPLOYMENT → The admin console). `tools/Kadans.LoadTest.Seeder` fills a load test's database.
- `clients/app` – Compose Multiplatform client (Gradle project, opened separately in Android Studio/Fleet).
- `docs/` – architecture, roadmap, decisions, `DEPLOYMENT.md`, and `OWNER-CHECKLIST.md` (accounts/keys only the owner can set up).
- `branding/` – the logo (a clock whose hands spell K) and `generate.py`, which draws every icon and the Android splash
  from one geometry: never edit a generated icon, change the script and run it (README there). `sounds.py` draws the
  app's three sounds the same way.
- `site/` – the website (`https://kadansplanning.com`, served by the deploy's nginx): `generate.py` writes `site/public`
  from `texts.py` (en/fr/ht/es) and `legal/`; never edit `public/`, run the generator and commit both (CI checks it,
  README there).
- `Dockerfile` + `deploy/` – the production image and the single-VPS Docker Compose setup (nginx with certbot, also serving the website, API, Postgres, nightly dump,
  and the monitoring: Prometheus, Loki, Grafana, node-exporter, configured in `deploy/observability/`).

## Commands

```bash
dotnet build Kadans.slnx
dotnet test --solution Kadans.slnx          # MTP mode; opt-in lives in global.json ("test.runner")
dotnet run --project src/Kadans.Api         # Scalar UI at /scalar in Development
# one DbContext per module: always pass --project (module) --startup-project (host) --context
dotnet ef database update --project src/Kadans.Modules.Identity --startup-project src/Kadans.Api --context IdentityModuleDbContext
dotnet ef database update --project src/Kadans.Modules.Tasks --startup-project src/Kadans.Api --context TasksDbContext
dotnet ef database update --project src/Kadans.Modules.Notifications --startup-project src/Kadans.Api --context NotificationsDbContext
dotnet ef database update --project src/Kadans.Modules.Budget --startup-project src/Kadans.Api --context BudgetDbContext
dotnet ef database update --project src/Kadans.Modules.Billing --startup-project src/Kadans.Api --context BillingDbContext
dotnet ef migrations add <Name> --project src/Kadans.Modules.Tasks --startup-project src/Kadans.Api --context TasksDbContext --output-dir Persistence/Migrations
dotnet ef migrations add <Name> --project src/Kadans.Modules.Budget --startup-project src/Kadans.Api --context BudgetDbContext --output-dir Persistence/Migrations
docker start kadans-postgres                # local Postgres 17 (created with POSTGRES_DB=kadans, password 'password')
dotnet user-secrets list --project src/Kadans.Api
docker build -t kadans-api .                # the production image (CI builds it too); deploy/ runs it
docker compose -f deploy/observability/compose.dev.yml up -d   # local Prometheus/Loki/Grafana (:3000), Mailpit (:8025)
```

Dev secrets (`ConnectionStrings:kadans`, `Jwt:Key`, `InitialAdmin:Password`, and when needed
`Email:Resend:ApiKey`, `ExternalAuth:Google:Desktop:ClientId` / `:ClientSecret`, `ExternalAuth:Google:WebClientId`)
live in `dotnet user-secrets`, never in
`appsettings*.json`. Development uses `Email:Provider=Log`: emails (with their links) go to the log.

Running the API by hand for a smoke test: start it in the background, and stop it with `pkill -x Kadans.Api`
(the apphost's process name) – killing the `dotnet run` parent leaves the server alive on its port.
`python3 tools/smoke/identity_flows.py <api log>` checks every Identity flow end to end (a fresh
`alice<timestamp>` user per run; it opens the emailed links the way a browser does);
`python3 tools/smoke/task_flows.py` does the same for todos/occurrences (horizon, overrides, previews);
`python3 tools/smoke/notification_flows.py <api log>` for reminders (the one before the start and "starts now", none
while a focus session runs), push (logged), the notification centre, and a session's changes pushed to a phone that
goes quiet during focus, and to no other;
`python3 tools/smoke/reminder_flows.py <api log>` for the reminders phones ring themselves (their window, the push
skipping a phone that has the reminder and reaching one whose window is stale);
`python3 tools/smoke/billing_flows.py` for subscriptions in Development (the status the app reads, the fake store, a
Google purchase refused without a key, Google's notification endpoint refusing what Google did not sign);
`python3 tools/smoke/deletion_flows.py <api log>` for deleting a todo and an account (the app's way and the web page's,
closed at once, kept through the sign-in offer);
`python3 tools/smoke/session_flows.py` for sessions (a signed-out token is refused at once, its device and live
connection go, a push token moves to the next account on the phone);
`python3 tools/smoke/calendar_feed_flows.py <api log>` for the calendar feed (the file a calendar app reads with
nothing but the link, 304 when unchanged, the link replaced or turned off, a closed account's, no link in the log; and,
against an API started with `Billing__Required=true`, the subscription the feed is part of: none, ended, back);
`python3 tools/smoke/pomodoro_flows.py` for the pomodoro timing model (pause/resume, stats, and the hands-free
deadline: it races a client against the server and fails if the phase change is more than 1 s late; a manual run
alongside must get one "time's up" within 1 s, an early "ran out" must change nothing, a session moved to end
~65 s later must finish there by itself, a hands-free cycle must wait for "Another cycle" or "Done", and a todo's
next occurrence must end the session still running, its reminders ringing; ~3.5 min);
the task, notification, reminder, session, calendar feed, pomodoro and budget scripts log in as `smoke` / `Smoke123!` (register that user once;
`admin` has MFA in dev and cannot run them) – pass `[username] [password]` to override;
`dotnet run --project tools/Kadans.Admin` is the admin console (one sign-in, then a menu: find accounts, free accounts,
deactivate, subscriptions at a glance, server status; DEPLOYMENT → The admin console); `python3 tools/demo/seed_demo.py <username> [--language fr]` fills an empty demo account
for the store screenshots (Google Play's listing: `store/play/`, checked by `tools/store/play.py check`); `python3 tools/smoke/budget_flows.py` for accounts, transfers with exchange, category
limits (periods, other currencies at the person's rate, the 80% and 100% alerts), summary, the screen's overview (the same as
the separate endpoints), correcting a movement
(another account, another destination), recurring rules, transfers too, on the todo's day parts (the 15th and the
30th, the last Friday), a bank statement's lines (booked once however often they are sent, their refusals) and "export
my data" (the zip's files, a formula defused) (restart the API right before: the recurring job's first pass runs ~15 s
after boot; the account in English: the alerts are read in it).
In Development nothing applies migrations at startup – run the five `dotnet ef database update` commands above
first. Production does (`Database:MigrateOnStartup`, set by the image): Kadans runs as exactly one instance.
Anything a production host needs must be in `appsettings.json` or an environment variable, never only in
`appsettings.Development.json`; add required values to `ProductionConfiguration` so a missing one stops startup.

## Conventions

- Tests use **TUnit** (not xUnit/NUnit). `[Test]` + `await Assert.That(...)`.
- A package with a known high or critical vulnerability, even a transitive one, fails `dotnet restore`
  (NuGet audit, NU1903/NU1904 as errors in `Directory.Build.props`), locally as in CI and the image build.
  Update it, or pin the vulnerable transitive package in `Directory.Packages.props` with a comment saying why.
  Never silence the warning.
- Services return `OneOf<ApplicationError, T>`; endpoints map errors with
  `error.ToProblemDetails(context)` (or `.ToHttp(context)`) to RFC 9457 ProblemDetails. Error codes are
  `ErrorTypes` SmartEnums.
- Error messages are written once, in English, where the error is created; never build per-language
  strings in a service. Add the French, Kreyòl and Spanish sentence to `SharedKernel/Errors/ErrorTexts.cs`
  (`Sentences` for a static message, `ByType` for a new `ErrorTypes` entry) – `ErrorLocalizationTests`
  scans `src/` and fails on a static message without a translation. The boundary picks the language from
  `Accept-Language`; codes never change with it. Identity's own messages live in `LocalizedIdentityErrorDescriber`.
- Minimal APIs, one `Map*Routes` extension per feature area, every endpoint has
  `WithName/WithSummary/Produces*` for OpenAPI. A paged list checks `Paging.Check(page, pageSize)` first
  (pages from 1, at most 100 a page).
- An endpoint that mails an address the caller chooses gets `.RequireRateLimiting(RateLimitPolicies.Email)`.
  One that checks a password or a code gets `RateLimitPolicies.Credentials`. One that hands over a whole account in
  one answer gets `RateLimitPolicies.Export`. Everything else is under the host's global per-client limit. Development's limits are generous (`appsettings.Development.json`), so
  the smoke scripts never hit them.
- A module that keeps something a person put in hands it over in "export my data" as it erases it with the account:
  `IUserDataExporter` beside `IUserDataEraser` (SharedKernel), files a person can read (names, not ids; their time
  zone), text cells through `SharedKernel/Text/Csv` (it defuses what a spreadsheet would run). Never a hash, a token or
  a secret link (ARCHITECTURE → "Statements in, data out").
- An address that is its own credential (the calendar feed's link: read without a sign-in, the secret in the path)
  goes under a prefix in `SharedKernel/Http/SecretLinks`: the host then keeps it out of every log line
  (`Telemetry.HideSecretLinks`) and counts it apart from the API's rate limit. Never log such a path yourself, never
  hand the link out as anything but `https://` (ARCHITECTURE → "The calendar feed").
- Every request holds one of the host's admission places while it runs (`AdmissionControl`: 32 at once, then a short
  queue, then 503 "server busy"). Something that stays open (streaming, long polling) belongs under `/hubs`, which
  holds no place; never make a request wait on a timer.
- Database names are snake_case via `ModelBuilder.UseSnakeCaseNames()`; timestamps are `DateTimeOffset` UTC.
- Per-user data isolation is done with EF global query filters on `UserId == CurrentUserId`.
  Keep that pattern; do not add manual `Where(UserId == ...)` checks instead of it. DbContexts are pooled: one with
  user filters derives from `UserScopedDbContext` and is registered with `AddUserScopedDbContextPool` (the current user
  is handed to each rented instance), the others with `AddDbContextPool`. Never put a scoped service in a DbContext's
  constructor: a pooled instance outlives its request.
- Modules must only depend on `Kadans.SharedKernel`, never on each other. Cross-module
  references are by id (no foreign keys, no navigation properties to another module's entities).
- Inside a module everything is `internal` except `Contracts/` (request/response records, enums they
  expose) and the `IModule` class. Layout: `Domain/`, `Persistence/` (DbContext + Migrations),
  `Contracts/`, `Features/<Area>/` (services, routes, validators).
- Domain rules (recurrence, pomodoro state machine) are pure code with unit tests; EF-only behaviour
  goes in integration tests.
- The app speaks four languages (en/fr/ht/es; Spanish is Latin America's, its conventions head `i18n/Es.kt`; what
  a language touches, from the server to the store listing: ARCHITECTURE → "Languages"). Every user-visible client
  string goes through `app.kadans.i18n.StringsCatalog` (add the key to the data class and all four instances —
  the compiler enforces completeness); never hardcode UI text in composables. The flat catalog is
  nearly full: the JVM allows 255 parameters per method and the data class's synthetic `copy$default`
  is at 232, beyond 255 the class compiles but fails to load and the app does not start.
  Strings for a new feature area go in their own nested group (see `FocusStatsStrings`, used as
  `s.focusStats.title`); `StringsCatalogSizeTest` fails with that advice before the limit is hit. A sentence
  with a number is one whole phrase per case (`RepeatStrings`: "Toutes les %d semaines", "Tous les %d jours"),
  never a prefix glued to a unit: French agrees with the unit; and never two words glued by a space where a
  language wants one between them ("15 de marzo": `RepeatStrings.yearDayFormat`). Server-rendered
  texts (emails, notifications) go through `EmailTexts`/`LocalizedTexts` keyed by the user's
  `PreferredLanguage`, their times through `Clock(user.ClockFormat)` ("21:00" or "9:00 PM"); error responses
  follow the request's `Accept-Language`, which the client sets from its in-app language on every call. The
  client writes every date and time through `ui/Dates` (`LocalDates.current`: "Today", "Thu, Nov 5", the
  account's clock), never an ISO date or a `toString()`; a clock dial takes `is24Hour = !twelveHour`. A colour that
  differs in dark mode asks `LocalDarkTheme.current` (the system's, or Settings → Appearance), never
  `isSystemInDarkTheme()`.
- The look (ARCHITECTURE → "The look"; the owner chose it on a design canvas): a colour comes from
  `MaterialTheme.colorScheme` or `LocalKadansColors` (`ui/Look.kt`), never a `Color(0x…)` in a screen, and a text
  style from `MaterialTheme.typography` (Baloo 2 for titles and numbers, Nunito for the rest: static files in
  `composeResources/font`, their licences in `composeResources/files/licenses`). A screen is built from the app's
  own pieces: `ui/Kit.kt` (`KadansCard`, `ProgressRing`, `TickCircle`, `Tag`, `SectionHeader`, `BigButton`,
  `SecondaryButton`, `ProgressLine`, and `BackButton` / `PageHeader`: a page's way back is that one pill, never an
  arrow alone beside a title), `ui/Fields.kt` (`KadansField`, the one text field) and `ui/Forms.kt`
  (`FormPage`, `FormActions`, `Segmented`, `ChoiceChip` in `Choices`, `SwitchCard`). A form's button is never grey:
  `FormActions(ready, onNotReady)`, a press too soon marks what is `Missing` under its field and `askedFor` brings
  it into sight (ARCHITECTURE → "The look"). Never Material's
  `OutlinedTextField`, `TextField`, `FilterChip`, `OutlinedButton`, segmented buttons or a bare
  `LinearProgressIndicator` (the theme makes `secondaryContainer` the purple itself, so its track would hide its
  line). On a white card or in a dialog a pill takes `onCard = true`. A screen that a computer shows asks
  `BoxWithConstraints` and uses two columns from `WideWindow`; look at a new screen at 360 dp in French or Spanish,
  at a computer's width, and in dark. The Android widget repeats the palette by hand (`res/values/widget.xml`,
  `values-night`): change a colour in both places.
- Observability (ARCHITECTURE → Observability): a new metric goes on the module's meter (`Kadans.<Module>`, created
  from `IMeterFactory` in a `*Metrics` singleton), named `kadans.<area>.<thing>` with a unit, and histograms get
  explicit buckets (`InstrumentAdvice`). Labels stay bounded: never a user id. Logs carry user ids, never an email
  address, a name, what someone wrote, or a token – they are shipped to Loki and kept 30 days.
- Recurrence: never hand-roll date math. Build a `RecurrenceSpec`, create a `RecurrenceSchedule`,
  and ask it for occurrences. Clients send a structured rule plus an IANA `TimeZone`. Pass
  `GetOccurrences` the number you will keep (it never returns more than 10,000). To learn whether a
  bounded rule is finished, ask for the next occurrence after the point that matters; never walk it to
  its end. New rules have limits (`RecurrenceSchedule.MaxCount`, `MaxYears`, `MaxPerDay`), and hourly
  and minute rules are expanded in UTC (Ical.Net hangs on them across an autumn DST change).

## Client

`clients/app` is a Compose Multiplatform app in the current JetBrains template structure:
everything lives in `shared` (KMP library, package `app.kadans`); `androidApp`, `desktopApp`
and `iosApp` are thin launchers. Build with the wrapper from `clients/app`:
`./gradlew :desktopApp:run`, `:androidApp:assembleDebug`, `:shared:jvmTest`.
iOS needs a Mac (open `iosApp/iosApp.xcodeproj`): no Linux machine compiles it, so after touching `commonMain` run
`./gradlew :shared:compileCommonMainKotlinMetadata` (CI does), which refuses what exists on the JVM and Android only.
A view model's test sets `Dispatchers.Main` with `TestMain.set` in `@BeforeTest` and gives it back with
`TestMain.reset` in `@AfterTest` (commonTest), never `Dispatchers.setMain` and `resetMain` themselves: a mock server's
late answer otherwise fails a test that passed, now and then (`TestMainUseTest` checks it). Release bundles for Google Play are signed with the owner's
upload key, configured outside the repo (DEPLOYMENT → Building the apps). The session is kept sealed by the device
(`auth/SealedTokenStore` over `auth/Sealer`: Android's Keystore, Windows' data protection, the Linux desktop's keyring;
ARCHITECTURE → "The session, sealed on the device"): never write a token, or anything else that signs in, into
`Settings` in the clear, and nothing of the app goes into a phone's backup (`data_extraction_rules.xml`); the keyring's
tests run against GNOME Keyring itself on a private bus where `gnome-keyring-daemon` is installed (`RealKeyringTests`;
CI installs it), Windows' on the release workflow's Windows job. Subscriptions in the app go through
`billing/StoreBilling` (Play Billing on Android) and are only ever granted by the server's answer; the app never
acknowledges a purchase. Reminders ring from the device through `reminders/LocalReminders` (the window the server hands
out) and `ReminderScheduler` (Android: one exact alarm, its receivers and a refresh job; desktop: a timer in the app;
ARCHITECTURE → "Reminders ring on the phone"). Each occurrence rings before its start and at it ("starts now"); a
reminder's buttons ("Start focus" or "Done", "In 10 min"; on "starts now" only, never on the heads-up before it) are
`reminders/ReminderActions`, reached through Android's
`ReminderActionReceiver` and the Linux desktop's D-Bus notifications (`notifications/FreedesktopNotifications`). The Android
home-screen widget (today's pending todos, each with a circle that marks it done after five seconds to undo, then
tomorrow's) is `widget/TodayWidget` (what it holds, when it is fetched, what waits to be sent) and
`widget/TodayWidgetProvider` (plain RemoteViews, its taps, its alarms and jobs; ARCHITECTURE → "The home-screen
widget"); a receiver never waits there: Android hands an app its broadcasts one at a time; its own words come from `StringsCatalog`, what the system's widget picker shows from Android
resources in the phone's language. Do Not Disturb during focus (Android 10+, off by default: the phone quiet while a
focus phase counts down, whichever device started the session) is `quiet/FocusQuiet` (the sessions' timetable, what the
phone is set to, whose word holds) and `quiet/AndroidQuietMode` (a mode of Kadans' own in the system's settings, never
the phone's main Do Not Disturb; one exact alarm; the notice with "Sound on"; ARCHITECTURE → "Do Not Disturb during
focus"). Sounds (ARCHITECTURE → "Sounds") are `sound/`: `KadansSound` (a
notification asks for one in its data, `sound`), `SoundPreferences` and `RingSettings` (the person's choices: like an
alarm or like a notification, asked once; ring until answered), Android's `KadansChannels` (a sound is its channel's,
fixed when the channel is made: a new sound is a new channel id, never an edit; the ids are repeated in the server's
`FcmPushSender`), Android's `Ringing` (what rings is posted through it: once, or until answered, a minute at most;
a button pressed, Kadans opened or touched is an answer) and the desktop's `DesktopSoundPlayer` (a computer plays them
itself). A focus session's notices (a phase's end, a cycle done) are built by the app from data the server sends
(`pomodoro/PhaseNotice`, Android's `SessionNotices`), never shown by the system: only then do they ring until answered
and through Kadans' own quiet during focus. An open app builds one from its live connection first (`showSessionNotice`,
well ahead of the push) and each is shown once, whichever brings it (`SessionNotices.showOnce`): never post one with
`show` from a new place. Nobody's phone rings like an alarm before they answered the question;
a notification that rings never goes up with `notify` alone, always through `Ringing` (it cancels what it replaces).
A reminder's alarm is set `LocalReminders.AHEAD` of its time and the reminder rings at its second: nothing slow goes
between that second and the ring.
Every session a request brings back goes through `KadansApi.seen`: a new call that returns a session must too.
Whatever makes the phone quiet sets the alarm that ends it in the same step. Share to Kadans (Android: a text or a link
from any app's share sheet, or a selection's "Add to Kadans") opens the new-todo form filled in and saves nothing by
itself: `share/SharedText` (the text read as a title and a description, cleaned and cut: it is another app's, never
trusted), `SharedTodoRoute` and `SharedTodoScreen` (alone on the screen, back to the other app when done, the session and
the paywall first; ARCHITECTURE → "Share to Kadans"). A todo's title holds 500 characters and its description 4,000
(`TodosApi.TITLE_LENGTH`, `DESCRIPTION_LENGTH`, the server's `Todo.Max…`): a form field for either stops there. A bank
statement comes into the budget (Budget → "Import a bank statement"; desktop and Android) read on the device and never
sent: `statement/` (CSV, OFX and camt.053 read as banks write them, pure and tested: a CSV file's columns are guessed
and the person confirms, the standards need no guess; the keys that name a line so an account books it once), `ui/budget/StatementImportViewModel` and `StatementImportScreen` (the file, a CSV file's columns, the
lines to check); only the lines kept go to the server. Never upload the file, never trust its text (plain, cut:
`Statements.note`), and never read an amount through a floating number. A file comes in or goes out (the import,
Settings → "My data") through `files/FilePorts`, the system's own dialog: no storage permission, and what needs it is
not shown where `available` is false (iOS for now). A screen with steps of its own takes Back one step at a time with
`ui/BackSteps` (`OnBackStep`); ARCHITECTURE → "Statements in, data out". The
phone's calendar beside the todos (Android, off by default) is `calendar/PhoneCalendar` (the switch, the permission,
what is shown) and `calendar/AndroidPhoneCalendar` (the system's calendar provider, read-only); `ui/calendar/DayItems`
puts events and todos in one day's list (ARCHITECTURE → "The phone's calendar"). Its events are read when a screen shows
them and go no further: never store one, never send one to the server, never log one. Screens
reload quietly whatever changed what they show (another device, a notification's button, a job, the app back in front):
the server's `data.changed` and `sync/DataChanges`, ARCHITECTURE → "Screens stay in step"; a screen that loads once and
never again is a bug. Whatever listens to a signal does it from the moment it is made: `scope.listen(signals) { }`
(`sync/Listening.kt`), and a screen's view model `dataChanges.reloadOn(viewModelScope, area) { }`; never
`scope.launch { signals.collect { } }`, which subscribes a moment later and loses what was sent meanwhile
(`ListenFromTheStartTest` fails on it). A test never sleeps to let a listener come up, and a test that needs a
private D-Bus bus starts it with `startPrivateBus` (jvmTest), never dbus-java's daemon directly. The desktop app closes to the tray (Linux: a freedesktop
StatusNotifierItem over D-Bus, `tray/StatusNotifierTray`; Windows: AWT's icon with a menu Kadans draws, `tray/WindowsTray`;
elsewhere AWT's tray), runs once: a second start, a
`./gradlew :desktopApp:run` too, shows the running one's window and exits (`desktop/SingleInstance`; quit it from the tray
first), and an installed build opens with the session (`startup/StartAtLogin`, `--background`; a Gradle run never does).
On Linux it types accents with dead keys through Xlib's own input method when the session's (IBus) is not running
(`desktop/LinuxInputMethod`, before AWT starts), and an installed one checks the site daily for a newer version
(`updates/AppUpdates`; it never downloads anything; where apt, dnf or zypper brings it, `desktop/LinuxChannel`, the notice
says so instead of pointing at the download page). It goes through the computer's proxy and trusts the certificate
authorities Windows trusts beside Java's own (`desktop/DesktopNetwork`): a company network blocks the rest.
ARCHITECTURE → "The desktop app: in the tray, once". Every app
reports one version, `kadans.version` in `clients/app/gradle.properties`; a tag `v<that version>` releases the
desktop installers and the Microsoft Store's `.msix` through `.github/workflows/release.yml` (DEPLOYMENT → Releasing the
desktop app); the Store's build (`desktop/Distribution`) leaves updates and the start at sign-in to the Store's package. The same release
is Kadans' signed apt and dnf repository (`tools/release/linux_repos.py`, off until the public key
`clients/app/desktopApp/linux/kadans.asc` exists; `python3 tools/release/test_linux_channels.py <packages>` tries it with
Docker on six distributions; DEPLOYMENT → The Linux update channels): never put its private key anywhere but the
`release` environment, and leave `kadans.sources` unchanged (it is a conffile). With the API running, `KADANS_API_URL=http://localhost:5199 ./gradlew
:shared:jvmTest` also runs the live checks against it (the hub and its `data.changed`, the desktop's reminders; ~2 min, as `smoke`). The app talks to `http://localhost:5199`
(desktop; Android emulator uses `10.0.2.2:5199`) – start the backend first. Plain http works in Android debug builds
only: a release build is https-only and stops without `-Pkadans.apiBaseUrl=https://…` (DEPLOYMENT → Building the apps). `local.properties`
(untracked) points at the
Android SDK. Versions are pinned in `gradle/libs.versions.toml` to the combo the official
KMP-App-Template tests together – bump them as a set, not piecemeal. Gradle stays (Amper is
alpha); revisit when Amper is stable.
