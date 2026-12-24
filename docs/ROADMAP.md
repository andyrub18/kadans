# Kadans – Roadmap

## Phase 0 – Repository & foundation ✅ (2026-08-30)

- [x] New root `Kadans/`, git, `.gitignore`, `Directory.Build.props`, central package management
- [x] API moved to `src/Kadans.Api`, namespaces `Kadans.Api.*`
- [x] `Kadans.SharedKernel` extracted (errors, `ICurrentUserService`, snake_case naming)
- [x] TUnit test project with first recurrence tests (`dotnet test` in MTP mode)
- [x] Dev secrets moved to `dotnet user-secrets`
- [x] Compose Multiplatform client relocated to `clients/app`
- [x] Docs: CLAUDE.md, ARCHITECTURE.md, this file

## Phase 1 – Cheap-now, expensive-later

- [x] `ApplicationUser : IdentityUser` (display name, time zone) – exposed on register/update/me
- [x] Response DTOs for every endpoint (`Contracts/`); entities never leave a service
- [x] `FallbackPolicy = RequireAuthenticatedUser`; `AllowAnonymous` only on auth + docs endpoints
- [x] Route cleanup: `/occurrences` group, `/todos/{id}/cancel|history|remarks`, `Status` no longer client-settable
- [x] Cross-module user navigations/FKs removed (`Todo`, `PomodoroTemplate`, `PomodoroRun` keep a plain `UserId`)
- [x] Migration history reset to a single `Init`
- [x] Module split: `Kadans.Modules.Identity` (`identity` schema) and `Kadans.Modules.Tasks` (`tasks` schema),
      each with its own DbContext and migrations; host only wires `IModule`s. Notifications module comes with Phase 4.

## Phase 2 – Identity flows ✅ (2026-08-30)

- [x] Change password (requires current password); `POST /users/me/sessions/revoke-all`
- [x] Forgot / reset password via email – `IEmailSender` with Resend (prod) and a log sender (dev)
- [x] Email confirmation on register (+ resend); email change with verification to the new address
- [x] `POST /auth/external { provider, idToken }` – Google and Apple ID tokens verified via OIDC discovery
- [x] Refresh tokens hashed at rest; one family per login session; reuse revokes the family
- [x] TOTP MFA: enrol → enable (recovery codes) → login returns an MFA challenge → `/auth/mfa/verify`
- [x] Device registration: `PUT /users/me/devices/{installationId}` (upsert push token), list, delete
- [x] `tools/smoke/identity_flows.py` exercises all of the above against a running API
- [x] Deep links (Phase 6): the API serves localized landing pages for the emailed links and offers a
      `kadans://` link handled on Android (since 2026-11-08 a verified App Link instead, in Phase 8).

Config: `Email:Provider` (`Resend`|`Log`), `Email:From`, `Email:LinkBaseUrl`, secret `Email:Resend:ApiKey`;
`ExternalAuth:Google:Desktop:ClientId` / `:ClientSecret`, `ExternalAuth:Google:WebClientId`,
`ExternalAuth:Google:ClientIds` (extra audiences, e.g. iOS), `ExternalAuth:Apple:ClientIds`.
Security notes: MFA challenge tokens use audience `<Jwt:Audience>:mfa` so the bearer handler rejects them;
`User.RequireUniqueEmail = true`; the `IdentityFlows` migration drops all pre-existing refresh tokens.

## Phase 3 – Recurrence done right ✅ (2026-08-30)

- [x] Timezone on rule; RRULE string + Ical.Net expansion (`SharedKernel/Recurrence`)
- [x] Engine test suite: DST, intervals > 1, BYSETPOS, month-end, exceptions, round-trip
- [x] Rolling horizon: `OccurrencePlanner` (pure, tested) + `OccurrenceGenerator` + `OccurrenceHorizonJob`
      (`Tasks:OccurrenceHorizonDays`, batch cap `Tasks:MaxOccurrencesPerBatch`); creation materializes synchronously
- [x] `Todo.OccurrencesGeneratedThrough` (null = never, MaxValue = bounded rule exhausted); bounded todos auto-complete
- [x] Occurrence overrides on rows: `Status`, `ScheduledAt` vs `OriginalScheduledAt` (identity), reschedule/complete/cancel
      with proper state errors; `PUT /occurrences/{id}/reschedule`; `PUT /todos/{id}/reschedule` = next pending
- [x] Rule change (`PUT /todos/{id}` with `recurrenceRule`) drops untouched future rows the new rule does not produce,
      keeps touched ones, materializes the rest; rule omitted = details only
- [x] `GET /occurrences?from&to` fills the window past the horizon with computed previews (`isPreview`, no id)
- [x] In-memory background queue removed (nothing used it any more)
- [x] `tools/smoke/task_flows.py` exercises all of the above
- [ ] Integration tests with Testcontainers (the smoke script covers the DB paths for now)

## Phase 4 – Scheduler, notifications, real-time ✅ (2026-08-30)

- [x] Quartz.NET hosts the module jobs (`OccurrenceHorizonJob` hourly, `OccurrenceReminderJob` every
      `Tasks:ReminderIntervalSeconds`); each module registers its own jobs via `AddQuartz` (additive)
- [x] `TodoOccurrence.NotifyAt` (= scheduled − lead, null when off) is what the reminder job scans; `NotifiedAt`
      makes delivery once-only; reschedule re-arms; lead/enabled changes refresh pending rows; stale ones are skipped
- [x] `Kadans.Modules.Notifications` (`notifications` schema): notification log + `GET /notifications`,
      `/unread-count`, `PUT /{id}/read`, `/read-all`; `INotificationDispatcher` = store → SignalR → push
- [x] SignalR hub at `/hubs/kadans` (JWT via `?access_token=`); events `notification`, `pomodoro.run.changed`
      (every pomodoro mutation is broadcast to all of the user's devices)
- [x] Push: `IPushSender` – FCM (`Push:Provider=Fcm`, service-account JSON) or log sender in dev; dead tokens
      are removed from the device via `IDevicePushTargets`
- [x] Cross-module contracts in SharedKernel: `IUserDirectory`, `IDevicePushTargets` (implemented by Identity),
      `INotificationDispatcher`, `IRealtimePublisher` (implemented by Notifications)
- [x] `tools/smoke/notification_flows.py`
- [x] Desktop OS notifications done in Phase 6 (hub connection → notify-send / tray balloon); Web Push
      only if a web client ever appears

## Phase 5 – Pomodoro model ✅ (2026-08-30)

- [x] `PomodoroRun` is a domain state machine: `PhaseEndsAt` while active (clients count down to it),
      `PausedRemaining` while paused, resume re-anchors; pause after the deadline freezes zero
- [x] Auto-advance opt-in per run (`POST …/pomodoro/start?autoAdvance=true`): `PomodoroAutoAdvanceJob`
      (replaced in Phase 8 by `PomodoroDeadlineWatcher` + `PomodoroAutoAdvancer`, same stepping rules)
      steps overdue runs on their own schedule (not job time), broadcasts and sends a
      `pomodoro.phase.completed` notification ("Break — 5 min" / "Pomodoro complete")
- [x] `GET /todos/{id}/pomodoro/runs` (history) and `GET /pomodoro/stats?from&to`
      (focus/break minutes + run counts, per day in the user's time zone)
- [x] `tools/smoke/pomodoro_flows.py`

## Phase 6 – Client

- [x] Re-scaffold `clients/app` in the current JetBrains template structure: `shared` KMP library
      (all UI, AGP 9 `androidMultiplatformLibrary`) + thin `androidApp` / `desktopApp` / `iosApp`
      launchers; package `app.kadans`, Kotlin 2.4.10 / Compose MP 1.11.1 / AGP 9.1 / Gradle 9.6.1;
      Ktor + kotlinx-serialization + Koin + navigation in the catalog. Gradle kept over Amper
      (alpha; ecosystem/IDE risk) – migrating a young Gradle project later is cheap.
- [x] API client (Ktor): typed DTOs for every contract, bearer + refresh-token rotation on 401,
      ProblemDetails → typed `KadansApiException`; MockEngine tests + env-gated live smoke (`KADANS_API_URL`)
- [x] Auth flow: login → MFA code → register, session persisted via `SettingsTokenStore`
      (multiplatform-settings; sealed by the device since 2026-11-17, `SealedTokenStore`: Phase 8), Koin DI; first Home
      screen (next-7-days occurrences + todo list, refresh/sign-out)
- [x] Navigation 3 (stable, multiplatform: androidx `navigation3-runtime` 1.1.1 + JetBrains
      `navigation3-ui`): owned back stack + `NavDisplay`, replacing navigation-compose 2.x
- [x] Light/dark theme following the system on all platforms (`KadansTheme`, M3 baseline
      schemes; the Kadans palette took their place on 2026-11-24: Phase 8, "The look")
- [x] Create-todo screen (one-time + recurring: frequency/interval/count, M3 date & time pickers;
      wall-clock picks are converted to instants in the user's zone and the zone rides on the rule)
- [x] Todo detail: pending/history occurrences with complete/skip, cancel todo, entry to the focus session
- [x] Pomodoro countdown bound to `phaseEndsAt` (server-authoritative: ticks to the deadline while
      active, shows the frozen remainder while paused; pause/resume/skip/end; auto-attaches a
      Classic 25+5+25 template when the todo has none)
- [x] First manual test feedback (owner, 2026-08-31): sessions are cyclic ("Start another cycle"
      after completion; re-entering a finished session no longer sticks and never auto-starts),
      "N times a day" via a times list (BYHOUR list, same-minute constraint surfaced in the UI),
      interval as a stepper reading "Every 2 days", all six frequencies exposed (hourly water
      plans work)
- [x] Server-side loop mode: `?loop=true` repeats the cycle (fresh lap phases, so history and
      stats count every one) until `PUT …/finish` completes the session; auto-advance loops too
      and notifies with the lap number. Client: loop on by default, hands-free optional, lap-aware
      countdown, "Finish session" vs "Discard". Default template fixed to the real pomodoro
      (4×25/5 with a 30-minute long break).
- [x] Pomodoro cycle management: template update/delete endpoints; client Templates screen
      (create/edit/delete phases) reachable from Home; per-todo cycle picker on the detail screen
- [x] Recurring end choice in the client: Never / after a number of times / on a date (inclusive
      end-of-day `until` in the user's zone — the backend supported until XOR count all along)
- [x] Trilingual (en / fr / ht Kreyòl Ayisyen): client `StringsCatalog` data class (a missing
      translation is a compile error) with `LocalStrings`; in-app picker (Login chips, Home cycle
      button), persisted, first run follows the device language; API errors localized by
      `errorCode` with server-detail fallback. Server: `PreferredLanguage` on the user (synced on
      switch; since Phase 8 also at sign-up and at every start) drives localized emails and localized
      reminder/pomodoro notifications.
      Server-side error and validation texts followed in Phase 8.
- [x] Occurrence calendar (month grid, Monday-first, dots for pending/planned/done, day detail);
      edit-todo & move-occurrence UI; settings screen (profile, language, password, TOTP MFA
      enrol/disable/recovery codes, sign out everywhere)
- [x] SignalR connection (`/hubs/kadans`): hand-rolled JSON hub protocol over Ktor websockets,
      reconnect with backoff; live `pomodoro.run.changed` adoption + notification snackbars;
      hub payloads now serialize enums as strings to match the REST contract
- [x] Instant hands-free cadence: the watching client advances the phase itself the moment it
      runs out (domain steps on the schedule, so the cadence never drifts); the job (5s) only
      covers runs nobody is watching, and every hands-free advance dispatches a notification
- [x] Desktop background mode: OS notifications (notify-send / tray balloon + beep) for every
      pushed notification; closing the window hides to the system tray and keeps counting
      (guarded: quits normally when the desktop has no tray support)
- [x] Android FCM: google-services wired (plugin applied only when the gitignored json exists),
      channel + foreground handler + POST_NOTIFICATIONS prompt; every sign-in upserts the device
      with its push token. iOS push deferred (needs Mac + Apple Developer account).
- [x] Password reset end-to-end: localized HTML landing pages for the emailed links (the reset
      link used to 404), in-app Forgot/Reset screens, and a kadans:// deep link on Android;
      client CI workflow (jvmTest + desktop + Android assemble) on clients/** changes
- [x] Client CI job: `.github/workflows/client.yml` (jvmTest + desktop + Android assemble) on `clients/**`;
      backend CI (`ci.yml`) ignores `clients/**`. Since 2026-11-16 it first compiles the shared code against common
      Kotlin alone (`:shared:compileCommonMainKotlinMetadata`): the iPhone target is not built on Linux, and a call
      that exists on the JVM and Android only passed everything else (found with the statement import: a regex
      option, caught before it was pushed).

## Phase 7 – Budget module

- [x] Backend (`Kadans.Modules.Budget`, `budget` schema): `Money` value object (currencies never
      mix implicitly — HTG, USD, EUR, CAD, DOP, MXN), accounts (computed balances), income/expense
      categories, transactions incl. transfers — a cross-currency transfer carries the received
      amount (that pair IS the rate, for that date), monthly category limits, `/budget/summary`
      per month in the user's time zone
- [x] Base currency per user + indicative per-currency rates (1 unit = X base, refreshable daily):
      estimates and transfer pre-fill only, stored amounts never move; the combined estimate
      excludes and reports currencies without a rate instead of guessing
- [x] Recurring transactions on the shared recurrence engine (`RecurrenceSchedule`): a Quartz job
      materializes due rules into real transactions (salary lands on the 1st with no client
      running); exhausted rules self-deactivate
- [x] Daily exchange rate as a user parameter (`/budget/exchange-rate`): pre-fills cross-currency
      transfers and powers the "everything in HTG, at your rate" estimate in the summary —
      stored amounts never move
- [x] Client: Budget screen (month pager, at-your-rate card, accounts & balances, category
      spend-vs-limit bars, recurring list with pause/delete, recent movements) and an Add screen
      (income/expense/transfer with rate pre-fill, repeat switch on the recurrence engine),
      trilingual like everything else

## Phase 8 – V1: screens first, then release hardening (public in both stores since 2026-12-23)

Every feature phase is done. Order agreed 2026-09-17: what the owner sees and feels comes first,
installing on real devices second, hosting last.

1. Screens and feel

- [x] Connect with Google in the clients. Android: Credential Manager (`GetSignInWithGoogleOption`, the
      server's Web client id as `serverClientId`) → `POST /auth/external`. Desktop: loopback OAuth with
      PKCE in the system browser → `POST /auth/external/google/code`, where the **server** trades the code
      for the ID token, so the Desktop client's secret never ships in the app. `GET /auth/providers`
      (anonymous, ids only) tells the clients what is configured; the button exists only when it can work
      and re-asks when the server address changes. iOS deferred with the rest of iOS. New
      `tests/Kadans.Identity.Tests` (first Identity unit tests). Code-complete and tested against fakes and
      Google's real refusal of a junk code. The owner's OAuth clients exist (Web and Android done 2026-10-21,
      OWNER-CHECKLIST → Google Sign-In); the real end-to-end run on Android passed on the owner's phone
      (2026-10-26). The button is drawn as Google's branding guidelines ask (`ui/auth/GoogleSignInButton`):
      the standard four-colour G, Google's light or dark fill, stroke and text colours by the theme, 40 dp
      pill; its words wrap rather than being cut on a narrow screen or with large system text.
- [x] Pomodoro notifications arrived a few seconds late – fixed server-side, measured by the smoke script:
      phase change visible 59 ms after the deadline, notification created 26 ms after it (before: up to 5 s).
      (1) `PomodoroDeadlineWatcher` (a hosted service) replaced the 5 s Quartz poll: it sleeps until the exact
      moment the nearest hands-free phase ends and is pulsed awake whenever a run starts, resumes or advances;
      `Tasks:PomodoroAutoAdvanceSeconds` is now only its longest sleep. (2) `PomodoroRun` got Postgres `xmin`
      as row version: a watching client and the watcher both advance at the deadline, exactly one wins, so
      there is one notification and a looping run never gets its lap appended twice (that race existed
      before, the poll just made it rare). (3) Push left the request path: `NotificationDispatcher` stores,
      publishes to the hub and queues; `PushWorker` calls FCM in the background.
      Still there: FCM's own delivery delay to a phone (1–3 s, more in Doze).
- [ ] Optional, only if the phone still feels late: schedule a local exact alarm on Android for the
      current phase end, and dedupe the pushed notification.
- [x] Recurring "ends on" is a date **and an optional time**: the create-todo form shows "Last time at"
      next to the date, defaulting to "End of the day" (23:59 in the user's zone, what daily-and-slower
      rules want); picking a time ends the rule at that exact, inclusive moment ("every 2 hours until
      Friday 18:00"), and an end before the first occurrence is refused. No server change – `until` was
      always an instant. Budget recurring rules keep a plain end date: money rules are day-granular.
- [x] Notification centre: a 🔔 with an unread badge on Home (`/notifications/unread-count`, bumped live by
      the hub) opens the list of everything the server sent (reminders, phase changes), newest first,
      paged. Unread rows are highlighted; tapping one marks it read and opens its todo (`data.todoId`);
      "Mark all read" in one call. Reads are optimistic and resync from the server if the call fails;
      a notification arriving while the list is open lands on top, once.
- [x] Focus stats screen (Home → Stats): 7 / 30 / 90 days, tiles for focus and break time, sessions
      completed and ended early, daily average (idle days included) and best day, then one bar per
      calendar day in the account's time zone with idle days shown as gaps in the bars, not in the dates.
      Todo detail lists the five latest focus sessions (status, laps, focus minutes actually completed).
      Found on the way: `StringsCatalog` hit the JVM's 255-parameter limit (compiles, then
      `ClassFormatError` at startup). New areas use nested string groups (`FocusStatsStrings`); a size
      guard test fails with instructions before the wall.
- [x] Settings → **Email**: the address with its confirmed / not confirmed state, "send the confirmation link
      again", and an email change (a link goes to the new address; nothing changes until it is opened).
      Settings → **Devices**: every install signed in to the account with platform, push on/off and last
      seen, this device first; any other device can be removed. Building it exposed a dead server flow –
      see the known-bugs table – now fixed: the emailed link opens an anonymous, localized page
      (`GET /auth/confirm-email-change`), a second click is harmless, the token only works for the address
      it was sent to, and the previous address is told about the change.
- [x] Server error and validation texts speak en / fr / ht. The client sends its in-app language as
      `Accept-Language` on every call (so it works on the anonymous register and login screens too); the
      server words `detail` and every validation `message` in that language at the HTTP boundary, while
      `errorCode` and each entry's `code` stay the contract. Three layers in `ErrorTexts`: the exact English
      sentence, else one sentence per error type (for messages that carry an id), else English. ASP.NET
      Identity's password and username rules go through `LocalizedIdentityErrorDescriber`, which keeps their
      numbers and names. Guards: every error type must have its sentence, every Identity message must be
      translated, and a scan of `src/` fails the build on a static message without a translation (97 today).
      The Kreyòl wording is a first pass and wants the owner's native review.
- [x] Layout nits: Budget migrations moved to `Persistence/Migrations/` like every other module (EF keys
      migrations by id, so the move is invisible to the database) and the Budget project sits in the
      `src/modules` solution folder.

2. Before installing on your own devices

- [x] The logo, 2026-10-09: a clock dial whose four hands spell K (the owner's idea; chosen among five candidates).
      Every file comes from `branding/generate.py` (branding/README.md): the Android launcher icon with Android 13's
      themed version, the notification icon, the Play Store icon, the desktop's window, tray and packaged icons, and
      the splash, the hands winding into the K in one second (Android 12+ in the system splash, the desktop in the
      app). Checked on an Android 15 emulator: the icon, the splash frame by frame, the notification.
- [x] Every rule part the server takes, in the todo form, 2026-10-09 (found testing the desktop app: "Monday to Friday"
      could not be made, though the API always could). Weekly: the seven days as one row of toggles (the budget's
      recurring form uses the same picker now). Monthly: by date (a grid of 1–31 and "Last day": BYMONTHDAY) or by day of
      the week ("the first … fifth / last" Monday … Sunday, day, weekday or weekend day: BYDAY + BYSETPOS). Yearly: the
      months (BYMONTH), then either. Several times a day from daily to yearly (BYHOUR × BYMINUTE). Every picker starts
      from the date picked, so a rule left alone falls on it; the last choice stays. The rule starts on the first day it
      falls on from the date picked, as RFC 5545 wants ("First time: Fri 2026-10-30" says so when it moves), and one
      that falls on no day in ten years is not sent. ARCHITECTURE → Recurrence. The form and the todo screen read the
      rule in words ("Every month · the last weekday · 18:00", in each language; a rule with parts the app does not
      word, made through the API, still shows its RRULE), and the occurrences in the device's time ("Mon 2026-10-12
      06:30" instead of a UTC instant). Checked against a local API: ten rule shapes, each on the dates worked out by
      hand. On the way: the French interval sentence agrees with its
      unit ("Toutes les 2 semaines"; whole phrases in a `RepeatStrings` group, which also frees 13 slots of the flat
      catalog), an end exactly ten years after the start is no longer offered (the server refused it), and the
      "Ends" chips wrap on narrow phones instead of squeezing the last one.
- [x] Secure token storage, 2026-11-17 (ARCHITECTURE → "The session, sealed on the device"): the app's settings no
      longer hold the sign-in tokens but what the device made of them, which opens on that device, for that person,
      and nowhere else. Android seals with a key in its Keystore, Windows with its own data protection, a Linux
      desktop with a key its keyring keeps (GNOME Keyring, KWallet, KeePassXC). A session an earlier version left in
      the clear is sealed at the first start: the update signs nobody out. Nothing of Kadans goes into a phone's
      backup any more, to the cloud or to a new phone: it carried the session and the id the phone registered for
      push. A Linux keyring left locked: the sign-in screen says so and offers "Retry"; nothing is written in the
      clear meanwhile. `SettingsTokenStore` is gone (`SealedTokenStore`, `Sealer`).
      Checked: the app's tests (538: the store's rules, the keyring against a stand-in and against GNOME Keyring
      itself run privately), the app's own wiring on Linux against a private keyring and a local API, and on the
      emulator (Android 15) the sign-in, a restart, a 1.1.1 session carried over, a sealed value tampered with, the
      background job with the app killed, and Android refusing both kinds of backup. Windows' part is tested on a
      real Windows by the release workflow. Not checked: Windows by hand, KWallet, KeePassXC, a phone whose Keystore
      fails.
      - [ ] By the owner, with the next builds: install them over the ones you use (the phone from Play's test
        track, the computer's .deb, Windows' .msi or the Store's): each should open signed in, without asking. On
        Linux, Passwords and Keys then shows "Kadans" in the Login keyring.
      - [ ] With the Mac build and the iPhone app (each needs a Mac): their Keychain. Until then the session stays in
        the settings there, and neither is released.
- [x] Android release build: bundles for Google Play are signed with the owner's upload key, configured outside the
      repo, and every app reports `kadans.version` (DEPLOYMENT → Building the apps; done with the store work, 1.0.0).
- [ ] iOS: builds only on a Mac, push deferred – V1 is realistically Android + desktop
- [x] The desktop app stays in the tray on Linux, 2026-10-09 (found testing on Pop!_OS 24.04: closing the window quit
      Kadans, so nothing rang until it was opened again). COSMIC shows only the freedesktop tray (StatusNotifierItem
      over D-Bus); AWT's tray speaks only XEmbed, so the app saw no tray and quit on close by design. Now
      `tray/StatusNotifierTray` publishes the icon and its menu (Open Kadans / Quit, in the app's language) with
      dbus-java, registering again when the panel restarts; AWT's tray stays for Windows, macOS and XEmbed desktops.
      Kadans runs once per user (`desktop/SingleInstance`): a second start shows the running window instead of a
      second copy ringing every reminder twice. The installed app: the runtime gets the two modules D-Bus needs, the
      window's X11 class matches its launcher (dock icon), and it sits under Office in the menu. On Windows and macOS
      the notification balloons no longer add a second tray icon. ARCHITECTURE → "The desktop app: in the tray, once".
- [x] Kadans opens with the session, 2026-10-09, hidden in the tray, so reminders ring after a restart without opening
      it. Installed builds only; on from the first run, with a switch in Settings → This computer. Linux: an XDG
      autostart entry (checked on COSMIC); Windows: the Run key (not run on Windows yet); macOS: with the Mac build.
      ARCHITECTURE → "The desktop app: in the tray, once".
- [x] Editing a todo's rule, 2026-10-10: the edit screen shows a recurring todo's rule as the create form would make it
      (days, dates, positions, months, times, the end) and sends it only once it is changed. It starts from the next
      occurrence nobody moved, at its first time still ahead (a rule with 08:00, 14:00 and 20:00 edited at 15:00 starts at
      20:00 that day, which is kept); a counted rule keeps the times it had left, which the server now reads from the
      rule (`remaining` on `GET /todos/{id}`: past rows are not counted, retention removes them). The server keeps every
      occurrence someone moved, completed or annotated and regenerates the rest, so a moved one can sit beside the new
      rule's on its day (the owner's choice; the screen says so). A rule made through the API with parts the form cannot
      show says it would be replaced. The rule is shown and sent in its own time zone, not the device's: a phone on a
      trip edits "07:00 in Port-au-Prince" without moving it (CI runs in UTC and caught the first version). On the way: the create form no longer sends a start already gone (a one-time todo
      for a past time says so; a rule with several times set up in the afternoon starts at the next one), and every
      change made on a device fetches its reminders at once, without waiting for the hub's signal (`remindersChanged`).
      Checked against a local API: an edit as the app makes it keeps the moved occurrence, drops the old times and
      creates the new ones.
- [x] The splash, held, 2026-10-10 (the owner found it too quick: the logo "appears but disappears fast"). The hands
      still wind for one second; then the K is held 0.7 s and the splash fades in 0.3 s (`KadansMark.HOLD_MS`,
      `FADE_MS`), on the desktop (`SplashOver`), on Android 12+ (the system splash, held by `MainActivity`) and now
      before Android 12 too, whose still K used to vanish the moment the app drew: the app keeps it as long, then
      fades. The splash takes clicks and taps meanwhile, so none lands on the app beneath it. On the way, a bug since
      the logo: Android gives the icon animation's start in wall-clock time, which `MainActivity` read as uptime, so the
      splash was always held a fixed time after the app was ready (a slow start showed it for 4 s); it now counts from
      the animation's start, and a start slower than the splash is not padded. Checked offscreen on the desktop (the
      timing, clicks swallowed until the fade ends) and on the Android 15 emulator with a timing probe (warm starts end
      at 2.0 s, a 1.9 s cold start fades at once). Before Android 12: offscreen only (no image for it here).
- [x] The moment to begin, 2026-10-12 (the owner, after testing the Pomodoro: reminded 15 minutes before, then nothing
      at the start, and the task never "begins"; the owner chose: never an automatic start, but the start itself
      announced and one tap away). Three parts, ARCHITECTURE → "Reminders ring on the phone" and Pomodoro:
      - "Starts now" at the start, besides the lead's reminder (a zero lead is the start alone), on every channel (the
        job, the window, the push, the bell); none for a todo whose focus session runs. Migration `ReminderAtStart`.
      - A reminder's buttons: "Start focus" (a focus todo) or "Done", and "In 10 min". Android's notification actions;
        the Linux desktop's freedesktop notifications (buttons, and a click opening the todo, which notify-send could
        not); on Windows and macOS a click on the balloon opens the todo.
      - A session is for an occurrence; one that completes asks "Done with ...?" while it is pending.
      Checked: the server's tests and smokes (`notification_flows.py`: "starts now" 2 s after the start, none during a
      session; `reminder_flows.py`: the window's two reminders, the check by time), on a test instance with its own
      database; the apps' tests (the D-Bus side against a stand-in notification server on a private bus); and on the
      Android 15 emulator against that instance: the reminder rang a second after its time with its buttons, "Start
      focus" started a hands-free session for that occurrence and the notice replaced the reminder, no "starts now"
      during it (phone and server), "Done" completed the occurrence, an untouched reminder became "Starts now" a second
      after the start, and "In 10 min" quieted the start and rang ten minutes later, read afresh ("Started at ..."). Not yet seen by hand: the buttons
      on COSMIC (it reports "actions"; the protocol is checked against the stand-in), the balloon click on Windows.
- [x] Notes on occurrences, 2026-10-15 (the owner's desktop test: remarks could not be tested, the app had no screen for
      them; the owner chose: a todo's text is its description, a note belongs to one occurrence). Each occurrence on the
      todo's screen, its history too, shows its note and offers "Add a note" / "Edit the note": a dialog that stays open
      until the server has it (the text is kept when offline). The server refuses a note over 4,000 characters (it used
      to fail in the database) and a note no longer tells phones their reminders changed. The todo-level remarks, which
      nothing showed, are gone (two endpoints, the `todo_remarks` table, empty in the dev database). On the way: on a
      narrow phone the focus switches' labels ran under their switches; they wrap now. Checked: the server's and the
      app's tests, `task_flows.py` (a note on a done occurrence, trimmed; 4,001 characters refused; none removes it; the
      old route gone), `reminder_flows.py` (a note signals nothing), `deletion_flows.py`, on a test instance with its
      own database; the screen rendered offscreen at 360 and 480 dp.
- [x] The budget, corrected and recurring transfers, 2026-10-16 (the owner's desktop test: a movement could not be
      modified, and "save 100 USD from my salary account every month" could not be set up). A movement of the month
      opens on a tap to correct it: amounts, day, category, note, and its account or a transfer's destination (an
      expense put on the wrong account), never its kind; the day left as it was keeps its time; deleting asks first
      (it used to go at one tap, from the list). The month's list is the month on screen, in the account's time zone
      as its totals are (it was the last 30 movements whatever the month, under "This month"), with "Show more", and
      each one says its accounts and category. A recurring rule can be a transfer; between two currencies it books the
      same received amount each time, said under the field. A recurring rule opens to change what its next bookings
      carry, or to delete it (asked first). Server: `GET /budget/transactions/{id}`; `PUT` takes the accounts; one set
      of rules for every movement (`Transaction.Check`); a note over 1,000 characters is refused (it failed in the
      database); pausing a recurring exchange sends its received amount. Amounts keep together on a line (no-break
      spaces: "Net: 2" over "500.00" before). Checked: the server's and the app's tests, `budget_flows.py` (moving
      an expense, a transfer's new destination in dollars, recurring transfers booked by the job in gourdes and into
      dollars, an archived account's old movement fixed but nothing moved onto one) on a test instance with its own
      database; the screens rendered offscreen at 360 dp in English and French.
- [x] Money repeats as todos do, 2026-10-16 (the owner: a salary "every 15 and 30 of the month" could be set on a
      todo, not in the budget, though both run on one engine). The movement form's repeat is now the todo's rule
      builder (`RepeatSection`, cut out of `WhenSection`): several days of the month and "Last day", "the second
      Friday" / "the last weekday", months of the year, with the rule in words under it ("Every month · on days 15, 30",
      no time: money moves on a day). Daily to yearly only, one time a day. The server's `BudgetRecurrence` takes
      `bySetPos` and `byMonth` too, and a rule's response its frequency, interval, count and end, so the budget's
      recurring list says each rule in words with its next date. A day some month lacks falls on its last day (the
      owner: only the 29th, 30th and 31st are a problem): "the 15th and the 30th" pays on 28 February, sent as
      BYMONTHDAY=15,28,29,30;BYSETPOS=1,-1 (`LateMonthDays`; the owner's idea of "last day − 1, − 2" would give the 29th
      in April), said under the days ("Months with no day 30 have it on their last day") and in the words ("on days 15,
      30 (or the last day of a shorter month)"), read back by the edit form; todos too. Business days are left aside, as
      the owner asked. A repeating movement's date reads "First on". Checked: the server's and the app's tests (the
      engine on 15/30, 29/31 and 15/30/last, leap years too; every set of days from 1, 15, 27–31 and the last day in
      months of 28 to 31 days against RFC 5545's rules; the last Friday of March and June), `budget_flows.py` (the job
      books the 15ths and 30ths gone by; the last-Friday rule's next date) on a test instance with its own database;
      the movement and todo forms and the budget rendered offscreen at 360 dp.
- [x] Category limits with periods and alerts, 2026-10-17 (the owner: "how does it compute, since it's multicurrency?" It
      did not: a limit had one currency, spending in another was left out, and setting a limit from a dollar row
      silently replaced the gourde one). The owner chose: one limit per category, in a currency fixed when set (another
      means removing it), by the week (from Monday), the month or the year (from 1 January); spending in other
      currencies at the person's rates, an estimate, a currency without a rate left out and said; an alert at 80%
      (fixed) and at 100%, the percent shown. Server: `CategoryBudget` gets `Period` and the alerts sent
      (migration `CategoryLimitPeriods`: `monthly_limit` renamed `amount`, existing limits monthly);
      `CategoryLimitAlerts` after each expense (recorded, edited, booked by a rule), once per level per period;
      `/budget/summary` gives `limits` in the period the month shows. App: the Categories section lists every expense
      category (a limit can be set before anything is spent), each limited one with its bar (amber from 80%, red at
      100%), percent and period, what was priced and what was left out; tapping one opens its limit (amount, currency
      on creation, period, remove). The alert opens the budget from the notification list, a push (shown by the app or
      the system) and the desktop's notification list. Checked: the server's tests (periods in Port-au-Prince across a
      DST change, conversion both ways through the base, whole percents, alerts once per level and period, afresh after
      a change, the wording in English and French), the app's, `budget_flows.py` (a weekly HTG limit reached with
      dollars at the rate, the 80% and 100% alerts once each, euros without a rate left out, the currency kept, a
      changed limit alerting afresh); the screen and both dialogs rendered offscreen at 360 dp.
- [x] Accents on the Linux desktop, 2026-10-18 (the owner, after deploying: "I can't type characters with accents";
      French and Kreyòl need è, à, ê, ò). Their keyboard is US International (AltGr): è and ê come from dead keys, which
      Java combines only through the X input method XMODIFIERS names, `@im=ibus`, and COSMIC does not start IBus. Shown
      on their X display with a probe: with `@im=ibus` no input method opens; with Xlib's own, AltGr+6 then e gives ê,
      AltGr+` then e gives è, AltGr+e gives é. `LinuxInputMethod` now runs Kadans with Xlib's own input method when the
      named one does not open (a running IBus or Fcitx is kept), before AWT starts; the packaged app allows the native
      calls (`--enable-native-access`). Checked: the app's tests (the choice; on a desktop, Xlib's own opens and a server
      nobody runs does not), the packaged `.deb`'s code switching with the owner's settings. Typing in the app: the owner.
      Before the stores (the owner's question: other platforms, other keyboards): Windows and macOS never run it; other
      layouts' dead keys and the Compose key go through the same built-in input method. One gap closed: at sign-in Kadans
      can start before IBus or Fcitx, and would have done without them until it quit (someone typing Chinese through
      IBus); a start at sign-in now waits for the session's input method up to 15 s first.
- [x] The phone test, 2026-10-26, against production (a debug build made for it, OWNER-CHECKLIST → Testing on a real
      Android phone). Google sign-in works on the phone. Two findings:
      - The reminder 5 minutes before carried "Start focus" and "In 10 min": a slip of the finger started the session
        early, and either button quieted the "starts now" ("In 10 min" even rang after the start). The owner agreed: the
        heads-up only informs (a tap opens the todo), the buttons come with "starts now" (ARCHITECTURE → "A reminder's
        buttons"), on Android and the Linux desktop.
      - "Done" in that notification, then the app: the todo still said pending, and "Complete" answered "already
        completed" ("this inconsistency is real bad"). Screens loaded once and never again, on every device. Now the
        server says what changed (`data.changed`: todos, budget, the recurring job's bookings too), the app reloads
        quietly on it, on a reconnect, back in front and after its own notification buttons, and "Complete" or "Skip"
        on one already so shows it so (ARCHITECTURE → "Screens stay in step"). Checked: the server's and the app's tests,
        the live hub check, `task_flows.py` and `budget_flows.py`, a recurring booking reaching the hub by itself. Needs
        a deploy (the server's signal) and the new app; then the owner's sync test, phone and desktop side by side.
- [x] A forgotten focus session (2026-10-31, the owner's question: a looping session left on, and the todo's next
      occurrence arrives). It used to keep going for 12 hours: the next occurrence rang nothing, stayed pending
      unmentioned, a session for it was refused, and the stats counted focus nobody did. Now a session ends when the
      next occurrence starts, which rings as usual, and a phase left at 0:00 counts up to its timer when nobody
      finishes. The owner's design for the loop, after trying both ways: a hands-free cycle waits at its end, its
      notification asks for another, with "Another cycle" and "Done" (finish, and mark the occurrence done) on Android
      and the Linux desktop; with neither, the session counts nothing more and the occurrence is never marked done on a
      guess (ARCHITECTURE → Pomodoro). Pomodoro notifications open the session on Android. Checked: the server's and the
      app's tests, `pomodoro_flows.py` (both rules end to end), `notification_flows.py`, `reminder_flows.py`,
      `task_flows.py`, the app's live checks. Needs a deploy and the new apps.
- [ ] Android after the desktop test (2026-10-09): what each change means for the phone app.
      - Shared code, in the Android app as soon as merged; to look at on a phone: the rule builder (#69: the day, date and
        month grids, "by day of the week", several times a day), the rule in words, occurrences in local time, French
        "Toutes les", the ten-year end, the wrapping "Ends" chips and the budget's day picker; then the budget form's
        limits (the count, the date pickers, amounts kept to two decimals, and the number keyboard, which only a phone
        shows) and the date and time fields opened by a tap, with a calendar or a clock instead of "Choisir" (both after
        #69 and #70, which were merged before them); then editing a todo's rule and the reminders fetched at once after a
        change on the phone. So far only rendered offscreen at 360 dp.
      - Desktop only, already covered on Android: the tray and closing to it (#70; the phone rings from its exact alarm
        with the app closed, #65), one instance (Android runs one by itself), the notification balloons, and opening with
        the session (the phone puts the alarm back after a reboot: #65's boot receiver).
      - Done on both: the splash held 0.7 s with the K, then faded (above). To look at on a phone before Android 12: the
        still K handed from the window to the app without a jump, and the status bar over it.
      - The moment to begin (above): checked on the emulator; to look at on a real phone, the buttons on the lock screen
        and in a heads-up, and "Start focus" with the app killed.
      - Notes on occurrences (above): writing one with the phone's keyboard, and the dialog over it.
      - The budget corrected (above): a movement opened from the list, the rule dialog over the keyboard.
      - Money repeats as todos do (above): the month's grid in the movement form on a narrow phone.
      - Category limits (above): a limit alert as a push, app open and closed, and its tap opening the budget.

3. Hosting – code side done, the rest is the owner's (docs/DEPLOYMENT.md)

- [x] Container image (`Dockerfile`, non-root, port 8080, trusts the proxy's forwarded headers) and
      `deploy/`: Docker Compose with Caddy (automatic HTTPS), the API, Postgres 17 and a nightly dump
      with two weeks kept. Verified by running the image against an empty throwaway database.
- [x] Production logging: `appsettings.json` has a Serilog console sink (the file only had the
      Microsoft `Logging` section, which Serilog ignores – production would have logged nothing).
- [x] Production settings that only existed in the Development file: `Jwt:Issuer`, `Jwt:Audience` and the
      token lifetimes (without them a production host issues tokens nobody can validate). Refresh tokens
      last 30 days in production, 7 in dev.
- [x] Migrations at deploy time: `Database:MigrateOnStartup` (on in the image, off in dev) applies every
      module's pending migrations as the single instance starts, before the admin seeding.
- [x] Fail fast: outside Development the API refuses to start on an incomplete configuration and lists
      everything missing at once (`ProductionConfiguration`, unit-tested in `tests/Kadans.Api.Tests`).
- [x] `/health/live` and `/health/ready` (Postgres round trip), anonymous.
- [x] Release builds talk to production: `-Pkadans.apiBaseUrl=https://api.<domain>` is baked in at build
      time (typed address → built-for address → dev default). The client code hardcodes no domain.
- [x] CI builds the image on every backend change (not pushed anywhere).
- [x] Owner: domain `kadansplanning.com`, Resend domain verified, a server, DNS `api` → it.
- [x] `deploy/.env.example` filled in for `api.kadansplanning.com` (domain, sender, public Google ids);
      DEPLOYMENT.md creates `.env` with secrets generated on the server and covers Cloudflare DNS (the
      `api` record must be DNS only). The config guard also refuses a Firebase key path that is not a
      file (Docker mounts a missing file as an empty directory).
- [x] First start on the server surfaced three problems, all fixed: the guide's `chmod 600` locked the API
      (uid/gid 1654) out of the Firebase key – now `chown $USER:1654` + `640`, and the config guard names an
      unreadable key; Data Protection keys lived inside the container, so every update would have broken
      the emailed links already sent – now in `identity.data_protection_keys`, encrypted under a key derived
      from `Jwt:Key`; Npgsql's Kerberos probe logged a scary `libgssapi_krb5` line – `GSS Encryption
      Mode=Disable` in the compose connection string. Rehearsed on a local copy of the server setup: a
      confirmation link sent before a container rebuild still works after it.
- [x] Owner: `api` record DNS only, `deploy/.env` on the server, first start – see OWNER-CHECKLIST →
      Domain and hosting. Live at `https://api.kadansplanning.com`; next, the phone test against it
      (OWNER-CHECKLIST → Testing on a real Android phone).
- [x] Android release builds speak https only (2026-10-31): a network security config refuses plain http to every
      host and trusts only the system's certificate authorities; debug builds keep http for the API on a laptop
      (`src/debug/res/xml`). A release build without an https `-Pkadans.apiBaseUrl` stops before building: it would
      have talked to the emulator's http address and reached nothing (DEPLOYMENT → Building the apps). Checked in the
      built files: the release APK and the Play bundle refuse http, the debug APK allows it.
- [x] Dates people read, and their clock (2026-11-04, found taking the store screenshots: Home listed
      `2026-11-04T03:15:00Z`, the other screens ISO dates). One formatter for every screen (`ui/Dates`): Home grouped
      under "Today", "Tomorrow", "Thursday, November 5" with each time on the device's wall clock; occurrences "Today ·
      9:00 PM", "Thu, Nov 5 · 21:00"; the calendar's day, forms, budget movements, stats, notifications and devices
      written out in en/fr/ht ("jeudi 5 novembre", "jedi 5 novanm", "1er"), the year only when it is not this one.
      Settings → Time format: 12-hour ("9:00 PM") or 24-hour ("21:00"), kept on the account (`ClockFormat`, migration
      `AccountClockFormat`, existing accounts 24 hours) so every device and the server's reminders and "session ended"
      texts agree; a new account starts with its device's clock; the clock dials follow it. Checked: unit tests on
      both sides (`ClockFormatTests`, `DatesTests`, the reminder words, a Google account's clock), a scratch server
      (sign-up with and without a clock, the change and a refused value, a phone's reminder window in "12:15 AM" then
      "00:15"), and the desktop app on a seeded account (Home, a todo, Settings; 12-hour, 24-hour after a change on
      the account, French).
- [x] The navigation (2026-11-04, designed on a canvas the owner approved as drawn): a bar of four destinations
      (Home, Calendar, Budget, Focus) with icons at the bottom of a phone, a column on the left of a wide window; the
      destination's name, the bell with its unread count and Settings on top of each; + on Home and Budget. Focus
      joins the stats and the cycles. Settings: the account with Sign out first, then language, time format and time
      zone, then rows to Profile, Email and password, Two-factor, Devices (and "Sign out everywhere") and Delete my
      account. Gone: the row of text links, the language button and Sign out on Home (ARCHITECTURE → Client).
- [x] A build made for a server talks to it only (2026-11-04, found taking the store screenshots): the Login screen
      showed its address under a ⚙, and anyone holding the phone could type another one and send the next sign-in
      there. Now the ⚙ line is a dev build's only (no `-Pkadans.apiBaseUrl`), and a build made for a server ignores an
      address saved by an earlier build (`ServerAddress`, `ServerAddressTests`).
- [x] The Microsoft Store's package (2026-11-04): the release workflow also builds `kadans-microsoft-store-x64.msix`
      (`tools/release/msix.py`: jpackage's app folder, the manifest with the identity Partner Center reserved, the
      logos at every screen scale through `makepri`, `makeappx`; unsigned, the Store signs it), installs a copy signed
      on the runner and starts Kadans from it, and attaches it to the release. The packaged app leaves updates to the
      Store and its start at sign-in to the package's startup task (a second launcher with `--background`). Logos drawn
      by `branding/generate.py`. Checked: the script's rules (`test_msix.py`), the start-at-login choice under the
      Store's mark (`DesktopStartAtLoginTests`), and the workflow's Windows run on this pull request.
- [x] The desktop before the Microsoft Store (2026-11-05, the owner's review): dark mode, which the desktop never had
      on Linux (Compose cannot read it there: the settings portal over D-Bus now tells it, and its changes are
      followed), with Settings → Appearance (System, Light, Dark) on every device, and Android's bar icons following
      the choice; + floats at the bottom right of the list on a wide window as on a phone (no longer atop the left
      column); Home's and Budget's lists sit in the middle of a wide window instead of on its left. Checked:
      `LinuxColorSchemeTests` (a stand-in portal on a private bus: dark, its switches followed, an older portal, none),
      the desktop app against COSMIC (dark from the portal, Light chosen over it), the emulator in dark mode (Home,
      Settings, Budget; Light chosen at once, the status bar's icons dark).
- [x] The Microsoft Store's screenshots (2026-11-05): seven per language (English, French) in
      `store/microsoft/<language>/screenshots/`, light and dark, drawn offscreen from the real app at 1366 x 768 (2x)
      against a scratch server with the demo accounts. Seen on them and fixed: a todo's screen ran the whole width of a
      wide window (now a readable width, centred), and Budget's month and arrows sat at the window's edges above a
      centred list (now above the list). The listing's 300 x 300 app tile icon (`store/microsoft/app-tile-icon.png`,
      drawn by `branding/generate.py`), which Partner Center shows before the package's 200 px StoreLogo.
- [x] App Links (2026-11-08): the emailed password reset opens Kadans' own screen on a phone with Google Play's copy
      (`android:autoVerify`, the API's `/.well-known/assetlinks.json` with Play's signing key alone), and the page in any
      other case. The `kadans://auth` link and its filter are gone: any app can claim a custom scheme, and that link
      carried the reset token. Universal Links wait for the iPhone app.
- [x] A Google sign-in that does not finish says so (2026-11-09): Android's Google answers "cancelled" both when its sheet
      is closed and when it refuses the app's fingerprint, which left the Login screen silent during Play's first test.
      Both now show "Google sign-in did not complete. Try again."
- [x] The Google button no longer depends on one answer (2026-11-11): the Login screen asked the server once whether
      Google sign-in was set up, and a lost answer hid the button until the app restarted. The Microsoft Store's copy,
      started as Windows signs in (before its network, often), showed no button on the owner's first Windows test. It
      now asks again until answered: after 2 s, then twice as long each time, at most once a minute.
- [x] The desktop on a company network (2026-11-11): behind the owner's company proxy (direct connections blocked), the
      Store's copy reached nothing, because Java ignores the computer's proxy setting. The desktop now goes through the
      system's proxy (`java.net.useSystemProxies`) and trusts Windows' certificate authorities beside Java's own, for
      proxies that inspect secure connections (ARCHITECTURE → "The desktop app: in the tray, once"). Released as 1.1.1.
      Not handled: a proxy that asks for a login. Its first build still reached nothing on the owner's company PC
      (the proxy lets curl through without a login), so `Kadans --network-check` writes what the app sees, step by
      step, before the tag. It showed the cause: Java hands the one Windows proxy to plain sockets as SOCKS, so the
      socket greeted the HTTP proxy in SOCKS ("Malformed reply from SOCKS server"); the desktop's sockets now leave the
      proxy to OkHttp (`DirectSockets`).
- [x] The website's addresses for search engines (2026-11-12, from Google Search Console's first page report): Google
      had indexed the addresses without a language (`/`, `/privacy`, …) in place of the six English pages, which it
      reported as duplicates with another canonical than the one they declare. The pages named those addresses as
      `x-default` and nginx answered them with a temporary redirect, which a search engine reads as "keep this
      address". Now `x-default` is the English page (in the pages and the sitemap) and the redirect is permanent,
      never kept by a browser since it depends on the visitor's language. Also: another spelling of a page (`/en`,
      `….html`, a slash too many) goes to its one address instead of answering twice, `/404.html` asked by name is
      not found, each page has its own description (all six shared the home page's), the installer buttons are
      `rel="nofollow"` (GitHub forbids crawlers its downloads, reported as "Blocked by robots.txt"), and the API's
      host answers `X-Robots-Tag: noindex`. Checked against the real nginx image with test certificates: the 18
      pages, every redirect in each language, the headers on each answer (DEPLOYMENT → The website → Search engines).
      The owner's part, after the deploy: OWNER-CHECKLIST → Google Search Console.
- [x] The website's name for Google and link previews (2026-11-20: a search for "kadans planning" found nothing,
      Search Console counted no impressions, and still reported 3 pages as "Duplicate, Google chose different canonical
      than user"): the home pages give Google the site name Kadans (`WebSite`, JSON-LD: a data block the
      Content-Security-Policy never runs, checked in Firefox against the site's policy, which reported a control
      page's inline script and nothing of the home page), with the domain as the alternate Google falls back to on a
      name this common, and every page has Open Graph tags for link previews (the name, its title, its description,
      the icon). The titles stay: the name is Kadans, `kadansplanning.com` is only the address (the owner). The 404
      page no longer names the home page's address or languages. What the site lacked is links to it: none (the
      GitHub repository named no website, set the same day; the Play listing is not public yet). The live site was checked from outside
      the same day (every redirect a 301 to the page's one
      address, each page its own canonical, the API host `noindex`, the French and Kreyòl legal pages their own
      text), so the 3 duplicates should be Google's view from before 2026-11-12. The owner's part:
      OWNER-CHECKLIST → Google Search Console.
- [x] The Windows tray menu, drawn by Kadans (2026-11-12, the owner's design review): Java's menu was Windows' old classic
      one ("the menu lines are weak"). A mock-up in light and dark was approved, then built as `tray/TrayMenu` in a window
      of its own (ARCHITECTURE → "The desktop app: in the tray, once"). For the next desktop version; to check on a real
      Windows PC before it ships: it opens beside the tray and closes on a click elsewhere.
- [x] Google Play's store listing (2026-11-01): the texts in `store/play/` (en-US, fr-FR, and ht for when Play offers
      Kreyòl; fastlane's layout), checked against Play's limits in CI (`tools/store/play.py check`);
      `tools/demo/seed_demo.py` fills an empty demo account (todos with three later today, a focus cycle, four accounts
      in gourdes and dollars, limits, a month of movements, the salary as a rule) for the screenshots and the
      reviewers' account; `play.py crop` trims phone captures to Play's 2:1. Checked: the script on a scratch server in
      English and French (balances add up, today's occurrences there, an account with data refused), the crop on a
      1080 x 2340 picture. The screenshots (2026-11-04, after the dates and the navigation), English and French in
      `store/play/<language>/images/phoneScreenshots/`: Home, a reminder ringing with its buttons, a todo with its
      cycle, a focus session, the calendar, the budget month and its limits, Settings (three languages, 12 or 24
      hours); English on a 12-hour account, French on a 24-hour one, on the emulator in seeded accounts. Kreyòl waits
      for Play to offer the language.
- [x] Step 3 of the site plan, the release workflow (2026-10-31): a tag `v<kadans.version>` builds the `.deb` and
      `.rpm` (Ubuntu 22.04, for libraries every distribution has) and the `.msi` (Windows) with Java 25, and publishes
      the GitHub Release with `latest.json` (notes from `clients/app/releases/<version>.json`) and `SHA256SUMS`; a pull
      request touching it is a dry run. The packages now say who makes them (maintainer, vendor, description), and the
      `.msi` has a fixed upgrade id, a Start menu entry and a per-user install. Checked: the script's rules (tests),
      the `.deb` built here, and the workflow's dry run on its pull request.
- [x] Step 2 of the site plan (2026-10-31): the desktop app's update check (a newer version announced once, Settings
      → This computer shows it, a dialog when this one is below `minimumVersion`; never downloads or installs anything,
      its own client, no token), one version for every app (`kadans.version`, 1.0.0: Android had said 0.1.0), the
      deletion note in the app (it said deleting does not cancel a Google Play subscription; erasing does), and Play's
      feature graphic (`branding/play-feature-graphic.png`). The privacy policy says GitHub also serves the daily check.
      Next: the release workflow (a tag builds the installers and latest.json).
- [x] Two-factor by QR code (2026-10-31, the owner, turning it on for the production admin: "copying the code is
      definitely not practical"). Settings shows the authenticator address as a QR code; on a phone, "Open in my
      authenticator app" hands it to the app there (a phone cannot scan its own screen); the key stays, with "Copy the
      key". The server already sent the address. Checked: the code reads back as the exact address and the right way
      round (zxing, a test), and the drawn code scans at six sizes from 220 to 910 px; the first render did not (a
      half-pixel start turned every edge grey) and the start is now rounded.
- [x] The website, 2026-10-31 (the owner's choice: on the same server, not a separate host, and the API stays at
      `api.`): `https://kadansplanning.com`, plain files nginx serves under their own certificate (DEPLOYMENT → The
      website), made by `site/generate.py` in English, French and Kreyòl: home, download, support, account deletion,
      and drafts of the privacy policy and the terms for the owner to approve. Download buttons and the desktop update
      check go through `kadansplanning.com` to the latest GitHub release. Checked against the real nginx configuration
      with test certificates: every redirect and header, the HTTPS starting by itself once its certificate appears,
      no site configured, and certbot's script with a stand-in (both certificates; a failing one reads 0 for the
      alert). Next: the desktop update check and one version number for every app, then the release workflow.

4. Before opening sign-up to others. These come from the pre-launch review of 2026-09-30 and ship one
   pull request per step, in this order. Steps 1–4 are server-only and go live as each merges; 5–7 ship
   with the next app build.

- [x] Reminders on time and worded right. Production checked for due reminders every 60 s: only the
      Development file set 10 s, so a reminder came up to a minute late (measured: 48.7 s). The job now
      runs every 10 s everywhere, as the code default. The text rounded the time left down, so a 15-minute
      lead read "in 14 min" and an hour "in 59 min"; it now rounds up to the minute. A lead is at most
      30 days (a huge one was a 500), and an update can no longer blank the title. Measured after: the
      reminder 2–6 s after its notify time, reading "in 1 min", "in 15 min", "in 1 h".
- [x] Recurrence limits. A new rule repeats at most 5,000 times, ends within 10 years and fires at most
      every 5 minutes; hourly and minute rules take no hour, day or month parts. A calendar request
      covers at most a year. The engine stops expanding at what a caller keeps, and no longer walks a
      bounded rule to its last instance to learn whether it is finished. Budget rules repeat daily at most
      and start at most a year back. Measured: creating an hourly rule that ends in 10 years went from
      0.43 s to 0.05 s, and a year-wide calendar request takes 0.06 s. Found on the way, both in the
      known-bugs table: hourly and minute rules hung the server across an autumn DST change, and Budget
      skipped the backlog of rules backdated by more than 100 occurrences.
- [x] Google sign-in: linking rules for an account that already uses the same email. A sign-in lands on
      an existing account only through a verified address. An account whose address was never confirmed is
      taken over by the verified owner. Everything the unproven registrant set up (password, 2FA and
      recovery codes, other logins, sessions, devices, any lockout) goes first, in one transaction with
      the link. A sign-in without a verified address links and creates nothing. The first in-process
      integration tests run these flows on the real `UserManager` over in-memory SQLite (native SQLite
      pinned past GHSA-2m69-gcr7-jv3q), and `dotnet list package --vulnerable` is clean for every project.
- [x] Rate limiting on the anonymous and email-sending endpoints (moved up from nice-to-have). ASP.NET
      Core's limiter, per client address (IPv6 per /64), set in `RateLimiting`:
      - mail to a chosen address (sign-up, forgot password, resend confirmation, email change): 5 per
        15 minutes;
      - passwords and codes (sign-in, 2FA, Google, password change, 2FA settings): 20 a minute;
      - everything else: 300 a minute; health checks never.

      Rejections are a translated 429 (code 10053) with `Retry-After`. On top of the limits, one account
      mail per address every 2 minutes. The compose file now caps container logs at 5 × 10 MB per service;
      Docker kept them forever. Measured with production limits: the 6th mail request is refused with
      `Retry-After: 180`, the 21st sign-in attempt too, 50 health checks pass, and a second reset mail to
      the same address within 2 minutes is held back.
- [x] The profile follows the device (design: ARCHITECTURE → "The account's time zone, language and clock"):
      - **New accounts.** A new account starts in the device's time zone and the app's language. Sign-up
        sends both, and so does a Google sign-in that creates the account. The server keeps a zone its tz
        database knows and en, fr or ht, else UTC and English.
      - **Every sign-in and app start.** The account follows the device's zone while "Follow this device"
        is on (per install, on by default). With it off, Settings has a searchable list of zones (city,
        region, current offset). The language follows the latest explicit choice, and a fresh install
        takes the account's language instead of the phone's.
      - **Todo form.** "Notify me" offers the start, 5, 10, 15 or 30 minutes, 1 hour or 1 day before, in
        create and edit. An older custom lead stays selectable.
      - **Recurrence limits.** The form keeps within step 2's limits: every 5 minutes at the least, at most
        5,000 repeats (said under the field), and an end date within 10 years in the date picker.
- [x] Sign-out and sessions (design: ARCHITECTURE → "A session ends everywhere at once"):
      - **Access ends with the session.** Access tokens name their session, and a token whose session has
        ended is refused on its next request. Before, it worked until it expired, up to 60 minutes: after
        a sign-out, a password change or a takeover. The check reads memory; measured, a request takes
        1.8 ms at the median.
      - **Every ending goes through one place.** That covers sign-out, sign out everywhere, a password
        change or reset, deactivation, a withdrawn role and a replayed refresh token. Each removes the
        device the session registered (no more pushes to a signed-out phone) and closes its live
        connections (0.04 s after "sign out everywhere").
      - **One account per phone.** An installation or push token belongs to one account at a time, so a
        phone signed into another account stops getting the first one's reminders.
      - **A deploy signs nobody out.** The app signs out only when the server refuses a refresh (400,
        401, 403). A restart, a rate limit or no network keeps the session. When the server does end it
        (signed out elsewhere), the app goes to sign-in from any screen and says why.
      - **Found on the way.** Refreshing with a token that was already signed out was logged as token
        theft. Now only a replayed rotated token counts as theft.
- [x] Account hardening (design: ARCHITECTURE → "Locks, and proving it is you again"):
      - **Email changes take the password.** Changing the email asks for the current password; accounts
        that only use Google have none to give.
      - **Wrong guesses count everywhere.** Wrong passwords and 2FA codes count toward the lock wherever
        they are typed: sign-in, changing the password or email, turning 2FA off, new recovery codes.
      - **Usernames and `@`.** Sign-in looks up an `@` as an address first. A username holds an `@` only
        when it is the account's own address, and follows it when it changes.
      - **Smaller changes.** Passwords need 8 characters. Lists answer 400 for page 0 or more than 100 a
        page (page 0 was a 500).
      - **Live connections end with their token.** A hub connection closes when its token expires
        (measured 0.5 s after, with 1-minute tokens). The app catches up on the notifications that arrived
        while it reconnected, so the desktop no longer loses a reminder pop-up to any gap: the hourly
        expiry, a deploy, or a network blip.
      - **Found on the way.** The lock after 5 wrong passwords was handled as a deactivation. Anyone
        typing wrong passwords against a username could sign its owner out of every device, block
        their Google sign-in and their reset email, and get them told the account was "deactivated".
        Now that lock only guards sign-in for 15 minutes (429 / 10054), and the reset link lifts it.
- [x] Pomodoro choices:
      - **Hands-free by default.** New sessions are hands-free by default, and each device remembers the
        last choice.
      - **Time's up.** Manual runs get one "time's up" notification at the end of each phase, naming
        what comes next ("Next: a 5-minute break, when you're ready"), and keep waiting for the person.
        Measured: 17 ms after the phase end. A phase that ended more than 15 minutes earlier is marked
        silently: the server was down, or the run was left at 0:00.
      - **The server's clock decides.** The app's "this phase ran out" (`onlyIfEnded`) advances a
        hands-free run only once the server's clock agrees. Asked early, the run comes back unchanged
        with no notification, so a phone whose clock runs fast no longer shortens phases. "Next phase"
        still skips at once.
- [x] Pomodoro polish, out of a review of looping sessions (decided 2026-10-03):
      - **A session ends by itself.** A looping session ends at its end time: 12 hours after the start by
        default, or a time picked when starting ("until 17:00"), and it can be moved while running. Before,
        a session nobody finished kept cycling, and a hands-free one notified all night. Measured: finished
        on its end time to the second, with one "the session ended at 08:35, as planned" notification. A
        session whose end passed long ago finishes silently.
      - **Stats count real time.** The time a phase really took, without its pauses. Skipping early counted
        the full planned length, and the phase under way when a session was finished counted nothing.
      - **A cycle builder.** "Focus 15, short break 5, 4 rounds, long break 30" fills in the eight phases.
      - **Cycle limits.** At most 24 phases of 1 to 240 minutes; before, any size was accepted.
- [x] Data retention (policy: ARCHITECTURE → "Data retention"). Nothing was ever deleted; one reminder every 5
      minutes alone wrote about 210,000 rows a year (occurrences plus notifications). Now one nightly job per
      module (07:30 UTC, and two minutes after a start) deletes 5,000 rows at a time. The day counts are
      configuration, and each run logs what it removed:
      - **Occurrences.** Those nobody acted on go 90 days after they were due. Completed, cancelled, moved or
        annotated ones stay as history.
      - **Cancelling a todo** deletes its untouched future occurrences, since they never happened. Moved or
        annotated ones are kept, cancelled. Missed past ones stay pending, without reminders, and age out
        like the rest.
      - **Notifications** go after 30 days.
      - **Sign-in tokens** go 7 days after they expire.
      - **Devices.** Those that cannot receive pushes go after 180 days unseen. A phone with a live push
        token stays, since someone may only ever see the reminders; Google reports an uninstalled app's token
        as dead.
      - **Kept until the person deletes them:** todos, Pomodoro history and every Budget record.

      Measured on seeded data: each rule removed exactly its old row and kept the recent, annotated, completed
      and reachable ones. Deleted data leaves the nightly backups within their 14 days.
- [x] Delete my account (design: ARCHITECTURE → "Account deletion"; decided 2026-10-03: a 7-day grace period):
      - **Closing.** Asked in Settings (with the password; an account that only uses Google confirms by an emailed
        link) or from the web page `/account/delete`, which Google Play requires: an address, the emailed link,
        and its button. The account closes at once: signed out everywhere, no devices, no live connections.
      - **The grace period.** A sign-in during the 7 days opens nothing but "Keep my account". Then everything
        is erased: every module's data, then the account, then a last email. The record of the erasure (id and
        dates) stays 30 days, so a restored backup can be cleaned again.
      - **Subscriptions.** The app and the emails say a store subscription must be cancelled in the store.
      - **One todo.** Deleting a single todo removes it with its history; cancelling stays for keeping it.
      - **Measured.** A fresh account with 720 occurrences, a Pomodoro run and cycle, budget rows, notifications
        and a session token was erased to zero rows in every module, with no orphans; the record and the last
        email remained.
- [ ] Subscriptions, decided 2026-10-02: the Android and iPhone apps are free to download and need a
      subscription, USD 0.99 a month after a 14-day free trial (the stores' own trial offer); the desktop app
      stays free. Not a paid download: it would charge twice for the same thing, allow no trial, and put the
      card problem at the door. A hard paywall (free download, subscription required) converts about 12% of
      downloads against about 2% for freemium (RevenueCat, 2025). Fallback if card friction blocks trials:
      freemium phones, free to use with the subscription unlocking phone reminders, which the server already
      gates. Both stores allow this model: an app may be free to download and need a subscription bought in
      it, and a subscription bought on one platform may be used on another as long as it is also sold in the
      app there.
      - **A `Billing` module** (`billing` schema) keeps one subscription state per account, fed only by the
        stores. The app's word is never enough: it hands over the purchase, and the server asks the store.
        Google: the Play Developer API, plus real-time notifications through Pub/Sub. Apple: the App Store
        Server API, plus signed server notifications checked against Apple's root certificate.
      - **Tied to the account.** Purchases carry the account (Google's obfuscated account id, Apple's app
        account token), so the subscription follows the person to a new phone, or from Android to iPhone.
      - **Mobile apps.** A paywall after sign-in until the account is subscribed, showing what both stores
        require: price, period, renewal terms, Terms and Privacy links, Restore purchases, and Manage
        subscription. The desktop app never shows it.
      - **On the server.** Reminders are pushed to phones only for subscribed accounts. The paywall alone
        could be patched out of an app package; the reminders are what a phone subscription buys. The
        desktop app and the live connection are unaffected.
      - **When it lapses.** The stores' grace period and account hold are honoured. After them, phones show
        the paywall again. No data is deleted, and the desktop app keeps working.
      - **Stores and Haiti.** Google Play sells in Haiti, both to buyers and from a Haitian seller account
        paid in USD. Haitian buyers probably need an international card, which is a conversion risk to
        measure. Apple has no App Store in Haiti: iPhone users there use another country's store, so the
        iPhone subscription is sold where Apple is (the diaspora's stores: United States, Canada, France).
      - **Decided when the step started.** USD 0.99 as the base price, converted per country by the stores
        (adjustable there later), and no Apple Family Sharing. Store trials ask for a card at the start and
        bill when the trial ends, so the Haiti card risk moves to the trial start. Owner setup:
        OWNER-CHECKLIST → Subscriptions.
      - **Progress.**
        - [x] Server (design: ARCHITECTURE → "Subscriptions"): the `Billing` module. Google purchases are
          checked, acknowledged and tied to their account; Pub/Sub notifications are authenticated and
          re-read; an hourly re-check runs; phone pushes are gated (`IMobileAccess`); erasure cancels the
          renewal. `Billing:Required` stays off until the product is live, and Development has a fake store.
          Measured with it on: a reminder for an unsubscribed account was stored but not pushed to the phone;
          after a (fake) trial it was pushed.
        - [x] Android app (design: ARCHITECTURE → "Subscriptions" → "In the app"): Play Billing 9, a gate
          before Home on phones, the paywall (price and trial as Google sells them, renewal and cancel terms,
          Terms and Privacy, Restore, Manage in Google Play, Sign out), the subscription in Settings, and
          Development's fake trial button. Pending payments (cash, bank transfer) are linked while they wait,
          and the server now acknowledges them itself when Google says they cleared. Checked on an emulator
          against a server with `Billing:Required` on: the paywall, Restore finding nothing, the fake trial
          opening Home, Settings showing the trial's end. The build with billing is what Play Console needs
          before the product can be created (OWNER-CHECKLIST → Subscriptions).
        - [x] End to end with real test purchases (license testers), once the Play product exists: done by the owner on
          2026-12-18 in production, with a license tester's phone and an account that is not free: the paywall, the
          purchase checked with Google through the Play Developer API key, the access that follows.
        - [ ] iPhone: StoreKit 2 and the App Store Server API, with the iPhone app (needs a Mac). Until then
          the iPhone build shows no paywall (it has no way to sell), and the server still gates its pushes.
        - [ ] Terms of Use and Privacy Policy pages at `kadansplanning.com/terms` and `/privacy`: the paywall
          links there already (`config/LegalLinks.kt`).
        - [x] Free accounts, kept by an admin in the admin console, `tools/Kadans.Admin` (by username or confirmed address,
          stored by id, no restart): the testers Google requires before production
          (12 for 14 days on a new personal account) and its reviewers never pay, even with subscriptions on.
        - [x] Switched on in production (2026-12-18): the Play product (2026-11-09), real-time notifications through
          Pub/Sub (Play's test notification answered 204), the Play Developer API key, 12 free accounts, then
          `BILLING_REQUIRED=true`. The first real purchase (a license tester) went through the same day.
- [x] The admin console (2026-12-18, the owner's idea): `tools/Kadans.Admin`, a .NET console app (Spectre.Console)
      where an admin signs in once (password, two-factor code) and works from a menu: find accounts (a new admin
      search, `GET /users`), an account's page with its subscription (`GET /billing/accounts/{id}`), free accounts
      several at once, deactivation (the username typed to confirm; never one's own), the subscriptions at a glance
      (`GET /billing/summary`) and the server's health. It replaces `tools/admin/free_accounts.py`, which asked for the
      password and the code at every run, and the SQL that listed the accounts. Not a web panel: a page that manages
      accounts would sit on the internet; monitoring stays in Grafana, behind its SSH tunnel. The session is the
      process's only, refreshed once when it runs out and revoked on leaving (Ctrl+C too); production over https only;
      what people wrote (names, addresses) is printed without markup or terminal codes. Checked: its tests (21, the
      menus driven by keyboard against a fake API), the server's new endpoints' tests (6), and the console against a
      local API with a real admin account: search, an account made free, several at once with one refused,
      the summary, the health, the session gone after leaving. Deployed on 2026-12-18 (with .NET 10.0.16), and
      tried by the owner against production the same day: "it works".
      - [x] Finding someone (2026-12-23, the owner's report): the search missed people by their name (an account made
        by Google sign-in has the address as its username), and in a short window a long list hid its first lines,
        the chosen one with them. The search reads the display name, words in any order; menus fit the window; the
        lists show names; after making an account free, the console says what to do on the phone. The search by name
        needs the server deployed; the rest is the console's own.
- [x] Performance at scale, the last gate before release (passed 2026-10-09, run 6): a load test on the finished backend, against a
      target to confirm (proposed: 50,000 accounts, 250,000 active todos, about 10 million occurrence rows,
      and 20,000 reminders due in the same minute, on the production server: 2 vCPU, 4 GB RAM). Pass when every
      reminder of that peak is stored and handed to push within a minute with none dropped, the main
      screens answer in under 200 ms at the 95th percentile, every job pass fits its interval, and no hot
      query scans a whole table. The seeding script and the measurements stay in the repo. Already
      visible in the code:
      - push goes out one user at a time and its queue drops the oldest beyond 1,000, so a peak loses
        pushes (Firebase accepts 500 messages per call);
      - a reminder pass sends at most 500 and then waits for the next pass;
      - the horizon job revisits every endless todo every hour to add at most a few rows;
      - the Budget job reads every active rule on every pass, 500 at a time, so with many rules a salary
        can be booked days late;
      - the calendar reads occurrences by todo and start instant, but the index is on the original
        instant.
      - **Progress.**
        - [x] Observability first, decided 2026-10-05 (design: ARCHITECTURE → "Observability"): OpenTelemetry metrics
          to Prometheus and Serilog logs to Loki, both over OTLP, Grafana with a dashboard and ten emailed alerts,
          node-exporter for the server, all in the compose file and capped in memory. Kadans' own metrics measure
          the targets above: reminder and Pomodoro lateness, the push queue (length, drops, delay, results), and
          every job pass. Logs carry no addresses, names or contents. Checked on a local copy of the stack with the
          smoke scripts as traffic: every dashboard query and alert rule runs; stopping the API emailed "The API
          stopped reporting" (summary, description, labels) and starting it again emailed the resolution.
        - [x] Seeding script and tooling, 2026-10-07: `tools/Kadans.LoadTest.Seeder` writes the target volumes with
          Postgres `COPY` (50,000 accounts, 9.5 million occurrences), k6 runs from eight GitHub runners, a throwaway
          API and database sit next to production (`deploy/loadtest/`), and the verdict comes from Prometheus.
        - [x] Runs 1 to 5, 2026-10-07 and 08 (results: docs/LOADTEST.md). What they changed: reminders drain in
          batches and push sends 500 per call (the first peak lost 18,615 pushes); prepared statements, a pool of 40
          and Postgres sized for the server; Budget's job reads only the rules that are due; the API's CPU per
          request from 3.99 to about 1.6 ms (DbContext options built once, untracked reads, no connection reset, no
          thread-pool spinning, DbContext pooling, compiled queries); admission control, so that past capacity the
          API answers 503 "server busy" instead of collapsing; nginx instead of Caddy (half the proxy's CPU); and a
          bug: a one-time todo created with milliseconds had no occurrence. Of the list above, the horizon job (13 s
          per 4,000 todos, once an hour) and the calendar's index (1.7 ms a query) measured fine and stay as they
          are. Run 5, at 50% of the target (about 250 requests a second, p95 under 50 ms), passed the reminder peak:
          every reminder within a minute (p99 15 s), none dropped. The owner stopped it at 75% to settle the
          architecture first.
        - [x] Run 6, 2026-10-09: the whole target held on 2 vCPU. 100% of the busy hour (about 500 requests a
          second, 3,000 open apps) at p95 22–50 ms, no server error, 0.4% of requests turned away in the hardest
          minutes; both 20,000-reminder peaks within a minute (p99 12 s), none dropped. It found nginx's default
          connection limit (fixed) and about 150 reminders 90–120 s late while nginx was at it (to look at).
        - Capacity, decided with the owner on 2026-10-08: this server is for up to about 20,000 users; at about 5,000
          paying users Kadans moves to a bigger VPS and keeps scaling the monolith up. Reminders move to the phones
          next (local notifications) for what they bring people – reminders that fire offline – not for the server.
- [ ] Reminders ring on the phone, offline included (design: ARCHITECTURE → "Reminders ring on the phone"; approved
      by the owner on 2026-10-09: ask for the exact-alarm permission once, a 7-day window, server first). Agreed after
      the load test: the motive is reminders that ring without a
      connection, which Haiti's networks make common, not the server's load. The server keeps the rules and the safety
      net (it pushes only where a device may not have the reminder); the phone schedules the next 7 days with the OS.
      - [x] Server, 2026-10-09: the window (`POST /reminders/sync`) and the device's sync state, the account's
        reminders version, the push skip rule, a push's lifetime and shape, the "reminders changed" signal, the check
        of one reminder. Changes nothing until an app syncs. Checked by `tools/smoke/reminder_flows.py`.
      - [x] Android, 2026-10-09: one exact alarm for the next reminder, checked with the server as it rings; the
        "Alarms & reminders" permission asked once with its explanation when a todo with a reminder is saved, and a
        Settings section; a channel of its own; a tap opens the todo; reboot, update and permission receivers; a
        twice-daily refresh job; pushes deduplicated; everything cancelled at sign-out. Checked on an Android 15
        emulator, a reminder rung in airplane mode included (ARCHITECTURE → "Reminders ring on the phone"). Found
        on the way: the app's hub client never noticed a server gone quiet, so a connection frozen in the background
        looked open for minutes; it now reconnects after 30 s of silence, and fetches the window again when it does.
      - [x] Desktop, 2026-10-09: a timer in the app for the next reminder (it keeps running in the tray, and rings on
        time after the computer slept), the stored window rung again when the app starts, and one notification per
        reminder whichever of the timer or the hub is first (on Android too, with the alarm and the push). Checked
        against a local API with the server out of reach (`RealDesktopRemindersSmokeTest`).
      - [ ] iOS, with the iPhone app (needs a Mac; the owner has none for now).
- [x] Decided 2026-10-01: reminders every 5 s (was 10 s). Measured before the change with a 5-minute lead:
      one-time, daily and lead-edited todos were reminded 0.5 to 5.5 s after their moment, and a todo
      created inside its lead within one pass.
- [x] Out of the review, decided 2026-09-30: a dependency with a known high or critical vulnerability,
      even a transitive one, fails the restore (NuGet audit; NU1903/NU1904 as errors), in CI, in the
      image build and locally. Proven with the vulnerable SQLite library step 3 had to pin: restore fails
      on 2.1.11 and passes on 2.1.13.
- [x] 2026-10-15, the audit at work: CI's restore failed on advisories published 2026-10-13 (GHSA-846f-f764-76mx,
      GHSA-7hqp-7c5m-4vq6, GHSA-c399-9853-6jmj, GHSA-r955-8q5j-3h83: System.Security.Cryptography.Pkcs and .Xml up to
      10.0.12, brought by ASP.NET Core's data protection). ASP.NET Core and EF Core moved as a set from 10.0.10 to
      10.0.13, the release that fixes them, with Microsoft.OpenApi 2.12.2 (which AspNetCore.OpenApi 10.0.13 requires).
      The images' floating `10.0` tags bring the runtime's own copy at the next image build. Checked: the server's tests,
      `identity_flows.py` and `task_flows.py`, the OpenAPI document.
- [x] 2026-11-13, asked by an internal tester ("integrate Kadans with my phone's calendar"): the calendar feed
      (ARCHITECTURE → "The calendar feed"). Settings → "My todos in my calendar" turns on a private link that Google
      Calendar, Apple Calendar, Outlook or any calendar app subscribes to; it then shows each todo at its time. One
      feature for every platform, the desktop included; one way only. Decided with the owner: an event lasts the
      todo's focus cycle or 30 minutes, the calendar gets the title and the time and nothing else, pending and done
      times from 30 days back to 90 ahead. Security: the link is its own credential, signed with a key derived from
      the server's secret (a database dump opens none), `https://` only (never `webcal://`, which calendar apps read
      over plain http; nginx refuses feed links on port 80), cut out of every log line, replaced or turned off in
      Settings, dead the moment the account is closed, with its own rate allowance per address and per link. Found
      while testing: ASP.NET attaches the request's path to every log line written during a request, so the link
      reached the logs through lines that never mention it; the scrubber now sits on the whole log pipeline. Checked:
      the server's tests (380), `calendar_feed_flows.py`, `task_flows.py`, the app's tests and `RealApiSmokeTest`
      against a local API, the page rendered in the three languages, light and dark, at a phone's and a computer's
      width, the Android debug build, nginx's configuration parsed.
      - [ ] By the owner, once deployed: subscribe from a real Google account (on a computer: Settings → "My todos in
        my calendar" → "Copy the link and open Google Calendar"), check that the calendar shows on the phone and how
        long a change takes; the same with Outlook or an iPhone if one is at hand.
      - [x] Decided by the owner the same day: the feed is part of the phones' subscription, or the free desktop app
        would be a way around the paywall (the todos on the phone, in its calendar). Without one: no turning on, no
        new link (402), and the page says where to subscribe; a subscription that ends keeps the link and empties
        the calendar, and its return fills it again. Nothing changes while `Billing:Required` is off. The terms and
        the site's questions say so. Checked with `calendar_feed_flows.py` against an API started with
        `Billing__Required=true` and Development's fake store.
      - [ ] Later, if testers ask: the phone writing todos into its own calendar (instant, that phone only) and
        showing the calendar's events beside the todos; Google's own API (two-way) is not planned.
- [x] 2026-11-13, the second integration from that feedback: the Android home-screen widget (ARCHITECTURE → "The
      home-screen widget"). "Today" and the date, today's pending todos at their hours, tomorrow's under them when
      there is room, "4 more" for those that do not fit; a todo opens its screen, "+" a new one, anywhere else Home,
      and today's lines have a circle that marks them done after five seconds to undo.
      In the app's language and the account's clock, light or dark with the system. It keeps what it last fetched
      (offline, a new day) and is fetched again when a todo changes here or elsewhere, when the app comes back to the
      front, every hour, and at midnight. Signed out it says to sign in; behind the paywall it is locked. Settings →
      "Home-screen widget" → "Add to my home screen" has the launcher offer it. Plain RemoteViews, no new library.
      Found on the emulator and fixed: one todo left today used a quarter of the widget (tomorrow's now follow); the
      header opened whatever screen the app was left on (now Home); "12:22 AM" ran into the title (the hours' column
      follows the clock); a plain alarm for midnight may ring hours late (exact now, or within ten minutes); after a
      sign-in the widget waited for its next hour (Home's opening fetches it). And one on the server, older than the
      widget: deleting a todo for good told no other device (its bulk deletes pass no save), so a phone kept its
      reminders and the widget its line until their next refresh; it is signalled now (`reminder_flows.py` checks it).
      Checked: the app's tests (the widget's content and data, the links), the desktop and Android builds, and on the
      emulator (Android 15) with a local API everything listed in ARCHITECTURE; the server's tests (380),
      `reminder_flows.py`, `task_flows.py`, `deletion_flows.py`, `calendar_feed_flows.py`. Not checked: Android
      below 12, other launchers, a real phone.
      - [x] "Done" on a line, decided by the owner 2026-11-15 on a mock-up of three versions (none, at once, with an
        undo): a circle before each of today's todos; tapped, the line is struck through with "Undo" for five seconds,
        and only then marked done (a completion cannot be undone on the server, so the wait on the phone is the undo).
        Offline it is sent when the network is back. Lines are 40 dp for the circle, so a widget of four cells by two
        holds one line less on some phones. Checked on the emulator: left alone (done on the server), undone (still
        to do), offline.
      - [x] The running focus session is left out for good, also decided 2026-11-15: the notifications already say
        each phase and the session is one tap away. If testers ask to see the time left, an ongoing notification
        with a countdown fits better than a line in the widget.
      - [ ] Later: a scrolling list, and the iPhone's widget with the iPhone app.
- [x] 2026-11-15, the third integration from that feedback: Do Not Disturb during focus (ARCHITECTURE → "Do Not Disturb
      during focus"), on Android 10 and later, off by default. With its switch on (Settings, or the session screen's
      one-time offer), the phone is quiet while a focus phase counts down and has its sound back for breaks, pauses,
      a timer at 0:00 and the session's end, two seconds before each phase ends. The owner's choices on a written
      proposal: sound back during breaks; sessions started on the computer quiet the phone too; alarms, starred
      contacts, repeat callers and reminders ring through (calendar events and music were added while building: a
      meeting's alert is worth a focus phase, and people focus with music); the offer on the session screen; Android
      7 to 9 left out. A mode of Kadans' own in the system's settings ("Kadans focus"), never the phone's main Do Not
      Disturb; a silent notice with "Sound on", which holds for the rest of the session, as does turning the mode off
      in the system's settings. The phone follows the session's timetable with one exact alarm, app closed or offline.
      On the server: a device says it goes quiet (`Device.QuietDuringFocus`, an Identity migration), every change a
      person makes to a session is pushed to such phones ("focus.changed": urgent while a focus phase counts down,
      ordinary otherwise), and `GET /pomodoro/active-runs` lists the account's running sessions. The privacy policy
      names the device's setting.
      Found on the emulator and fixed: Android announces that the mode went off even when Kadans turned it off, and
      taking that for the person's doing left the sound on for the rest of every session; Android 15's own "is my
      mode on" keeps saying yes after the person switched it off, so the phone's ringing state is asked instead; and a
      phone whose clock is half a second behind the server's saw a phase just started as about to start, which made
      it quiet five seconds late (Android rings no alarm nearer than that).
      Checked: the server's tests (383), `notification_flows.py` (with its new part), `pomodoro_flows.py`,
      `reminder_flows.py` and `session_flows.py`, the app's tests (427; the timetable and the service, 35 of them, also
      five times over and on a single core), the desktop and Android builds, and on the emulator (Android 15) with a
      local API and real pushes everything listed in ARCHITECTURE. Not checked: Android 10 to 14 (no emulator image here), Samsung's, Xiaomi's
      and Tecno's own settings screens, a phone asleep on battery for a long time (Doze), and a real phone.
      - [ ] By the owner, with the next Android build: turn the switch on, start a session on the computer with the
        phone lying still for a while, and see how long it takes to go quiet; look at "Kadans focus" in the phone's
        Do Not Disturb settings. If Play Console asks about the new permission at upload, say what it asks.
      - [ ] Later, if testers ask: a choice of what rings through in Kadans itself (today: Android's own settings for
        the mode), and the same quiet on the desktop where a system offers it.
- [x] 2026-11-16, the fourth integration from that feedback: Share to Kadans (ARCHITECTURE → "Share to Kadans"), on
      Android. A text or a link shared from any app (the share sheet: "New todo" under Kadans' name), or selected in
      one ("Add to Kadans" in the selection's menu), opens the form for a new todo filled in: the page's title or the
      text's first line as the title, the whole text as the description. Nothing is saved before "Create"; saved or
      cancelled, the person is back in the app they shared from. It needs a session (the form comes after the
      sign-in) and the subscription (the paywall otherwise). A link in a todo's description now opens in the browser,
      on every platform.
      Two older bugs found on the way and fixed (the table below): a title or a description longer than its column
      was a 500, and turning the phone lost any open form.
      Checked: the server's tests (384), `task_flows.py` (with the limits), the app's tests (443: the shared text, the
      links, the form), the desktop and Android builds, and on the emulator (Android 15) with a local API everything
      listed in ARCHITECTURE. Not checked: the selection menu by hand in another app, other makers' share sheets, a
      real phone.
      - [ ] By the owner, with the next Android build: share a page from Chrome and a message from WhatsApp to
        Kadans; select a text in any app and look for "Add to Kadans".
      - [ ] Later: the iPhone's share extension with the iPhone app; a picture or a file shared to a todo, once todos
        hold attachments.
- [x] 2026-11-16, the fifth integration from that feedback: the phone's calendar beside the todos (ARCHITECTURE → "The
      phone's calendar"), on Android, off by default. With its switch on (Settings, or the Calendar tab's one-time
      offer) and Android's permission, Home's next seven days and the Calendar tab show the events of the phone's own
      calendar among the todos: read-only, outlined where a todo is filled, a tap opening them in the phone's calendar
      app. The calendars the person shows in their calendar app, without declined and cancelled events, and without the
      todos that the calendar feed put there. The events are read on the phone and go no further: nothing is kept,
      sent to the server or logged; the privacy policy says so.
      Checked: the app's tests (455; the rules for what shows and where, 12 of them), the desktop and Android builds,
      and on the emulator (Android 15) with a test calendar everything listed in ARCHITECTURE. Not checked: a real
      phone's calendars, other makers' calendar apps, the event's own screen after a tap (the emulator's Google
      Calendar app does not run).
      - [ ] By the owner, with the next Android build: turn it on from the Calendar tab on your phone; check your real
        meetings show on Home, that a tap opens one in your calendar app, and, if your todos are in Google Calendar
        through the feed, that none shows twice.
      - [ ] Later, if testers ask: a warning when a focus session would run into a meeting; the iPhone's calendar with
        the iPhone app.
- [x] 2026-11-16, the sixth and last integration from that feedback: statements in, data out (ARCHITECTURE →
      "Statements in, data out"), on the desktop and on Android.
      In: Budget → "Import a statement" takes a file downloaded from a bank (CSV, OFX, QFX or camt.053, the ISO
      20022 statement), reads it on the device and books the lines the person keeps on the account they chose. A CSV file's columns are guessed and corrected
      on one screen, with the first lines read that way; the lines are then checked one by one, each with a category
      (suggested from the person's earlier movements of the same text). A line is booked once: the same statement
      again, or the next one that overlaps it, shows those lines set aside and adds nothing twice. The file itself
      never reaches the server, and nothing of a line leaves the device before "Import" (the app asks what the
      account already holds and compares there); the privacy policy says so.
      Out: Settings → "My data" saves one zip where the person says, with everything they put in Kadans as files a
      spreadsheet and a calendar open: the budget (movements, accounts, categories and limits, recurring movements,
      rates), the todos (a calendar file, the list, the history with notes), the focus sessions and cycles, the
      account's own details. For every account, subscribed or not; the page that deletes the account points to it.
      Checked: the server's tests (390), the app's (494: the reader with files as banks make them, the import's
      steps, the file dialogs), `budget_flows.py` (the import and its refusals, the export's eleven files), the
      desktop and Android builds, and on the emulator (Android 15) with a local API everything listed in
      ARCHITECTURE. Not checked: a real bank's own export, the import screens on Windows and macOS, the iPhone.
      Known since: a Haitian bank's statement is usually a PDF, which is answered and not read, so the import
      serves accounts abroad first.
      - [ ] By the owner: download a statement from your own bank (CSV if it offers it) and import it on the desktop
        app or the phone; tell me what the columns screen guessed wrong, if anything, and send me the file's first
        two lines with the amounts changed if a column was not recognised. Then Settings → "My data" and open the
        zip.
      - [ ] Later, if testers ask: the two sides of a transfer between one's own accounts matched into a transfer;
        categories suggested for a text that is nearly the same (a date or a number in it); a movement deleted after
        an import remembered as not wanted; the iPhone's document picker with the iPhone app; a statement as PDF
        (a reader per bank's layout: it needs two or three sample statements of each bank, names and amounts changed).

- [ ] Version 1.2.0, prepared 2026-11-17 for the owner's tests (OWNER-CHECKLIST → v1.2.0): everything since 1.1.1,
      which is November's six integrations, the sealed session, and Windows' own tray menu. `kadans.version` is 1.2.0,
      the desktop's release notes are in `clients/app/releases/1.2.0.json`, Play's "What's new" for this upload (version code 3)
      in `store/play/<language>/changelogs/3.txt`, and the stores' description and the website's home page now say
      what the app does (they stopped at 1.1). Tested on Linux first (the installer the release workflow builds for
      the pull request, over the installed 1.1.1), then on Android through Play's internal testing track (an update
      from Play is the only way to see the session carried over), then tagged 2026-11-20.
      - [x] The stores' screenshots retaken for 1.2 (2026-11-18), English and French. Play's eight
        (`store/play/<language>/images/phoneScreenshots/`): Home, the widget on a home screen (new), a reminder
        ringing with its buttons, a todo with its cycle, a focus session with the offer to silence the phone, the
        calendar with the offer to show the phone's own, the budget month, and its limits with the recurring salary
        and "Import a statement"; Settings left the set to make room. The Microsoft Store's seven
        (`store/microsoft/<language>/screenshots/`) are the same screens as before, as they are today. On the way:
        the demo script gave the salary rule no time zone, so it read "· UTC" beside a Port-au-Prince account; and the
        session screen said "Lap 1 · phase 1 of 8" ("Tour", "Tou") where the notice and the todo's screen say
        "cycle": it says "Cycle 1" now, in the three languages.
      - [x] After the tests: the tag (2026-11-20; the release workflow published the installers and the `.msix`)
        and the Partner Center submission.
      - [x] Play's closed test: the internal testing track's release (version code 3) promoted to it, not uploaded
        again, since Play takes a version code once (OWNER-CHECKLIST → v1.2.0, step 4). It is running: the testers'
        first feedback came on 2026-11-23, three asks. Spanish; a more attractive look (a Kadans palette in place of
        Material's stock colours, then Home, Focus and Budget); and apps of one's choice blocked during focus
        (Android first, after the production launch). Each in its own branch, in that order.
      - [x] Production: 12 testers for 14 days, then "Apply for production" (OWNER-CHECKLIST → Subscriptions). Play
        offered it on 2026-12-16, granted it on 2026-12-19, and approved the first production release, 1.4.0 code 7, on 2026-12-23: **Kadans is
        public on Google Play**. Microsoft approved 1.4.0 the same day; the owner turned billing on first (the subscription in Play Console, then
        `BILLING_REQUIRED=true` on 2026-12-18 and a real test purchase the same day: the item under Subscriptions above).
      - [x] The download page offers the Microsoft Store first for Windows, the `.msi` second (2026-12-23): the Store signs
        and updates Kadans, where Windows warns about the `.msi`.

- [x] Spanish, the fourth language (2026-11-23): the closed test's testers asked for it. As Latin America writes it
      ("tú", "computadora", "monto", "estado de cuenta"), since its readers are next door and in Mexico and the
      budget already kept their pesos; the vocabulary heads `i18n/Es.kt`, and ARCHITECTURE → "Languages" lists what a
      language touches. Everywhere the other three are: the app (its catalog, the pickers on the sign-in screen and
      in Settings, where four names now wrap on a phone; Android's widget picker, share sheet and quiet mode), the
      server (errors, sign-up and password rules, the emails and the pages their links open, the account deletion
      page, reminders, pomodoro notices, limit alerts), the website (`/es/…`, with the privacy policy and the terms)
      and Play's listing (`store/play/es-419`). The other languages now say Kadans speaks four. Two things the
      words needed from the code: a yearly rule's date is a phrase of its own ("15 de marzo", `yearDayFormat`), and
      a date field shared by a todo and a movement is just "Fecha". Not a new version by itself: it ships with the
      next one, whose release notes and "What's new" are written then, in four languages.
      Checked: the server's tests (396) and the app's (550), with Spanish beside the other languages wherever a test
      names them; against a local API, a sign-up in Spanish (its refusals, the confirmation email and the page its
      link opens), the deletion page and `task_flows.py`; nginx's language map and address patterns in a container
      (`/` with `Accept-Language: es` goes to `/es/`, `/es/download.html` to `/es/download`); and on the emulator
      (Android 15) at 360 dp, a demo account seeded in Spanish: sign-in, Home, Settings, a todo, the new-todo form
      with its monthly and "nth weekday" choices, a focus session, the calendar, the budget, a new movement, the
      focus stats. That look found what Spanish's longer words did on a narrow phone, all fixed: on the session
      screen "Atrás" broke inside the word beside two other buttons (the three now wrap whole, in every language),
      and three labels wrapped or touched their neighbour, so they are shorter ("Primera vez", "Crear cuenta",
      "Recordarme antes del inicio"). Not checked: a Spanish speaker's reading, the desktop window and the
      notifications' buttons in Spanish (their words are the catalog's), Windows, the iPhone.
      - [ ] By the owner: the points in OWNER-CHECKLIST → Spanish (a Spanish speaker's reading, Play's listing once
        the version is out, the website's deploy with nginx).
      - [x] With the new look's screenshots (2026-11-25, the item below): a Spanish set for Play, and Spanish in the
        Microsoft Store's package (`es-419` in its manifest, from 1.3.0's package) with its seven pictures; the
        listings themselves are the owner's to fill (OWNER-CHECKLIST → v1.3.0).

- [x] The look (2026-11-24): the testers' second ask. Two directions on a design canvas, phone and computer; the
      owner took the warm one (ARCHITECTURE → "The look"): a cream page, white rounded cards, the logo's purple for
      what is pressed or chosen, Baloo 2 and Nunito in place of the system's letters (both under the Open Font
      License, shipped with the app), and one large thing on each screen. Focus is purple, a break green. What
      changed for the person, beyond the paint: Home opens on the day's ring ("2 of 4 done", what comes next) and
      each of the day's todos has a circle that marks it done, with five seconds to take it back; a session is a
      ring around the time left over its cycle as a strip; Budget opens on the balance, with accounts as tiles and
      each limit as a bar; and a computer gets its own layout, a column of named destinations and two columns of
      content, in a window that opens at 1180 by 800 instead of a phone's 480. The forms (a todo, a movement, a
      cycle) share one page, one field and the same pills. One change on the server: `GET /occurrences` takes
      `completed=true`, so Home can count what is done (the default is as before).
      Checked: the server's tests (396) and the app's (573, 23 of them new), `task_flows.py` with the new flag, and
      on the emulator what ARCHITECTURE → "The look" lists, at a phone's size and a computer's, by day and by
      night, and in Spanish and French at 360 dp. Not checked: the desktop app on Windows, Kreyòl, a screen
      reader, the widget on a home screen, the iPhone.
      - [x] The owner's look at the desktop app on Linux (2026-11-24): "really better". Two remarks, both built:
        the way back is one button everywhere, "← Back" in a pill, with the page's name in the middle (in Settings
        the name sat beside a bare arrow and looked like part of it); and the sign-in screen says at once when the
        server cannot be reached, with "Retry", instead of only leaving "Continue with Google" out.
      - [x] Sounds, from the same look and the testers: its own item, below.
      - [ ] By the owner: the rest of OWNER-CHECKLIST → The new look (a phone, the widget, Windows).
      - [x] New screenshots for both stores (2026-11-25): the item under version 1.3.0, below.
      - [ ] Not a new version by itself: it ships with Spanish in the next one.

- [x] Sounds (2026-11-24): the testers forgot a running session and missed reminders, because nothing was
      heard (ARCHITECTURE → "Sounds"). Kadans has three sounds of its own now, a marimba the owner chose among
      three: a reminder, the end of a focus phase, the end of a break. On a phone a reminder rings like an alarm,
      heard on silent too, or like a notification: asked once, "Like an alarm" first, changed in Settings, which
      also says how things stand ("This phone is on silent: reminders will only show"), opens the phone's own page
      for the sound, and has a "Test". "Keep ringing until I answer" is an option, a minute at most. A computer
      plays the sounds itself, since its desktop shows a notification without one. On the server: a phone says how
      its reminders ring, and a push is named the channel that sounds right; older apps get what they got.
      Checked: the server's tests (399) and the app's (589, 16 of them new), and on the emulator through real
      pushes what ARCHITECTURE → "Sounds" lists. Not checked: by ear, on any real device; Windows; other makers'
      phones.
      - [ ] By the owner: OWNER-CHECKLIST → Sounds (hear them on your phone and your computer; the deploy).
      - [ ] It ships with the look and Spanish in 1.3.0, whose "What's new" names it (OWNER-CHECKLIST → v1.3.0).

- [ ] Version 1.3.0 (prepared 2026-11-24): the look, the sounds and Spanish. The server was deployed on
      2026-11-24 (it had not been since #121: Spanish went live with it), and a first bundle (Play's version code 4)
      went to Play's internal testing track for the owner's test on a real phone, the first time the sounds were
      heard. That test found five things, fixed in this version's branch (ARCHITECTURE → "Sounds", its last
      paragraph): "Change the sound" cut short in Settings; a phase's end ringing once with "keep ringing" on, and not
      at all at "back to focus" with Do Not Disturb during focus on (a session's notices are now built by the app,
      from data the server sends); "Start focus" leaving a notice behind; and a lag before the sound: a reminder's
      (its alarm now wakes the app five seconds ahead) and, the one the owner meant, a phase's end (an open app now
      builds the notice from its live connection, ahead of the push). The next bundle is code 5, after the server is
      deployed again.
      - [ ] If the push's delay at a phase's end still shows with the app closed: the phone ringing a session's
        phases itself, at their second and offline, as it rings reminders (the server handing out the coming
        notices). Not asked for yet.
      OWNER-CHECKLIST → v1.3.0 has the order: the pull request, the deploy, the test, the tag, the stores. A debug build could
      not sign in with Google that day: the Android client for the debug key is gone from Google Cloud
      (OWNER-CHECKLIST → Google Sign-In), which concerns test builds only.
      - [x] The stores' screenshots with the new look (2026-11-25, while the owner tested code 5): Play's eight
        (`store/play/<language>/images/phoneScreenshots/`) and the Microsoft Store's seven
        (`store/microsoft/<language>/screenshots/`), each in English, French and Spanish: 45 pictures. Three
        languages, not four: neither store lists Kreyòl (read in both stores' own lists that day), so `ht` keeps its
        texts for the day Play does. What changed beside the look:
        - Play's set gains the question "How should reminders reach you?" (the sounds, this version's feature) and
          loses the todo's own page, which the Microsoft set keeps; its reminder is caught as it rings over Home
          with its buttons, instead of lying in the notification shade.
        - Home shows a day with one todo done (the ring a quarter full) and the focus session is six minutes in,
          where both were at their start.
        - The Microsoft Store's Settings picture shows the four languages and the sounds, and its package declares
          Spanish (`es-419`, Play's Latin American Spanish too) from 1.3.0: `tools/release/test_msix.py` holds the
          three languages, and that `ht` stays out of the manifest (a code outside the Store's list can fail
          certification).
        - How they are taken in the evening (an account and a device in a time zone where the day is starting) is
          in the two READMEs.
        Seen while taking them, not changed (the bundle under test is built): French writes "Cycle: Classique" on
        a todo's page where its typography wants "Cycle : Classique".
        Not checked: a Spanish speaker's reading of the pictures; how Partner Center offers the Spanish listing
        once the package declares it.
      - [ ] By the owner: upload them with 1.3.0, and Play's Spanish listing (OWNER-CHECKLIST → v1.3.0, step 5).
      - [x] The stores' short description says "a budget in your currencies" (2026-11-26, the owner's wording), in
        the four languages, where it named two of the six (HTG and USD; "pesos" in Spanish): a reader with
        Canadian dollars, euros or pesos took the listing as not theirs, and the website and the full description
        already said "your currencies". The names stay in the full description. The owner pastes it into both
        stores' listings (OWNER-CHECKLIST → v1.3.0, step 5).
      - [x] The second test (2026-11-25): the owner deployed `main` with the fixes, updated to code 5 from Play's
        internal track and tested on their phone: "I'm very satisfied with the tests". The tag `v1.3.0` follows the
        merge of the store pictures' pull request, so that the Store's package declares Spanish.
      - [x] Tagged 2026-11-26, on that merge: the release workflow published "Kadans 1.3.0" (the Linux and Windows
        installers, the Store's `.msix`, `latest.json`), and the published `.msix` names `en-us`, `fr-fr` and
        `es-419`. Left to the owner: the Partner Center submission and Play's promotion of code 5 to the closed
        test (OWNER-CHECKLIST → v1.3.0, steps 4 and 5).
- [ ] The closed test's second round (2026-12-04), four remarks:
      - [x] The new-todo form: the date was easy to miss, and "Create" stayed grey without saying why. A new todo
        now opens on a date and a time (the next whole hour, or 9:00 the next morning at night), and no form's button
        is grey any more: pressed too soon, it marks what is missing under its field and brings it into sight (the
        todo forms, a budget movement, a cycle; ARCHITECTURE → "The look", "A form's button is never grey").
      - [x] A focus cycle chosen where the todo is made: "Work on it in focus sessions" in the create and edit forms,
        the person's cycles as pills (the classic one made at "Create" for someone with none); the todo's page still
        changes it (ARCHITECTURE → "Pomodoro"). The API already took the cycle; nothing changed on the server.
      - [x] Budget slow to appear with no data: its screen waited for six requests, one after another, at every
        visit. One request now, the months kept in memory, the current one fetched as the app opens (#131, its entry
        under "Fixed along the way"); deployed 2026-12-05.
      - [x] "Import a statement" read confusingly: too technical for most people, in the owner's reading. Set aside
        on 2026-12-04, then reworded at their word on 2026-12-06 (the English and French they approved; the Kreyòl
        and Spanish written from them): the four formats left the first sentence (CSV or OFX only where the bank
        asks, and in the messages for a file that cannot be read), and "account" means only the budget's ("Which
        account is this statement from?", kept movements "added to your budget"). The title is "Import a bank
        statement". Left as they were: the later screens' "lines", "movements" and "booked".
      Checked for the first two: the app's tests (605, among them `TodoFormStartAndFocusTests`) and the iPhone's
      metadata compile; the forms drawn offscreen at 360 dp in French (light) and Spanish (dark), and at a computer's
      width: opened on a date, a press without a title, the cycles, the edit form with the todo's cycle, a movement
      without an amount. Not checked: on a phone, Kreyòl's reading, a reminder's "Start focus" for a todo made with a
      cycle (the server's, unchanged).
- [ ] Version 1.4.0 (prepared 2026-12-05): the closed test's second round (above: a new todo opens on a date and
      takes a focus cycle, no form's button is grey, the budget opens at once). Play's version code 6 went to the
      internal track on 2026-12-05 and the owner tested it ("kind of good UX"); code 7 adds what that test and a
      tester asked for (2026-12-06): a todo made from a day of the calendar (the form on that day, back to it once
      made), the cycles as one field with a list from six of them (pills up to five), the todo page's cycle dialog
      scrolling, the statement import reworded (above), and a page title too long for its header taking two lines
      instead of being cut. Retaking the stores' pictures for it (ten: the calendar with its new + in three languages
      and the budget's import link in two, for each store) showed the + covering the phone calendar offer's "Turn on"
      on a phone, whose calendar does not scroll as a whole: the offer's buttons moved to the left, and the day's list
      leaves room under its last todo. And CI, which runs in UTC, found the new-todo form's view model using two time
      zones: it opened in the one it was given and checked "Create" in the machine's, so a test built in Port-au-Prince
      time waited forever on a "Create" that did nothing, once the afternoon's start had passed in UTC (it had passed by
      luck at night). One zone throughout now; on a device both were its own, so the app behaved the same. The server it needs (the budget's overview) went out
      first, on 2026-12-05: an app built from here on an older server would show an error on the budget screen.
      Release notes in four languages (`clients/app/releases/1.4.0.json`, Play's `changelogs/7.txt`); no
      `minimumVersion`, since older apps keep working with the server. Ten of the stores' pictures were retaken for
      it (the calendar's new + and the import's new name; below). OWNER-CHECKLIST → v1.4.0 has the order: the test
      from Play's internal track, then the tag, Partner Center and Play's closed test.
      - [x] Tested by the owner from Play's internal track (code 7) and tagged 2026-12-16 ("I'm satisfied"): the
        release "Kadans 1.4.0" is published, its `.msix` version 1.4.0.0 with English, French and Spanish. Left to
        the owner: the Partner Center submission, and code 7 to Play's closed test or to production (billing
        first: Subscriptions).

- [ ] Linux updates by the package manager (2026-12-23, the owner's idea): apt, dnf and zypper bring a new Kadans with the
      system's updates, from a signed repository the packages register themselves; the app's notice and the download
      page say so (DEPLOYMENT → The Linux update channels; ARCHITECTURE → "The desktop app: in the tray, once").
      - [x] Built, off until the signing key exists. The repositories are files of the GitHub Release behind the site's
        redirects, not GitHub Pages as first proposed: Pages' terms refuse an online business's site, and its 100 GB a
        month are some 1,300 updates. No DNS record, no new host.
        Checked: on Ubuntu 22.04 and 24.04, Debian 12 and 13, Fedora 45 and openSUSE Tumbleweed (containers, a
        throwaway key, the site's nginx configuration, the published 1.4.0 packages repacked): installed, updated, turned
        off, removed, added by hand, and a tampered index, a tampered package and another's signature refused; apt and
        dnf through GitHub's real addresses; the app's tests (620). Not checked: GitHub's own run of the workflow (its
        pull request does it), a desktop's update window (GNOME Software, COSMIC Store), the app's new notice on a
        screen, a native reading of its Kreyòl and Spanish.
      - [x] Merged (#136) and on the server, 2026-12-23. The owner made the key and gave it to the `release` environment.
        The first run of `v1.4.1` stopped at the signature, publishing nothing: the passphrase saved was not that key's. A
        new key (RSA 4096, `8B0B 140A F94F D739 48D2  C5E6 C941 24B4 E595 3F8B`) made by
        `tools/release/new_signing_key.sh`, which has the passphrase pasted back and tries the backup before GitHub gets
        either. No published version knew the first one.
      - [x] Version 1.4.1, the first with the channel (2026-12-23): the public key, the download page's words, and
        nothing else, so no upload to Google Play or the Microsoft Store. Its notes say to install it once by hand on
        Linux. Published and on the site the same day. Checked live: the download page's own commands
        on a clean Ubuntu 24.04 and Fedora 45 install 1.4.1, its key and signatures the right ones. Not yet seen: a real
        update through the channel, which the next version will be.

Nice-to-have hardening

- [ ] Integration tests with Testcontainers (Phase 3 leftover); unit tests for Identity and Notifications

## Phase 9 – To V2: money the way people hold it, and a quieter focus (current)

Written 2026-12-24, from a user's feedback on the budget (2026-12-09: several banks, cash, mobile money, and lending
between friends) and a closed tester's ask (blocking apps). The owner agreed to the order the same day. Each step is a
version of its own, useful without the next; its screens are shown to the owner before they are built. V2 is the last
step, not one big release.

**For every step:** phones update when they like, so the 1.4 apps must keep working. A new idea is a new field, never a
new value of an existing enum (`AccountType`: a 1.4 app that met an unknown one could not read the budget at all), and a
field an older app does not send leaves what is stored as it is. No new request for the budget screen
(`/budget/overview`). "Export my data", the four languages and the smoke script follow each step.

### Step 1 (1.5.0) – Money to spend, money set aside

- [ ] Each account says what its money is for: **to spend** or **savings** (not to be touched). It is asked when the
      account is made and can be changed later. It is apart from the account's type, which says where the money is: a
      bank account can be savings, which today's "Savings" type cannot say without losing "Bank".
      - Accounts there already: those of the "Savings" type become savings, every other one to spend.
      - Words: "To spend", not "Checking", an American bank's word that cash and mobile money do not fit.
- [ ] A "Show" filter over the balance: All, To spend, Savings (Debts with step 2). The balance and the accounts follow
      it, and the device remembers it. The month's money in and out stays whole.

### Step 2 (1.6.0) – Who owes whom

Possible today by hand, as the user does it: an account per person, and a transfer to it when lending. It works because a
transfer is neither income nor an expense, but it is slow to do, and what others owe swells the balance.

- [ ] A person's account, in one currency like any other: above zero they owe me, below zero I owe them. Built on accounts
      and transfers, not a second ledger. A debt that is older than Kadans starts with its amount and its direction,
      never a minus sign to type.
- [ ] "I lent", "I borrowed", "They paid me back", "I paid back": the person (new or known), the amount, the account the
      money left or entered. Kadans makes the person's account and the transfer. Paying back in another currency is the
      exchange that transfers already do.
- [ ] Debts in the filter: "Owed to me" and "I owe", each with its total, then the people. A person opens on their
      movements. Settled people step aside and come back with the next loan.
- [ ] A debt given up: the rest becomes an expense, or an income when it was mine.
- [ ] The balance never counts debts (decided by the owner, 2026-12-24): "All" is the money I hold, to spend and savings,
      with "Owed to me" and "I owe" on a line of their own.
- [ ] Privacy: the names are other people's. Never logged, never in a notification, exported and erased with the account;
      check whether the privacy policy says it.
- [ ] Later, if asked: a date to pay back with a reminder; interest. Not planned: the other person seeing the debt in
      their own Kadans.

### Step 3 (1.7.0) – Categories: sub-categories, and one's own list from Excel

In this order: the list brings sub-categories, and a list brought in wrong must be easy to put right.

- [ ] Rename and archive a category in the app. The server does it already; no screen offers it.
- [ ] Sub-categories, one level only (Food → Groceries, Restaurant), of the same kind (income or expense) as their parent.
      A movement goes on either. A parent's total holds its sub-categories', shown under it on a tap.
      - Limits: a parent's limit counts its sub-categories' spending, and a sub-category can have its own. One expense
        can then reach two limits: the alerts (`CategoryLimitAlerts`) must look at both.
      - An existing category can be moved under another, its movements with it. A 1.4 app shows them all as one flat list.
- [ ] Bring in a list of categories: an Excel workbook (.xlsx) or CSV, desktop and Android. The columns are name, parent
      and kind, guessed and confirmed as a bank statement's are; a list of names alone is enough. The person checks the
      list before anything is kept, and a name already there is skipped.
      - Read on the device; only the lines kept are sent, in one request. Kadans recognises a workbook today but cannot
        read one: the reader is new, and the file is never trusted (a cap on its unzipped size, no formula run, nothing
        fetched).
      - [ ] First: the Excel list the owner will provide, to see how it is laid out.
      - [ ] Later: the same reader for a bank statement in Excel, which must be saved as CSV today.

### Step 4 (2.0.0) – Blocking chosen apps during focus

- [ ] Blocking chosen apps during focus (a closed tester's ask, 2026-11-23; planned with the owner for after the launch).
      Android first. While a focus phase counts down, opening an app from the person's own list shows a Kadans screen in
      front of it: the time left, a way back. A help to keep a decision, not a lock: the person can always get past it.
      - Off by default, turned on beside "Do Not Disturb during focus", whose timetable it follows (`quiet/FocusQuiet`:
        whichever device started the session). The list of apps stays on the phone: never sent, never logged.
      - Android's "usage access" and "display over other apps", not an accessibility service: less power over the phone,
        and a lighter review by Google.
      - [ ] First, before any code: Google Play's current rules on those permissions, and on seeing which apps are
        installed. Then the screens shown to the owner.
      - [ ] Google's rules can be read at any time during steps 1 to 3: if they refuse it, V2 is steps 1 to 3.
- [ ] V2 in the stores: the description, the pictures and the website show the budget's new screens and the blocking.

## Fixed along the way

- .NET 10.0.16 (2026-12-18): Microsoft published two denial-of-service advisories (CVE-2026-133289 in ASP.NET Core
  and Identity, CVE-2026-128145 in the runtime, `System.Text.Json` and `Microsoft.Bcl.Cryptography`), fixed in 10.0.16.
  The NuGet audit turned them into restore errors, so `main` itself no longer built, locally, in CI or in the image.
  The Microsoft packages went from 10.0.13 to 10.0.16 as a set, `Microsoft.OpenApi` and `SQLitePCLRaw.lib.e_sqlite3`
  to the versions those need (2.13.0, 2.1.14), and `Microsoft.Bcl.Cryptography`, which the JWT handler brings at
  10.0.2, is pinned to 10.0.16 through the Identity module. The server ran runtime 10.0.15, also concerned: the deploy
  pulls the newest `aspnet:10.0` image on every build (`pull: true`), so the next deploy brings 10.0.16. Checked: the
  server's tests (403) and the production image built.

- The budget screen slow to appear, even empty (the closed test's second round, 2026-12-04): it waited for six
  requests one after another, at every visit. Measured on a scratch API (`kadans_perf`, an empty account and one with
  three accounts, eight categories, three limits, 60 movements and two rules): the server's work was 7 to 11 ms for
  the six; through a proxy adding a 150 ms round trip, about 950 ms. Now one request, `GET /budget/overview`, 2.6 to
  4.3 ms of server work and about 165 ms through the same proxy, and the months seen lately show at once from memory,
  the current one fetched two seconds after the app opens, so even the first visit shows at once (ARCHITECTURE →
  "Budget"). The load test's budget visit (`tools/loadtest/app.js`) asks it the same way. Checked:
  the server's tests (403), the app's (602), `budget_flows.py` (the overview against each separate endpoint), the
  summary unchanged by its fewer queries. Not checked: production's own numbers, which Grafana shows per route
  (`GET /budget/overview` once deployed, against the summary's 167 ms p95 in the last load test). The server goes out
  before the app that asks it: an older server has no overview, and the budget screen would show an error. Older apps
  keep their six requests, which stay.

- Npgsql rejects any `DateTimeOffset` with a non-zero offset (`timestamp with time zone`), so a client sending
  `09:00-05:00` produced a 500. Every DbContext now applies `StoreDateTimeOffsetsAsUtc()` (SharedKernel) and
  `RecurrenceSchedule` normalizes start/exceptions to UTC. Found by the Phase 1 smoke test, 2026-08-30.

## Known bugs in the current code

| Where | Problem |
|-------|---------|
| Client tests: a view model's test | ~~Now and then two tests of one class failed on CI with nothing wrong in the app (`IllegalStateException`, "Dispatchers.Main is used concurrently with setting it"): a test returned while its view model still waited for the mock server's answer, the answer came back on the engine's thread at the moment `@AfterTest` gave `Dispatchers.Main` back, and kotlinx-coroutines-test refused that change and the next test's too. About one run in fifty of such a test, more on a busy machine; every view model's test class had it~~ fixed 2026-11-16: tests change Main through `TestMain` (commonTest), which waits for that moment to pass and makes the change again; `TestMainUseTest` fails on a test that changes it directly. Seen on main's CI right after #116 (`BudgetLimitTests`), reproduced in a loop (8 to 11 refusals in 400 rounds before, none in 1,600 after) |
| A signal sent before anyone listened | ~~The reminders, the widget, the quiet mode, the system alerts and every screen's view model began to listen a moment after they were made (`scope.launch { signals.collect { } }`: on a background dispatcher the subscription waits for that coroutine's first run, through `merge` or `conflate` for several more turns), and a shared flow keeps nothing for a listener that is not there yet. A signal sent in that moment was lost without a trace: a test that told its object something at once passed for weeks and failed on a busy machine, and a button pressed as the app opens could do nothing~~ fixed 2026-11-17: they listen through `listen` and `DataChanges.reloadOn` (`sync/Listening.kt`), which subscribe before they return; `ListenFromTheStartTest` reads the app's code and fails on the old way; the tests that slept "until the listeners are up" no longer do. Seen on main's CI right after #118 (`LocalRemindersTests`, a timeout), reproduced: a signal sent at once lost 400 times in 400 before and never after, the failing test's own shape on a busy machine 59 times in 400 before and never after; then `ScreensInStepTests` hanging in 2 cold runs of 4 on two cores before, in none of 6 after |
| Client tests: a private D-Bus bus not ready | ~~A test that starts dbus-java's own daemon (the tray, the notifications, the colour scheme, the keyring) could fail before it began, "Disconnected" at its first connection: the daemon says it started once its socket is bound, a moment before its own thread runs, and a connection accepted in that moment ends its listening for good. Only seen with a single free core (about one such test in fifty), never on CI so far~~ fixed 2026-11-17: those tests start their bus with `startPrivateBus` (jvmTest), which waits for the daemon to be running |
| Tasks: a todo's title and description | ~~Nothing checked their length: a title over 500 characters or a description over 4,000 reached the database, which refused it, and the request came back as a 500 "Database error" ("Failed to create todo")~~ fixed 2026-11-16: refused with a sentence (400, code 10060, three languages) on create and on edit, and the forms stop at those lengths; found while building Share to Kadans, where a long text is ordinary; `task_flows.py` checks it |
| `clients/app` on Android: turning the phone | ~~Android restarted the activity for a new orientation, a new window size or the system's dark mode coming on, and the navigation started again at Home: a form half filled in was lost by turning the phone~~ fixed 2026-11-16: the activity keeps running through those changes (`android:configChanges`; the screen is all Compose and redraws itself); checked on the emulator, a form's text kept through a turn and through dark mode. Still restarted, and back at Home: a change of the system's language or font size, and Android stopping the app in the background; the stack would have to be saved for those |
| Tasks: deleting a todo | ~~`DELETE /todos/{id}` removes the todo and its occurrences with bulk statements, which pass no `SaveChanges`: the reminders version did not move and nothing was signalled, so a phone kept the deleted todo's reminders in its window (and rang them offline), and the other devices' screens kept it until they reloaded~~ fixed 2026-11-13: the deletion moves the version and signals `reminders.changed` and `data.changed` like any other change (`TasksDbContext.ChangedByBulkStatementsAsync`); found while testing the home-screen widget |
| `clients/app`: budget's movement form | ~~The server's limits were not in the form: a repeat count over 5,000, an end more than ten years after the start, a repeating start more than a year ago, an amount with three decimals or above a trillion. Each was refused by the server, with its message, after the form was filled~~ fixed 2026-10-09: the fields keep within them (the count says "At most 5,000 times", the date pickers offer only days the server takes, the amount fields keep two decimals and twelve digits), and a weekly movement starts on its first chosen day, as todos do. Checked at each boundary against a local API |
| `clients/app`: forms on narrow phones | ~~At 360 dp in French and Kreyòl, the date and time fields' "Choisir" / "Chwazi" button left the value too little room and it wrapped ("2026-10-1" over "0")~~ fixed 2026-10-10: a date or time field opens its picker when tapped anywhere (or with Enter or Space), and a calendar or a clock replaces the button (`PickerField`: the todo form, the budget form, moving an occurrence) |
| `clients/app`: todo screen | ~~The rule showed as RRULE text and each occurrence as a UTC instant (`2026-10-12T10:30:00Z` for a 06:30 alarm in Port-au-Prince)~~ fixed 2026-10-09: the rule in words, the occurrences in the device's time |
| `clients/app`: French interval sentence | ~~"Tous les 2 semaines", "Tous les 5 minutes": one plural prefix for every unit, whatever its gender~~ fixed 2026-10-09: one whole phrase per unit |
| `clients/app`: create-todo end date | ~~The form offered an end on the day ten years after the start; at its default end of that day it is past the server's ten years from the first instant, and the server refused it~~ fixed 2026-10-09: the last end day offered is the day before |
| SharedKernel: `RecurrenceSchedule` | ~~A start with a fraction of a second (what `new Date().toISOString()` sends) expanded to the whole second before it, which the start itself then filtered out: a one-time todo created that way had no occurrence at all (never in the calendar, never reminded), and a recurring one lost its first. The app sends whole minutes and was not affected~~ fixed 2026-10-08: starts and exceptions are cut to whole seconds, iCalendar's precision. Found by the load test, whose k6 script sends milliseconds |
| `clients/app`: sign-up and profile | ~~Sign-up sent neither the device time zone nor the app language, and nothing synced them later (Google-created accounts included), so the account stayed on UTC and English: reminders showed the start in UTC ("Starts at 01:28" for a 21:28 start in Port-au-Prince), server texts and emails were English, and focus-stats days and Budget month boundaries followed UTC~~ fixed 2026-10-01: new accounts start with the device's zone and the app's language, and the app brings existing accounts in line at its next start (ships with the next app build) |
| `clients/app` `ui/todos/EditTodoViewModel.kt` | ~~`save()` leaves `isSaving = true` on success; with ViewModels outliving nav entries the second edit of a todo shows a stuck spinner and re-sends a stale `pomodoroTemplateId`~~ fixed 2026-09-17: ViewModels are scoped to their nav entry (`rememberViewModelStoreNavEntryDecorator`) |
| Desktop on COSMIC (and GNOME without the AppIndicator extension) | ~~No tray: AWT's tray needs XEmbed, so closing the window quit Kadans and nothing rang until it was opened again~~ fixed 2026-10-09: the freedesktop tray over D-Bus |
| Desktop: a second start | ~~Ran a second copy: two live connections, and every reminder rang twice~~ fixed 2026-10-09: the second start shows the first one's window and exits |
| Desktop on Windows and macOS | ~~The first notification balloon added a second Kadans icon next to the tray's own~~ fixed 2026-10-09: balloons use the app's icon (not run on those systems yet) |
| Desktop: the installed `.deb` | ~~The window's X11 class (`app-kadans-desktop-MainKt`) matched no launcher, so docks showed a generic icon, and the menu listed Kadans under "Unknown"~~ fixed 2026-10-09: the class is the launcher's name, under Office |
| `tools/smoke/*_flows.py` | ~~task, notification and pomodoro scripts logged in as `admin`, which has MFA in the dev database, and crashed on the challenge~~ fixed 2026-09-17: they default to the `smoke` user like the budget script, `[username] [password]` override |
| `tools/smoke/identity_flows.py` | ~~Not re-runnable: it registers `alice` and never removes her, so a second run against the same database fails at step one (`DuplicateUserName`)~~ fixed 2026-09-18: a fresh `alice<timestamp>` per run |
| Budget: `RecurringTransactionJob` | ~~Took 500 due rules per pass with no order (EF warned "row limiting operator without an 'OrderBy'" in the production log). Every active rule is due on every pass, so past 500 rules the same ones could be skipped each time~~ fixed 2026-09-30: least recently materialized first, never-materialized before all |
| Identity: emailed-link keys | ~~ASP.NET Core Data Protection kept its key ring in the container's home folder: every `docker compose up -d --build` would have generated new keys and made every confirmation, reset and email-change link already sent invalid~~ fixed 2026-09-30: keys in `identity.data_protection_keys`, encrypted (`KeyRingEncryption`) |
| Identity: `GET /auth/confirm-email` | ~~A broken or expired confirmation link answered with a JSON problem – what a person clicking it in a mail client saw~~ fixed 2026-09-30: a page in the account's language, like the email-change link |
| Tasks: reminder timing | ~~Production reminders came up to 60 s late: only `appsettings.Development.json` set `Tasks:ReminderIntervalSeconds` (10), and the code default was 60~~ fixed 2026-09-30: the default is 10 s |
| Tasks: reminder text | ~~A 15-minute lead read "in 14 min" and an hour "in 59 min": the time left was rounded down, and a pass always lands a few seconds after the notify time~~ fixed 2026-09-30: rounded up to the minute |
| Tasks: `PUT /todos/{id}` | ~~`notifyBeforeInMinutes` had no upper bound (a huge value overflowed the date arithmetic into a 500), and an update could blank the title~~ fixed 2026-09-30: a lead is at most 30 days (code 10052, create and update), and the title is required |
| SharedKernel: `RecurrenceSchedule` | ~~Ical.Net 5.2.3 never returns when it expands an hourly or minute rule across an autumn DST change in local time (Port-au-Prince 2026-11-01, Paris 2026-10-25; spring changes and daily rules are fine). The horizon job, creating such a todo, or a calendar spanning the change would hang with a CPU core spinning, and the 30-day horizon would have reached 1 November on 2 October~~ fixed 2026-09-30: hourly, minute and one-time rules are expanded in UTC; the smoke script checks the next fall-back |
| SharedKernel: `RecurrenceSchedule` | ~~A one-time todo at the second 01:30 of a fall-back night (01:30 EST, after 01:30 EDT) never materialized: local time named the first 01:30, an hour before the start, and it was filtered out~~ fixed 2026-09-30: a one-time rule is its own instant |
| Budget: `RecurringTransactionJob` | ~~A pass created at most 100 transactions per rule, then moved the marker to now: a rule backdated by more than 100 occurrences (the app's date picker allows past dates) silently lost the rest~~ fixed 2026-09-30: the next pass resumes after the last one created, and exhaustion is judged from there |
| Identity: lockout | ~~The 15-minute lock after 5 wrong passwords was handled as a deactivation: the next refresh of each of the owner's sessions ended it, Google sign-in and the reset email were refused, and the owner was told the account was deactivated. Anyone who knew a username could sign its owner out of every device that way~~ fixed 2026-10-02: that lock only guards sign-in (429 / 10054), and the reset link lifts it |
| Identity: external sign-in | ~~Account takeover prepared in advance. A Google sign-in with a verified address was linked to any account with that address, even one whose address was never confirmed, and password login does not require confirmation. So someone could register a victim's address with their own password, wait for the victim's first Google sign-in, and keep reading the victim's data with the password (2FA, devices and sessions they had set up stayed too). A sign-in with an unverified address was also stored on a new account, squatting that address~~ fixed 2026-09-30: the verified owner takes the unconfirmed account over after everything the registrant set up is removed; without a verified address nothing is linked or created |
| Identity: email change | ~~The emailed link pointed at `POST /users/me/email/confirm`, which needs a bearer token – no mail client or browser could ever complete it, so an email change could not be finished by a person. Unnoticed because the smoke script scraped the token from the log and called the API itself~~ fixed 2026-09-18: anonymous landing page, and the smoke script now opens the link like a browser |
| `Models/RecurrenceRule.cs` (old engine) | ~~Wrong hour for non-UTC offsets, DST not representable, `Interval > 1` misaligned~~ replaced by `RecurrenceSchedule` (Ical.Net) in Phase 0 |
| `Models/RecurrenceRule.cs` `CreateOneTimeRule` | ~~NRE in `GetOccurrences` (no ByHour/ByMinute)~~ fixed in Phase 0 |
