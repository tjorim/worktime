# Changelog

All notable changes to Worktime are documented in this file. It is written by hand and is the source
for the GitHub release notes and the in-app "What's New" dialog.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). Releases use CalVer
(`YYYY.M.MICRO`); entries before 2026.7.2 are SemVer. The root `VERSION` file is the single source of
truth: `node scripts/release.mjs bump` writes it everywhere and turns `[Unreleased]` into the next
release, and `node scripts/release.mjs check` (run by CI and by the release workflow) verifies that the
two agree. See "Release" in `AGENTS.md`.

Entries under `### Internal` (backend, infrastructure, CI, dependencies) are left out of the app's
dialog. Start a bullet with a scope such as `**Android:**` to limit it to one client or area; the
allowed scopes are listed in `release.config.json`, and `check` validates `[Unreleased]`. The dialog
shows the `### Planned` bullets under `[Unreleased]` as "Coming soon".

## [Unreleased]

### Planned

- Calendar export (.ics format)
- Cross-schedule transfer overlap detection
- Mobile carousel for team browsing

## [2026.12.1] - 2026-12-29

### Added

- **Android:** Calendar shows your shifts, time off and public holidays by month. Tap a day for the details or to add time off.
- **Android:** Time off can be added, changed and deleted on the phone, including half days, periods and a fixed day every week. A deleted entry can be undone.
- **Android:** Log shows each day’s tasks and the week’s total against your scheduled hours. Correct start and stop times, add a task you forgot, or delete one and undo it.
- **Android:** A home-screen widget shows today’s shift, the next one and the running timer.
- **Android:** A running timer shows in the notifications with a live count. Stop it there or from the widget; without a connection, the time you tapped Stop is saved and sent later.
- **Android:** Reminders explain the notification permission on Today and link to system settings when notifications are blocked. Previously the app asked for it on launch, before sign-in.
- **Android:** Read release notes offline from “What’s new” in Account.

### Changed

- **Android:** A new design in Worktime’s colours, in light and dark. Today starts with your shift, how long it still lasts and the seven days ahead, followed by the timer. Saved tasks start with one tap. Pull down to refresh any screen.
- **Android:** Account opens from the top of the screen, puts sign-out and reminders first and tucks server details away.
- **Android:** Screen readers hear each tab once, can jump between screen and card headings, and are told when a loading, error or offline message appears. Error, sign-in and lock screens scroll and the offline banner wraps at large font sizes, so Retry stays reachable.
- **Android:** The tabs are Today, Calendar, Time off, Log and Team. Settings, work location defaults, label and template management, administration and account deletion are on the web, with links from Account. Links from older versions still open the right screen.
- **Android:** Reminder notifications show only a generic message on the lock screen and reveal the task name after unlocking. Signing out also clears reminders already in the notification shade.
- **Android:** Use the current API routes for tasks, templates, labels and work locations, and handle empty work-location preferences.
- Public holidays follow your office country, or the Netherlands if you don’t choose one. Set it under Settings > Features or in the welcome wizard; the calendar legend, the Gantt timeline, the statistics and the weekly summary show which country is used. If you had already chosen another office country, your holidays, weekly target and calendar feed change. Only nationwide holidays count.
- **Android:** Public holidays follow the office country from your web settings, and Calendar names that country.
- Current Status shows a public holiday or your own time off instead of the shift, without its hours and countdown, and Up Next skips the shifts you are off. If you start work anyway, your hours and end time stay.
- **Android:** Today and the home-screen widget show a public holiday or a full day of leave as a day off, and the next shift is the first one you work.
- **Pebble:** The watch shows a public holiday or a full day of leave instead of the shift.
- **MCP:** `get_current_status` includes today’s shift and why it is a day off, and `get_next_shift` skips public holidays and your own time off.
- Time Off uses entry, note and vacation consistently. The Flags column shows only modifiers, and calendar chips use readable labels for their details.
- Administrators can rename users in Settings. Recent activity shows the previous and new username, and members can still edit their own display name.
- Settings gives connections and recent activity their own sections and groups account data, device backups and .hday exports under Data. Activity shows time-off types and dates when available and distinguishes new work locations from updates.
- Dates and durations across the web app follow the selected language, with UK date order in English and consistent hour and minute units.

### Fixed

- **Android:** Starting a timer works again. The app offered the label as optional while Worktime requires one, so Start failed with a status code; it now asks for the label, and a label you create is selected for you.
- **Android:** The result of an action, including why it failed, appears at the bottom of the screen instead of in a card you had to scroll to.
- **Android:** Times follow your phone’s time zone instead of UTC, and the app reloads when you return to it after a while.
- **Android:** Home and Office are offered only once their countries are set. The app used to fill in the country from the phone’s language, which could record the wrong one.
- **Android:** Signing in without a connection says so.
- **Android:** No more “Sync checked at …” notification each time the app refreshes.
- **Android:** Signing out, an expired or revoked sign-in or switching accounts no longer leaves the previous account’s dashboard, actions or Time Off entries on screen, and late responses from the previous session are ignored.
- **Android:** App lock is decided before anything is shown: a cold start or resume after the idle timeout no longer flashes your data before the unlock prompt, and the “Waiting for confirmation…” state resets instead of sticking after a rotation or restart.
- **Android:** A failed refresh no longer hides a running timer or cancels scheduled reminders. Today keeps the last known timer and data with when they were last updated and a Retry, Start timer stays unavailable until the timer status is known, and connection and server errors explain what to do next.
- Time Off warnings identify the overlapping entry and dates. The month calendar flags only affected days, and specific dates take priority over date ranges and weekly entries.
- The weekly target and vacation statistics count the same public holidays as the calendar and the iCal feed. They used to follow the home country, so a day could be a holiday in one place and a working day in the other.
- Time off statistics count only leave in the headline total and show attendance, markers, business trips and courses separately.
- Clarify time-tracking form hints, weekly label charts, calendar indicators and schedule codes. Keep mobile navigation and quick actions clear of the content, and reserve start-up sync notifications for errors.
- The Gantt timeline opens just before the earliest unfinished task, restores the saved zoom and explains weekend, public holiday and time-off shading. Bar labels update when tasks are renamed.
- Unified Calendar shows public holidays with their country, and mutes the shift on those days like the month calendar.
- Unified Calendar shows time off on the correct dates, with translated type names, notes, flags and colours that match the other calendars.
- Release notes hide internal and Android-only changes from the web app and translate all standard category headings.

### Internal

- The MCP `get_public_holidays` tool defaults to the user’s office country and accepts every country the app offers. New Year’s Day in Great Britain counts as a nationwide holiday.
- Clocking out from the Pebble watch and the MCP `stop_time_entry` tool look up the running task under the task lock, so they no longer overwrite a stop made on another device at the same moment.
- Add `POST /api/time-tracking/tasks/{task_id}/stop`, which stops a timer once: a timer that already has a stop time keeps it, so a stop sent late by the Android app cannot replace one made elsewhere.
- Add `GET /api/read-models/shifts`, the user's own shifts for up to 400 days, so the Android calendar does not need its own copy of the rosters. Deploy the backend before releasing the Android app that uses it.
- Unit tests compile the translations to a directory of their own, so running them no longer breaks a type check, build or browser test in the same checkout.
- `uv run pytest` runs the full backend suite in parallel, as CI already did; a selection of tests still runs serially.
- Every backend test run gets a SQLite file of its own, so runs in two worktrees at the same time no longer share one.
- Browser tests get a port of their own per checkout and always start their own server, so a local run no longer tests the app of another worktree.
- Remove 12 deprecated REST operations and seven deprecated `user_id` fields from REST and shared MCP records. Clients should use the current routes in the backend guide. Sync records are unchanged.
- The Playwright suite runs against builds of the app instead of the dev server, with four workers in CI. The two servers it starts no longer write the Paraglide messages at the same time, which used to fail whole runs.
- **Android:** Work locations now use the date as their identifier and accept responses with or without the deprecated ID.
- Tighten account-owned database records and time-tracking labels, remove retired fields, and store Gantt dependencies as structured IDs. Sync responses use the date or entry ID for work locations and time off. Work-location REST and MCP responses now omit the deprecated record ID. Older Android builds that require it can no longer read work locations.
- Cap the browser test job at 30 minutes and stop a pull request run after three failures, so an app that fails to load no longer occupies a runner for hours.
- CI and release checks take the backend's Python from `actions/setup-python`, so a new Python patch release no longer depends on uv knowing it.
- CI runs the backend tests with one worker per CPU (`pytest -n auto`), each worker on its own test database.
- Write Paraglide messages as real files in both the dev server and the build, so a Vite build running beside the dev server no longer breaks it and the browser tests pass again.
- Behind the proxy configured in `RATE_LIMIT_TRUSTED_PROXY_IP`, the backend takes the request scheme from `X-Forwarded-Proto`, so trailing-slash redirects use `https` instead of `http`.
- The API rate limiter trusts `X-Real-IP` only from the proxy address in the new `RATE_LIMIT_TRUSTED_PROXY_IP` setting, and the backend image runs Uvicorn with `--no-proxy-headers`. A deployment behind a proxy must set it, or all visitors share one limit.
- Remove about 170 tests that could not fail, repeated another test or the types, or checked that removed features were gone. Browser specs whose checks do not depend on colour run in light mode only; `E2E_REVIEW=1` restores dark mode and the review screenshots.
- Let `fake-indexeddb` use a caret range like the other test dependencies; the lockfile still fixes the version.
- CI runs all Android checks in one Gradle invocation with the build cache on. The Compose tests build their APKs while the emulator boots.
- **Android:** Remove the label update/delete, template create/update/delete, work-location default and account-deletion code that the companion navigation change left unreachable, with its tests. Today still reads templates, labels and work-location defaults and creates labels.
- Bind MCP OAuth access tokens to the canonical public MCP URL (`MCP_RESOURCE_URL`, replacing `MCP_BASE_URL`), with a separate audience for the REST API (`OIDC_AUDIENCE`, now required when MCP is enabled). Reconnect OAuth clients after the Keycloak cutover.
- Standardise REST routes, use PATCH for partial updates and expose typed sync items and results. (#1988)
- Keep generated API schema files out of CodeRabbit reviews so large API changes stay under its file limit. Reviews remain on request only.
- Frontend unit tests that need no browser run in plain Node (Vitest project `logic`), and CI uses every CPU for the rest.
- Reject member username changes with a stable API error and skip reserved usernames when provisioning new OIDC accounts.
- Validate versioned account preferences and store theme, notification settings and navigation state on the device. Existing browser settings migrate when the app opens.

- Use one request-timing middleware for both timing headers and metrics, align MCP, router and calendar module names, and split sync code into smaller modules. Keep parsed .hday events at the file and helper boundaries.
- Remove unused web translations and vacation allowance references, and check message usage in CI.
- Index the current documentation, archive finished migrations and old plans, and save browser review screenshots to ignored test output (#1993).
- Readiness answers `{"status": "ready"}` (200) or `{"status": "not_ready"}` (503) like the other three apps, instead of `ok`/`degraded`; the `auth` and `database` detail keys and the status codes are unchanged. One `ApiHTTPException` handler is gone because the framework HTTP handler already serves it.
- Give every API error one body shape (additive): an unhandled exception answers `{"detail": "Internal server error", "code": "internal_error"}` with `X-Request-ID` instead of Starlette's plain text, framework errors (unknown route, wrong method, a missing credential) keep their `detail` and gain a `code` (`not_found`, `method_not_allowed`, `unauthorized`, `forbidden`, `bad_request`, else `http_<status>`), and 422 validation errors keep the `detail` list but drop the submitted `input` and `ctx` and gain `code: "validation_error"`. Documented in `docs/api-errors.md`; the generated API types are unchanged.
- Add the shared quality baseline of the four apps: an error-contract test on the assembled app, a security-header and CORS test, the health summary names its probes (`liveness_endpoint`, `readiness_endpoint`; `links` stays), the access log is one JSON line with a validated `X-Request-ID` and the route template (never the raw path), backend and frontend coverage floors enforced in CI (`pytest-cov`, `@vitest/coverage-v8`), `.editorconfig`, a working `.gitattributes` and `.dockerignore`, `hatchling` pinned, and CodeQL moved to GitHub's default setup (the `codeql-*.yml` workflows are gone).
- Reorganise the backend source into the layout shared by the four apps (`docs/ARCHITECTURE.md`): `schemas.py` and `database/models.py` become the `schemas/` and `models/` packages with one module per domain, `config/`, `request_limits.py` and the `utils/` helpers move into `core/`, `database/` becomes `db/`, `audit/`, `cache/` and the SSE manager move into `services/`, and the backend tests mirror `app/`. No behaviour or OpenAPI change.
- Reorganise the frontend source into the layout shared by the four apps (`docs/ARCHITECTURE.md`): `app/` (shell, router, providers), `features/<domain>/` (auth, calendar, gantt, legal, onboarding, pebble, schedule, settings, status, sync, time-off, time-tracking), `components/`, `hooks/` and `lib/<topic>/` (`utils/`, `data/`, `db/`, `constants/`, `contexts/` and `pages/` are gone), and mirror it in `frontend/tests/`. Moves and import rewrites only; no behaviour change.
- Align tooling, CI and docs with the other apps: type-check tests and E2E specs in `pnpm typecheck` (`typecheck:tests` and `tsconfig.test.json` are gone), run the roster fixture guard from `typecheck` as `fixtures:check`, drop the duplicate `check-bundle-budget` script, share the Vitest, oxlint and oxfmt ignore lists, move frontend and backend dependencies to the newest versions the apps use (pnpm 12.21.0, TanStack Query 5.108, FastAPI 0.162.5, ruff 0.17.5, ty 0.0.105, SQLAlchemy 2.1.9), run `check-message-parity` and `ui:check` in one `Frontend / Checks` CI job, and give `AGENTS.md`, `README.md` and `backend/README.md` the same section skeleton.
- Document existing running-task 204 and time-off upsert 200 responses, and validate successful backend test responses against OpenAPI.
- Enforce generated API contracts in shared, test-local and browser fixtures; typecheck E2E fixtures and remove obsolete mock-only endpoints.
- Remove `.github/dependabot.yml`: Renovate (shared `tjorim/renovate-config` preset) is the only dependency updater now. Dependabot security alerts stay on.
- Check the formatting of workflows, scripts and the root JSON files in CI (`pnpm format:repo:check`), as the other apps do; `renovate.json` was reformatted to match.
- Rename the release workflow to `release.yml` and give it the shared job graph used by every app (`validate`, the backend and frontend checks, `draft`), with a read-only default token that only the draft job can write with.
- Report the built source commit alongside the app version in the health response; VPS builds receive the full commit from the shared deployment tooling (tjorim/apps#345).
- Mock holiday reads in browser tests that cannot use MSW so they run without a backend.
- Mock account and background sync requests in authenticated route-loading tests that block service workers.
- Declare a response model on every JSON route (health, metrics, the holiday proxies, the MCP capability manifest and the Web Push key were untyped) and fail the backend tests when a route lacks one, so the OpenAPI document can drive generated frontend types (#2031).
- Commit the backend's OpenAPI document as `frontend/openapi.json` and fail the backend tests when it is stale; regenerate it with `uv run python -m app.openapi_export` (#2031).
- Generate the frontend API types from that document with a pinned Orval (schemas only, one file per schema in `frontend/src/api-schema/`), named for the screens in `frontend/src/api-types.ts`. `pnpm api:generate` rewrites them and `pnpm typecheck` runs `pnpm api:check`, so a stale generated type fails CI (#2031).
- Replace the hand-written API record types (sync wire format, account, API tokens, integration clients, audit trail, holiday proxies, read models) with the generated ones, and type the mock server handlers against them. Doing so corrected mock fixtures that had drifted from the API: sync labels and tasks without `client_updated_at`, public holidays without `countryCode`, and an undefined date in the dashboard read model (#2031).
- Mark response fields that have a default as required in the OpenAPI document (`ResponseModel`, `json_schema_serialization_defaults_required`), so a generated client type is `token_preview: string | null` instead of `token_preview?: string | null` for a field the API always sends. Only the schema changes: the responses are byte-identical, and a test lists the few fields the wire really omits (#2031).

## [2026.11.1] - 2026-11-10

### Added

- Appearance: device appearance controls and a global reduced-motion setting
- Time off: you are warned about overlapping entries, without blocking the save
- Work location: choose and validate ISO countries
- Team schedule: specific load errors, an empty-team state and recent team IDs
- Settings: labels can be reassigned before they are deleted, unavailable settings explain why, and a team reset can be undone
- Month grid: a keyboard navigation model, and the timer now starts at zero

### Changed

- The interface moved off Bootstrap and Sass to shared Base UI and shadcn components across the calendar, time tracking, Time Off, Gantt, settings, account and onboarding screens
- Pickers use owned Base UI comboboxes instead of react-select
- Faster loading: secondary routes, the welcome wizard and the schedule tab load on demand
- Account page order is clearer and its disabled actions are explained inline
- Weekly Summary is folded into the existing view

### Fixed

- Time tracking: overnight tasks are recorded without manual splits, weekly reports count only elapsed hours, labels are required on every task entry point, and validation is enforced in the API
- Time off: notes are bounded and cannot inject hday lines, and imported entries are previewed and merged
- Sign-in: concurrent and proactive 401 token renewal is shared, preferences are isolated on shared browsers
- Sign-out revokes Web Push subscriptions
- Sync: queued writes are shown, account load failures are grouped, and undated preferences are no longer re-pushed
- Stats count scheduled leave and reduce weekly hour targets
- Gantt dependencies are validated and cleaned up when their targets are deleted
- Calendar and Schedule-X: local times and display preferences are respected, and task dragging stays compatible with v4
- Local backup replacements are validated and links are preserved
- **Android:** Keeps sessions through transient token refresh failures
- **Android:** Validates OIDC discovery endpoints and refuses redirects
- Accessibility failures in the calendar, Gantt and daily tracking views are fixed

### Internal

- Backend: stable error codes alongside the error detail on every router
- Local development: local member identities for testing roles
- Backend and containers run on Python 3.15; the toolchain is aligned on Node 26 and pnpm 12
- Slow requests are logged with per-request timing
- Rate limits are shared across route IDs and methods and apply to included routers; mounted ASGI apps no longer fail with a 500
- Account deletion runs inside the existing transaction

## [2026.9.3] - 2026-09-29

### Added

- Time Off, Gantt and the admin user list are now searchable, sortable and paged: click a column header to sort (again to reverse, a third time to reset), type in the search box to filter across every visible column, and long lists are split into pages of 20 with a rows-per-page choice
- Gantt table: dependencies are now buttons that jump straight to the task they point to, and a new "Required by" column shows the tasks that depend on each one, so you can walk the chain in both directions; a search that hides the target clears itself first
- Gantt table: End, Label, Progress and Logged time are sortable too, not just Name and Start
- Team schedule: hovering or focusing a day with time off opens a small card with the person, the date and each event's type, title and morning/afternoon — and those days are now reachable with the keyboard and announced by screen readers, so the event type no longer depends on colour alone
- Team schedule: the grid opens scrolled to today, month names stay visible while you scroll through their days, and the first and last day of a range are capped so it reads as one block
- Team schedule: half days now show which half is off — the left half is filled with ◐ for the morning, the right half with ◑ for the afternoon, matching the Time Off table
- Team schedule: legend now lists every look the grid can show, including Other, Weekend event, and Morning/Afternoon off

### Changed

- Team schedule: the team ID field now lives in the grid's header next to the month navigation instead of in its own card, so the grid starts much higher on the page; long names are cut with an ellipsis (full name in the tooltip) and the name column is narrower on phones
- Team schedule colours: "Available" days are now neutral so time off stands out, "Other" is slate grey and weekly days off are brown (they were two near-identical blues alongside In office), and dark mode uses brighter versions of the same hues so every type stays distinguishable

### Fixed

- Event type names (Holiday, Business trip, Sick leave …) in the Time Off table, month calendar and event dialog are now translated instead of always being English
- Time Off entries are now ordered strictly by start date — single days used to be listed first and every date range after them
- Team schedule: "In office" days were invisible in dark mode, days with more than one event only showed the first, and the legend swatches for Available and Weekend didn't match the grid
- Team schedule: weekend and today column headers were faded or pale-on-pale and hard to read

## [2026.9.2] - 2026-09-06

### Added

- hday-helper now builds a Linux binary too, with a systemd unit file for running it as a background service (no tray icon on Linux — see the Windows entry below for that)

## [2026.9.1] - 2026-09-06

### Added

- hday-helper now runs from a Windows system tray icon instead of an open console window — tinted green/gray/red to reflect share status at a glance, with a menu for opening its status page, settings, and logs, plus restart/quit (set HDAY_HELPER_NO_TRAY=1 to keep the old console-only behavior)

## [2026.8.9] - 2026-08-25

### Added

- Android now learns about a newly-created or rescheduled planned task even while closed, via a silent push signal that just prods it to re-check — the reminder itself still fires locally, the same way it already did

## [2026.8.8] - 2026-08-25

### Added

- Reminder for upcoming planned time-tracking entries: a task logged ahead of time (e.g. "2pm: Team meeting") now nudges you about 10 minutes before it starts, on the web app and Android

### Changed

- Removed the shift-start reminder (lead time, quiet hours, and its own push subscription plumbing) — most people are already at work by the time it fires. The Notifications setting now controls the new planned-task reminder instead

## [2026.8.7] - 2026-08-25

### Added

- The iCal feed now tags shift and time-off events with a color hint (RFC 7986 COLOR), so calendar apps that support per-event colors (e.g. Apple Calendar, Thunderbird) can show them distinctly
- Time Tracking now shows a heads-up when the selected day is marked as full-day time off, and setting a work location on such a day shows a similar note — both purely informational, logging time or a location still works exactly the same

### Fixed

- A full-day time-off entry no longer leaves a duplicate shift event in the iCal feed alongside it
- Fixed a bug that could sign you out even after a successful silent session renewal: the retried request was reusing the old, already-expired token instead of the freshly renewed one
- The sync status badge's spinning icon no longer freezes mid-animation while syncing a nonempty outbox — the common case, since a sync is usually triggered by having queued changes in the first place
- Adding, editing, or deleting an entry now refreshes the sync status badge (and its "last synced" time) right away, instead of leaving it showing a stale time until something else happened to trigger a pull
- Fixed a data-loss bug: an entry added in the brief window before your session finished reloading could silently disappear once sync caught up, since nothing recorded that it still needed to reach the server. It's now queued the same way an entry made while offline already was
- The calendar's shift badge no longer shows the day's regular working shift in full color on a day you actually have off (time off or a public holiday) — it now falls back to the same muted style as a scheduled day off, matching the iCal feed
- Fixed a long-press on a calendar event (opening its context menu) on touch devices also opening the View Event dialog on top of it, from the tap that mobile browsers still send after the touch sequence ends

## [2026.8.6] - 2026-08-19

### Added

- The app now offers to install itself as a PWA after a bit of engagement (a few visits, a little time in the current one) via a dismissible toast, plus a manual "Install App" action in Settings > About (#273)

## [2026.8.5] - 2026-08-19

### Added

- Shift reminders now work even when Worktime isn't open: turning on Notifications registers a push subscription, and the backend sends a reminder before your next shift via your browser's push service. Configurable lead time (15m/1h/2h) and quiet hours are shared with the existing in-app reminder (#271)

## [2026.8.4] - 2026-08-19

### Added

- The web Notifications toggle in Settings now does something: turning it on asks your browser for permission and shows a reminder about 15 minutes before your next shift starts, while the app is open (#1112)

### Changed

- The mobile tab bar now shows labels stacked under the icons instead of hiding them, and the Calendar, Unified, Schedule, and Time Off tabs use distinct icons instead of four near-identical calendar variants (#1128)
- Month calendar cells now size to their content instead of reserving a fixed 140px (110px on mobile), so a full month fits on screen without scrolling (#1127)

## [2026.8.3] - 2026-08-18

### Changed

- The Current Status card now shows only a compact one-line summary outside the Calendar and Schedule tabs, expandable back to the full card, so tab content is visible without scrolling (#1126)

### Fixed

- "Up Next" no longer duplicates "Today" when they resolve to the same date and shift (#1126)

## [2026.8.2] - 2026-08-01

### Fixed

- Android release builds now authenticate with the dedicated Worktime Android OIDC client (#1039)

## [2026.8.1] - 2026-08-01

### Changed

- Settings now presents one unambiguous Sign In action while self-service registration remains disabled (#1029)

### Fixed

- Permission-denied (403) responses no longer destroy a valid OIDC session; only authentication failures trigger session recovery (#1029)
- Successful silent renewal no longer produces recurring session-expiry warnings, while real expiry and renewal failures offer a durable Sign In action (#1029)
- Pebble pairing distinguishes sign-in from watch connection and recovers from failed login attempts inside the configuration webview (#1029)
- Android interactive logout waits for the Keycloak end-session flow before clearing local state (#1029)

## [2026.7.2] - 2026-07-28

### Added

- Pebble Time 2 companion app for shift and active-task glances plus clock in/out, paired through an authenticated web flow using revocable pebble:read/pebble:write credentials (#1005, #1026)
- Pebble emulator, offline-state, credential-rotation, and live HTTP validation coverage, with a display-only cache that keeps the last dashboard visible while the phone is offline (#1026)

### Changed

- Account and sync settings are combined, user management has its own section, and time-tracking configuration now lives under Settings (#1002, #1003)
- Gantt tasks can be linked to time-tracking labels (#998)

### Fixed

- MCP now accepts dedicated Keycloak service-account tokens alongside interactive user tokens
- Unified Calendar no longer reports that no roster is configured when a roster is available (#1004)
- Pebble account changes, delayed responses, repeated actions, expired cached state, and reconnect refreshes no longer leak or replay stale data across credentials (#1026)

## [2026.7.1] - 2026-07-22

### Changed

- Versioning: switched from SemVer to CalVer (YYYY.MM.MICRO). The repo-root VERSION file is now the single source of truth for the app version, synced to frontend/package.json and read at runtime by backend/app/version.py; Android's versionName/versionCode are derived from it at build time (#993)

## [4.7.1] - 2026-07-22

### Added

- Roster Calendar as Default: The purpose-built shift-roster view is the default Calendar tab again; the Schedule-X unified calendar is now an opt-in feature under Settings > Features (#958)
- Flexible 9-5 Finish Time: Configurable finish time for the 9-5 day shift status (#968)
- Keyboard Shortcuts Overlay: Global '?' shortcut opens a keyboard shortcuts overlay (#971)
- Undo Toasts: Destructive deletes now show an undo toast instead of deleting immediately (#972)
- PWA Foundation: Web app manifest and service worker added (#975)
- Gantt Task Picker: Time-tracking entries can now link to a Gantt task via a searchable picker, gated on task existence (#977, #978)
- Gantt Logged Time: Logged time now surfaces in the Gantt table column and chart popup, with editing/unlinking from the task modal (#981, #982)
- Unlinked Entry Warning: Deleting a Gantt task now warns about time-tracking entries still linked to it (#979)
- Per-Client-IP API Rate Limiting: Configurable via RATE_LIMIT_ENABLED/RATE_LIMIT_DEFAULT

### Changed

- Main Tab Navigation: Icon-only on phone-width screens (#974)
- User Registration: POST /users/register now requires admin auth, closing a username-squatting hole

### Fixed

- SSE Live Sync: Fixed live sync being silently broken since startup due to a cookie/Bearer auth contract mismatch; switched to a maintained SSE client library
- Sync Push Hardening: Fixed several sync push bugs that could 500 or silently corrupt data (label collisions, dangling Gantt references, cross-user UUID collisions, clock-skew timestamps, negative-duration tasks)
- Cursor-Advance Race: Fixed a race after push that could permanently skip another device's concurrent edit
- Outbox Retry Timer: A failed background sync push now correctly surfaces a sync error and schedules a retry
- Toast Announcements: Toasts are now announced to screen readers and can be dismissed manually (#970)
- Keyboard Shortcuts: Fixed shortcuts colliding with browser-reserved key combos (#973)
- Duplicate Landmarks: Fixed nested duplicate main landmarks on the home route (#967)
- Gantt Progress Bar: Fixed invisible 0% progress bar and unlocalized dates in the Gantt table view (#980)
- Time Off Table: Fixed a duplicated holiday flag (#983)
- Username Enumeration: GET /users/by-username/{username} now returns 404 instead of 403 for another user's username

#### Sync, Account Safety, and API Hardening

A hardening-focused release: fixes a pull-cursor race that could permanently drop concurrent pushes, a label-delete conflict loop, and silent reverts of REST/MCP edits; caps and auto-chunks oversized sync push batches; coalesces the offline outbox by natural key; and centralizes sync_changed SSE broadcasting so MCP and REST writes notify connected clients. MCP audit logging now never raises and dispatches to a background thread; MCP summary/list tools are bounded so an unfiltered call can't dump a user's entire history into the model's context. Added pagination to the time-tracking/work-locations/gantt-tasks list endpoints, enabled pool_pre_ping so dead pooled connections recover after a Postgres restart, added composite indexes matching actual sync/query shapes, and refreshed the OIDC JWKS cache hourly in the background.

## [4.7.0] - 2026-02-21

### Added

- Cross-Border Work Tracking: Configure home and office countries to track where you work each day directly from the calendar context menu
- Work Location Indicators: Home and office icons on calendar day cells for days with an explicit location set
- Work Location Summary Bar: Weekly home/office/other counters shown above the calendar
- Work Location Year Summary: Annual grouped totals table with one-click copy for tax reporting
- Work Location Storage: Per-year localStorage persistence for work location overrides with year-boundary support (year ± 1)
- Settings Migration v3: Adds homeCountry, officeCountry, and enableCrossBorderTracking with safe defaults for existing users
- Shift Remaining Countdown: Progress bar and urgency indicators showing time remaining in the current shift (#284)
- Calendar Keyboard Accessibility: Full keyboard navigation and touch support for the monthly calendar grid (#281)
- Accessibility Improvements: Screen reader enhancements, focus management, and ARIA label coverage across components (#282)
- Calendar Overflow: '+N more' events indicator is now interactive and opens an event list (#303)
- Teams-at-a-Glance Summary: GenericStatus now shows a compact overview of all teams' current shifts (#302)
- TransferView Enhancements: Summary metrics, past-row styling, and loop optimization for transfer analysis (#301)
- TransferView Accordion Grouping: TransferView now groups history into Next 7 Days, Next 30 Days, Further Ahead, and Past Transfers sections
- UpcomingShiftsList Component: Added UpcomingShiftsList to surface upcoming shifts in transfer workflows
- RecentTransfersList Component: Added RecentTransfersList for reusable transfer history rendering
- NullableScheduleOption Type: Exported NullableScheduleOption for consistent optional schedule typing across schedule-aware logic
- shiftCalculations Visual Centralization: Centralized shift emoji/class visuals in shiftCalculations to keep shift display metadata consistent
- ScheduleDetailModal Enhancements: Progress visuals and weekly metrics panel (#299)
- EventModal: Cancel button and reset confirmation in edit mode to prevent accidental data loss (#304)
- TimeTrackingWeeklyView: Live-updating weekly totals for running timers (#297)

### Changed

- Calendar Context Menu: Includes Work from Home, Work from Office, and Clear Work Location actions when countries are configured
- Settings Panel: New cross-border setup with tracking toggle and country selectors for home and office locations
- 2-shift Onboarding: Description updated to mention teams for clarity (#298)
- Schedule Labels: Removed 'coming soon' labels for 2-shift and weekend shift schedules (#283)
- Task Rows: Restored inline edit/delete buttons for quicker task management (#279)
- 2-shift Reference Date: Aligned with existing roster anchors for accurate calculations (#231)

### Fixed

- useLocalStorage: Re-reads storage when the key changes between renders, preventing stale values after year transitions
- Night-Shift and Pre-Shift Countdown: Corrected countdown display for night shifts and pre-shift transitions (#294)
- TeamScheduleView: Fixed misaligned legend colors and weekly off mapping (#290)
- Legacy .hday Parsing: Fixed parsing of missing holidays in legacy holidaytool format (#289)
- SettingsPanel: Fixed footer layout and dark mode badge contrast (#285)
- ScheduleDetailModal: Fixed horizontal scrollbar on hover (#233)

#### Cross-Border Work Location Tracking and Calendar Improvements

Added per-day work location tracking (home/office/other) with country codes stored in `worktime_work_locations_{year}` localStorage keys. A new useWorkLocationStorage hook manages three-year buckets (prev/current/next) and exposes set/clear/get methods. WorkLocationMap (Map<string, WorkLocationInfo>) flows from the hook through CalendarView into MonthCalendar and DayCell. LocationSummaryBar provides current-week home/office/other totals, and LocationYearSummary provides grouped annual totals with copy-to-clipboard export support. Settings state schema v3 now includes homeCountry, officeCountry, and enableCrossBorderTracking defaults/migration support. New types in src/types/countries.ts and src/types/workLocation.ts; new utilities in src/utils/workLocationUtils.ts. Additionally includes a round of calendar UX improvements merged from main: shift countdown, keyboard accessibility, interactive overflow, TransferView/ScheduleDetailModal enhancements, and several bug fixes.

## [4.6.1] - 2026-02-14

### Changed

- 2-shift Roster Completion: Added full 4-team support rotation with working-weekend day shifts and explicit week-53/week-1 continuity coverage (2653 → 2701)
- Team Schedule Viewer: Added grouped sections and team API-backed data loading so teams are organized clearly and schedule availability updates from integrated team data (PR #216)
- Windows Delivery: Added a Windows executable build-and-delivery pipeline so users can download and run Worktime directly as a native `.exe` package (PR #218)
- Time Tracking Totals: Break deduction is now applied in totals calculations, so tracked hours shown in daily/weekly summaries reflect net worked time after breaks (PR #221)

## [4.6.0] - 2026-02-09

### Added

- Time Tracking Tab: New main tab with daily task tracking, quick timer, labels, templates, and weekly analytics
- Daily Task Tracking: Add, edit, and delete tasks with time ranges, label assignment, and overlap detection
- Quick Timer: Start/stop timer for current tasks with running-task guard and short-timer discard confirmation
- Time Tracking Labels: Custom labels with color picker, contrast-aware text, and JSON import/export
- Time Tracking Templates: Reusable task patterns for quick entry with modal editor and JSON import/export
- Weekly Overview: Analytics dashboard with key metrics cards (total hours, average daily, days tracked, top category), daily breakdown chart with circular progress, and category breakdown
- Timeline Progress Bar: Visual timeline replacing progress bar, showing task segments colored by label with proportional widths
- Label and Template Management: Full CRUD panels with usage tracking, validation, and raw JSON editor
- Reusable EmptyState Component: Shared empty state with Bootstrap icons, descriptions, and call-to-action buttons across all Time Tracking views
- Integration Tests: Comprehensive integration tests for TimeOffView, TimeTrackingView, CalendarView, and WelcomeWizard workflows
- State Migration v2: Vacation allowance migrated from single amount to per-year yearlyAmounts with automatic seeding from previous value
- Migration Error Recovery: Fallback mechanism preserving raw state backup when migrations fail, with hasMigrationError flag for user-facing alerts

### Changed

- ShiftTimeline: Now handles single-team schedules and parallel shift scenarios correctly
- SCSS Architecture: Split main.scss into 4 focused partials (_variables, _shifts, _calendar, _utilities) with --wt-* custom property naming
- WelcomeWizard: Extracted into configuration-driven navigation with separate step components (WelcomeWizard.tsx simplified significantly)
- TimeOffView: Refactored from 882 to 469 lines by extracting components (EventTable, TimeOffToolbar) and hooks
- Onboarding Flow: Extended with time-off and time-tracking setup steps and feature toggles
- User State: Added lastUsed group for persisting active tab, view preferences, and ephemeral UI state separately from settings
- Vacation Allowance: Restructured to use yearlyAmounts per-year breakdown instead of single amount field
- Time Utilities: Switched to dayjs for time formatting in time tracking components
- classnames to clsx: Migrated conditional class name utility across all components

### Fixed

- ISO Week Year: Corrected all ISO week year calculations for accurate reporting near year boundaries
- Dark Mode: Fixed various theme issues using bg-body, bg-body-tertiary, and Bootstrap CSS variables instead of hardcoded colors
- Accessibility: Added aria-hidden to decorative icons, aria-describedby for form controls, contrast-aware label text colors
- Selection State: Fixed stale selection indices after single-item deletion in TimeOffView
- Wizard Navigation: Fixed various flow issues in change-team and change-schedule modes

#### Time Tracking Feature and Major Refactoring

Added a complete time tracking system with 16 component files in src/components/timeTracking/, a useTimeTrackingStorage hook for localStorage persistence, and timeUtils for time calculations. A new TimeTrackingView was created as the main container with daily/weekly/config tab navigation. This includes TimeTrackingDailyView (for task entry, timeline progress bar, and daily task list), TimeTrackingWeeklyView (for an analytics dashboard with circular progress charts and category breakdown), and TimeTrackingConfigView (for labels/templates management and JSON import/export). The SCSS was refactored into 4 partials with a --wt-* variable naming convention. WelcomeWizard was extracted into a configuration-driven system with separate step components, and TimeOffView was reduced from 882 to 469 lines. State migration v2 was added for yearly vacation amounts, including migration error recovery with a raw state backup. Finally, comprehensive integration test suites were added for TimeOffView, TimeTrackingView, CalendarView, and WelcomeWizard. All 1057 tests are passing.

## [4.5.2] - 2026-01-30

### Added

- Weekend Shift Schedule: Enabled the weekend-only rotation pattern as a selectable schedule type
- Roster-Specific Shift Definitions: Each schedule now defines its own shift times, display codes, and names independently
- Roster Shift Time Validation: Runtime validation of shift time definitions ensures correct configuration at module load
- Night-Shift Cutoff: Roster-specific night-shift cutoff hours for accurate shift-day mapping across schedule types

### Changed

- Calendar First Tab: Calendar view moved to first tab position with intelligent working schedule display based on user's schedule type
- Bootstrap Theming: Refactored from CSS overrides to Sass source-level customization for better maintainability
- Schedule Lookups: Optimized from array iteration to Map-based lookups for faster schedule resolution
- Submodule Cleanup: Removed HdayPlanner submodule from .gitmodules (functionality fully integrated)

### Fixed

- Team Number Normalization: ScheduleDetailModal now normalizes team number to prevent invalid-team errors when switching between schedules with different team counts

#### Roster System Improvements and Theming

Shift definitions were made roster-specific by migrating display info (shift names, display codes) into each schedule's shiftTimes configuration, eliminating the shared global shift definition. The weekend shift schedule was enabled as a selectable option. Validation for roster shift times was added, and a roster-specific night-shift cutoff was implemented for accurate shift-day mapping. Additionally, schedule lookups were optimized by replacing array iteration with Map-based resolution. The Calendar view was moved to the first tab position. Bootstrap theming was refactored from CSS overrides to Sass source variables. A bug was fixed in ScheduleDetailModal to normalize the team number, preventing invalid-team errors. In total, 61 files were changed with 3687 insertions and 2007 deletions.

## [4.5.1] - 2026-01-27

### Added

- CalendarView Component: New calendar tab displaying working days with shift badges, time-off events, and public holiday indicators
- Calendar Legend: Popover legend explaining event type colors and day indicators (public holidays, school holidays, payday, courses)
- Working Day Utilities: New workingDayUtils module with functions for calculating working days, retrieving shift information, and handling time-off overlays
- Global Keyboard Shortcuts: Tab switching (C/S/T/O keys), date navigation (arrow keys, Ctrl+H/J/K), settings toggle (Ctrl+,)
- Time-Off Keyboard Shortcuts: Import (Ctrl+I), export (Ctrl+S), delete selected (Delete key), cancel edit (Escape), undo/redo (Ctrl+Z/Y)
- Keyboard Shortcuts Modal: View all available shortcuts from Settings > Keyboard Shortcuts
- Empty State Guidance: Helpful empty state for Calendar view with quick actions to select schedule or open settings

### Changed

- Tab Reorganization: Grouped Today and Schedule views under unified Schedule tab for cleaner navigation
- Header Component: Refactored to use Bootstrap Navbar component with fixed positioning and proper theming
- About Button: Removed from header - now accessible via Settings > About & Help (reduces UI clutter)
- MonthCalendar: Moved from timeoff/ to calendar/ directory; simplified by removing complex keyboard navigation
- DayCell: Moved to calendar/ directory; removed empty state indicator for cleaner appearance
- Navbar Theming: Fixed dark/light theme colors using data-bs-theme attribute (Bootstrap 5.3+ pattern)

### Fixed

- Schedule Display: Fixed showing previous day's shift before 7 AM instead of current day
- Schedule Dropdown: Fixed not syncing with user selection after onboarding
- Mobile Layout: Fixed horizontal scroll and layout overflow on mobile devices
- Navbar Z-Index: Calendar legend popover now properly appears below navbar
- Fixed Navbar: Added body padding to prevent content from being hidden under fixed navbar
- Theme Override: Fixed CSS selector to exclude navbar from dark theme background override

#### Calendar View and Keyboard Shortcuts

Created CalendarView.tsx (466 lines) as a new main tab displaying working days with shift information, time-off events, and public holiday indicators. Implemented CalendarLegend.tsx (76 lines) with OverlayTrigger popover showing event type colors and day indicator emojis. Added workingDayUtils.ts (210 lines) with getWorkingDaysForMonth(), getShiftForDate(), and event overlay logic. Extended useKeyboardShortcuts hook with tab switching (c/s/t/o), date navigation (arrows, Ctrl+H/J/K), and settings toggle (Ctrl+,). Added time-off specific shortcuts to TimeOffView: Ctrl+I import, Ctrl+S export, Delete for bulk delete, Escape to cancel edit, Ctrl+Z/Y for undo/redo. Added KeyboardShortcutsModal for discoverability. Grouped Today and Schedule views under unified Schedule tab. Refactored Header.tsx to use Bootstrap Navbar component with fixed='top', bg='primary', and data-bs-theme='dark' for proper theming. Removed About button from header (accessible via Settings panel). Moved MonthCalendar and DayCell from timeoff/ to calendar/ directory with simplified implementation. Fixed schedule display before 7 AM, schedule dropdown sync after onboarding, mobile layout overflow, and navbar z-index issues. All 787 tests passing.

## [4.5.0] - 2026-01-11

### Added

- Cross-Schedule Viewing: Schedule and Today views now include schedule selector dropdown allowing users to view any schedule type (9-5, 5-shift, 2-shift, weekend-shift)
- Shared Component Library: Created reusable ShiftBadge, ShiftTimeDisplay, and CountdownBadge components for consistent shift display across the app
- PersonalizedStatus Component: Extracted personalized team status view with countdown timers, off-day progress, and shift timeline
- GenericStatus Component: Extracted generic status view for users without team selection, showing currently working team and next shift across all teams
- ScheduleDetailModal: Renamed from TeamDetailModal and adapted for both multi-team and single-user schedules

### Changed

- CurrentStatus Architecture: Refactored from 486-line monolithic component to clean 40-line router delegating to PersonalizedStatus and GenericStatus (following NextShift PR #34 pattern)
- Schedule-Generic Components: All components (ScheduleView, TodayView, TransferView) now work with any schedule type without *FiveShift wrapper functions
- Component Organization: Created status/ and shared/ subdirectories for better code organization and discoverability
- Transfer Tab Visibility: Transfer tab now always visible to enable future cross-schedule coordination features
- TodayView Shift Calculations: Moved from MainTabs into component for cross-schedule viewing support

#### Schedule-Generic Component Refactoring

Comprehensive refactoring to make all components schedule-generic and eliminate hardcoded 5-shift assumptions. Created shared component library with ShiftBadge.tsx (71 lines), ShiftTimeDisplay.tsx (32 lines), and CountdownBadge.tsx (38 lines) for consistent shift display. Split CurrentStatus.tsx from 486 lines to 40-line router with PersonalizedStatus.tsx (325 lines) and GenericStatus.tsx (274 lines) following NextShift PR #34 pattern of splitting by team selection rather than schedule type. Removed *FiveShift wrapper functions from ScheduleView, TodayView, and TransferView - all components now use team counts to adapt UI dynamically. Added cross-schedule viewing with schedule selector dropdowns in ScheduleView and TodayView headers allowing users to view any available schedule type (e.g., 9-5 user can see 5-shift team schedules). Renamed TeamDetailModal to ScheduleDetailModal and adapted for single-user schedules (shows 'My Schedule Details' for 9-5, 'Team X Details' for 5-shift). Transfer tab now always visible across all schedule types to enable future cross-schedule coordination. Completed TODO.md items: CurrentStatus Component Refactoring (item 8), Multi-Roster Pattern Support (item 16 - component architecture aspect), TeamDetailModal Enhancement (item 6 - partial). All 722 tests passing. Zero breaking changes to public APIs - all changes are internal improvements.

## [4.4.1] - 2026-01-10

### Added

- Schedule Pattern Validation: Runtime validation ensures schedule configurations are correct at module load time
- Comprehensive Roster Tests: 14 new tests validating schedule patterns, shift codes, and reference dates
- Reference Date Documentation: Clear comments documenting reference team states for all schedules
- Progress Calculation Documentation: JSDoc comments explaining wizard step calculation logic

### Changed

- Team Reset Logic: Always resets team selection when changing schedules (teams in different schedules are different rosters)
- Schedule Selection Flow: Removed implicit defaulting to '5-shift', users must explicitly choose schedule during onboarding
- Wizard Navigation: Fixed navigation in change-team and change-schedule modes to prevent vacation step appearing incorrectly

### Fixed

- Team Reset Bug: Team selection now properly resets when switching between schedules with matching team counts
- Implicit Schedule Default: Removed side-effect that auto-selected '5-shift' during wizard navigation
- Wizard Flow: Vacation allowance step no longer appears when changing team or schedule settings
- Change-Team Navigation: Users can now navigate back from team selection to change schedule without wizard closing
- Schedule Pattern Integrity: Validation catches configuration errors (wrong cycle length, invalid shift codes, non-sequential days)

#### Code Review Fixes and Schedule Validation

Addressed critical and major issues from PR #47 code review. Added validateSchedulePattern() function with three validations: pattern length matches cycleLengthDays, day indices are sequential from 1, and shift codes are valid (M/L/N/D/O only). Simplified team reset logic in App.tsx to always reset when changing schedules regardless of team count. Removed implicit schedule defaulting useEffect from WelcomeWizard that was creating side-effects during navigation. Fixed wizard navigation to properly handle change-team and change-schedule modes without showing vacation step. Added JSDoc documentation to getTotalSteps() and getStepIndex() functions. Updated reference date comments for all four schedule types. Created tests/data/rosters.test.ts with 14 comprehensive validation tests. Updated WelcomeWizard tests to verify no implicit defaulting occurs. All 685 tests passing with zero linting errors.

## [4.4.0] - 2026-01-08

### Added

- Vacation Statistics Dashboard: Comprehensive vacation allowance tracking and usage analytics panel
- Vacation Allowance Settings: Configure annual allowance in days or hours with customizable hours-per-day conversion (default: 8)
- VacationStatsPanel Component: Interactive panel with allowance controls, usage progress bar, remaining days/hours display, and event type breakdown table
- Year-Based Statistics: Filter vacation data by year with automatic year detection from time-off events
- Vacation Usage Tracking: Real-time calculation of used vs. remaining vacation days and hours based on Holiday events
- Event Type Breakdown: Detailed breakdown table showing days and hours by Holiday, Business, Course, In-office, Sick Leave, and other event types
- Statistics Tab View: Fourth view mode in Time Off tab (Calendar, Table, Statistics, Raw) for vacation analytics
- Extended Onboarding Wizard: Optional vacation allowance setup step (4-step flow) with amount/unit configuration and validation
- Vacation Allowance Persistence: Settings saved to localStorage with normalization, sanitization, and graceful migration from older versions
- Input Validation: Real-time validation for vacation amount (≥0) and hours-per-day (≥1) with visual feedback
- Allowance Conversion Helpers: Utility functions for converting between days and hours based on configured hours-per-day ratio

### Changed

- WelcomeWizard: Extended from 3-step to 4-step onboarding flow with vacation allowance configuration (Welcome → Features → Team → Vacation)
- SettingsContext: Added vacationAllowance to UserSettings interface with default (0 days, 8 hours/day) and normalization helpers
- TimeOffView: Added Statistics view mode alongside Calendar, Table, and Raw views with dedicated help text
- RawContentAccordion: Renamed to RawContentPanel for consistent naming convention across components
- App.tsx: Enhanced team selection flow with atomic vacation allowance updates to prevent race conditions
- Wizard Exit Paths: Clarified three exit flows - complete with team+vacation, skip team (browse all), and defer (maybe later)

### Fixed

- Wizard State Management: Team selection now persists correctly across all wizard steps using atomic update
- Vacation Allowance Validation: Sanitizes invalid values (NaN, negative numbers, missing fields) with Math.max guards and fallback defaults
- Form Input Validation: Added real-time validation feedback for vacation amount and hours-per-day inputs with aria-describedby
- LocalStorage Migration: Gracefully handles missing or corrupted vacation allowance data from older versions via normalizeUserState

#### Vacation Statistics Dashboard Implementation

Implemented comprehensive vacation statistics and allowance tracking system completing HdayPlanner feature parity item 4.2. Created VacationStatsPanel component (276 lines) with allowance settings form (amount, unit, hours-per-day), usage progress visualization with ProgressBar, remaining days/hours display, and event type breakdown table filtering by year. Added vacationCalculations utility module (259 lines) with functions for stats calculation (calculateVacationStats), allowance conversion (getAllowanceDays, getAllowanceHours), year extraction from events (getAvailableYears), value sanitization (sanitizeVacationAllowance), and formatting (formatVacationValue). Extended WelcomeWizard component with vacation allowance step including validation helper (validateVacationAmount) and three exit paths (complete, skip team, defer). Updated SettingsContext with vacationAllowance settings (VacationAllowanceSettings type: amount, unit, hoursPerDay) and normalizeUserState function for safe localStorage migration. Added 32 comprehensive tests for VacationStatsPanel covering rendering, form controls, user interactions, validation states, and year filtering. Added 60 tests for vacationCalculations covering event type classification logic (holiday default, explicit flags, half-day handling), date range calculations, weekly event counting, year boundary clamping, and edge cases (zero allowance, NaN, negative values, inverted ranges). All 472 tests passing with excellent coverage. Completes HdayPlanner integration gap - total effort reduced from 7-9h to 2-3h (advanced keyboard nav only).

## [4.3.0] - 2026-01-06

### Added

- Raw .hday Content Editor Tab: Third tab view for direct text editing alongside Calendar and Table views
- Unsaved Changes Indicator: Yellow badge on 'Raw .hday' button when content has unsaved edits
- Visual Validation Feedback: Bootstrap isInvalid styling shows red border on textarea when errors occur
- RawContentPanel Component: Dedicated component with 11 unit tests for raw content editing
- File Import State Reset: Automatically resets raw editor dirty/error state when importing .hday files
- Help Text Lookup: Object-based help text for better maintainability

### Changed

- TimeOffView: Moved raw .hday editor from accordion to dedicated tab for better discoverability
- Performance: Optimized handleRawEditorChange callback with empty dependency array
- Code Quality: Refactored nested ternary to object lookup pattern for readability
- Accessibility: Visually hidden redundant form labels while maintaining screen reader support
- Documentation: Fixed placeholder example flag (d3pb → d3ab) to match AM business trip

### Fixed

- Selection State Management: Now correctly clears selected indices after applying raw .hday content
- Test Coverage: Fixed 'multiple elements' test failure by scoping date search to table
- Callback Optimization: Removed unnecessary rawEditorError dependency from handleRawEditorChange

#### Raw .hday Content Editor Implementation

Implemented comprehensive raw .hday content editor as a dedicated tab view. Created RawContentPanel component (69 lines) with visual validation feedback and unsaved changes indicator. Added selection clearing logic to prevent stale selections after import/apply operations. Improved file import flow to reset raw editor state. Optimized callback dependencies for better performance. Added 11 unit tests for RawContentPanel and 4 integration tests for TimeOffView raw editor workflows. Refactored nested ternary operators and visually hidden redundant labels for better code quality and accessibility. All 529 tests passing with comprehensive coverage.

## [4.2.0] - 2026-01-02

### Added

- Month Calendar Grid View: Visual calendar component with event overlays for time-off management
- Calendar/Table View Toggle: Switch between calendar grid and table views
- Keyboard Navigation: Arrow keys, Home, End for navigating calendar days with cross-month support
- Visual Indicators: Public holidays (🎉), school holidays (🏫), and paydays (💶) displayed on calendar
- DayCell Component: Dedicated component for individual calendar day cells with accessibility features
- Event Type Badges: Colored badges in table view with consistent styling
- Context-Aware Help Text: Different guidance shown for calendar vs table view modes
- Comprehensive ARIA Labels: Full accessibility support with descriptive labels for screen readers

### Changed

- EmptyState Component: Simplified nested ternary operators for better readability
- Inline Styles: Moved inline styling to SCSS for better maintainability
- useOpenHolidays Hook: Memoized paramsKey calculation for improved performance
- Error Message Dependencies: Removed unnecessary dependencies from useEffect

### Fixed

- December Payday Bug: Fixed incorrect payday calculation when Christmas falls on Saturday (now correctly Dec 23 instead of Dec 24)
- Weekday Bounds Checking: Added validation to prevent undefined display for invalid weekday values
- ARIA Grid Compatibility: Removed incompatible ARIA grid roles for CSS Grid layout
- TypeScript Type Safety: Added undefined checks for optional weekday property
- Hidden File Input: Added aria-label for accessibility compliance

#### Month Calendar Grid View Implementation

Implemented comprehensive month calendar grid view for time-off management. Created MonthCalendar (299 lines) and DayCell (244 lines) components with full accessibility support including keyboard navigation, ARIA labels, and screen reader compatibility. Added view mode toggle to TimeOffView for switching between calendar and table views. Includes public holiday, school holiday, and payday indicators with emoji visualization. Added 45 comprehensive tests (20 MonthCalendar + 25 DayCell) covering rendering, navigation, events, accessibility, and keyboard interactions. Fixed December payday calculation bug and improved code quality with TypeScript documentation and SCSS organization. All 517 tests passing.

## [4.1.0] - 2025-12-30

### Added

- Undo/Redo: History tracking with undo/redo buttons and keyboard shortcuts (Ctrl+Z, Ctrl+Y, Ctrl+Shift+Z)
- Bulk Operations: Select multiple events with checkboxes and perform bulk delete or duplicate
- Event Duplication: Duplicate single or multiple time-off events
- Select All/Clear All: Quick selection management buttons
- History Stack: 50-state history limit with visual disabled states when empty
- Keyboard Shortcuts: Ctrl+Z (undo), Ctrl+Y (redo), Ctrl+Shift+Z (redo alternative)

### Changed

- TimeOffView: Added checkbox column for multi-select, bulk action toolbar with undo/redo controls
- EventStoreContext: Added history/future stacks and UNDO/REDO actions to reducer
- MainTabs: Pass isActive prop to TimeOffView for keyboard shortcut management

#### Time Off Event History & Bulk Operations

Implemented undo/redo functionality and bulk operations for time-off events. Added history and future stacks to EventStoreContext with 50-state limit. Created checkbox-based multi-select UI with bulk delete, bulk duplicate, select all, and clear selection. Added keyboard shortcuts for undo (Ctrl+Z), redo (Ctrl+Y, Ctrl+Shift+Z) with proper event handling. Toast notifications provide user feedback. Added 15+ tests covering undo/redo flows and bulk operations.

## [4.0.0] - 2025-12-29

### Added

- Time Off Management: Dedicated tab for importing/exporting .hday files for vacation and time-off tracking
- .hday Parser: Comprehensive parser with 139 test cases supporting range and weekly events
- Event Modal: Interactive form for creating/editing time-off events with live .hday preview
- Event Store Context: React Context for managing time-off events with CRUD operations
- Event Overlays: Colored dots on schedule view showing time-off events for each day
- Today Banner: Alert banner showing today's time-off events in Today view
- Import/Export: File picker for importing .hday files and download for exporting
- Weekly Events: Support for recurring events (e.g., "Every Monday")
- Event Flags: Business trips, training, in-office, sick leave, and time/location flags
- CalendarEvent Model: Unified event model bridging shifts and time-off events
- Event Converters: Convert between .hday events and calendar display format
- Confirmation Dialog: Safety prompt before deleting events
- Comprehensive Testing: 50 new tests for converters, EventStore, and TimeOffView
- Accessibility Features: ARIA labels, keyboard navigation, form validation

### Changed

- 🎨 REBRAND: Complete rebrand from NextShift to Worktime to reflect merged shift tracking + time-off management
- Updated all user-facing text from NextShift to Worktime (ChangelogModal, TerminalHeader, etc.)
- Updated configuration interfaces: NextShiftConfig → WorktimeConfig, NextShiftUserState → WorktimeUserState
- Updated type interfaces: NextShiftResult → UpcomingShiftResult
- Updated window configuration: window.NEXTSHIFT_CONFIG → window.WORKTIME_CONFIG
- Updated all documentation (CLAUDE.md, TODO.md, CHANGELOG.md, README.md) with Worktime branding
- Merged HdayPlanner TODO items into unified Worktime roadmap
- Upgraded to Vite 8.0.0-beta.5 with Rolldown bundler for faster builds
- Replaced Biome with oxlint and oxfmt (OXC tools) for ultra-fast Rust-based linting
- Removed cookie consent system (internal users only - no consent needed)
- Simplified localStorage hooks (removed consent categories)
- Simplified WelcomeWizard (removed consent step, now 3-step flow)
- App.tsx: Added EventStoreProvider wrapping entire app
- MainTabs: Added fourth tab for Time Off Management
- ScheduleView: Enhanced with event overlay indicators
- TodayView: Enhanced with time-off event banner
- Simplified deployment: Now standard web app with browser HTTP caching (no PWA complexity)

### Fixed

- 🔧 Fixed 6 TypeScript build errors: unused imports, type guards, RefObject types, missing properties, Rolldown compatibility
- ✅ Fixed 42 test failures: EventStoreProvider, mocks, branding, localStorage keys (460 tests now passing)
- dayjs comparisons: Fixed isSameOrBefore/isSameOrAfter (not built-in) with explicit logic
- EventStoreContext: Fixed React batching issues with functional state updates
- localStorage cleanup: Now removes keys when empty instead of storing empty strings
- filterEventsInRange: Proper date range filtering with inclusive boundaries
- Test stability: Fixed multiple element matches in TimeOffView tests

### Planned

- 🚫 BREAKING: Removed all PWA functionality (9 files total) to eliminate cache issues where users get stuck on old versions
- Benefits: Force refresh works (Ctrl+F5), simpler deployment, -1600 lines of code, standard browser caching

#### Worktime v4.0: Complete Rebrand + Time-Off Integration + PWA Removal

Complete rebrand from NextShift to Worktime. Merged HdayPlanner's .hday time-off management. Created src/lib/hday/ parser (482 lines), src/lib/events/ converters, EventStoreContext for state management, TimeOffView and EventModal components. Removed all PWA functionality (service workers, install prompts, offline status) to avoid cache-related issues - users can now force refresh. Upgraded build toolchain to Vite 8 beta and OXC tools. All 460 tests passing (139 .hday parser + 50 integration tests + 271 existing tests).

## [3.4.0] - 2025-11-17

### Added

- Shared isCurrentlyWorking() utility: Extracted from TodayView for reuse across components

### Changed

- CurrentStatus.tsx: Refactored to use shared isCurrentlyWorking() utility
- TodayView.tsx: Refactored to use shared isCurrentlyWorking() utility
- TransferView.tsx: Added edge case handling for empty availableOtherTeams
- shiftCalculations.ts: Added isCurrentlyWorking() as shared utility function

#### Code Quality Improvements

Extracted shared utilities for shift activity detection. Enhanced edge case handling for single-team configurations.

## [3.3.0] - 2025-08-18

### Added

- Cookie Consent System: GDPR-compliant privacy controls integrated into app flow
- CookieConsentProvider context for managing consent preferences application-wide
- Consent-aware localStorage hook that respects user preferences
- Data categorization: Strictly Necessary (always enabled), Functional (requires consent), Analytics (not implemented)
- Automatic data migration system for existing users to prevent data loss
- Custom event system for same-tab consent changes (nextshift:consent-changed)
- Privacy Settings in Settings Panel: New Privacy & Data modal with toggle controls
- Enhanced Welcome Wizard: Integrated consent into onboarding flow (4-step wizard)
- Consent-Aware Team Features: Team selection respects functional cookie preferences
- Toast notifications for consent-related actions

### Changed

- App Architecture: Wrapped entire app in CookieConsentProvider for global consent state
- Data Storage Pattern: Split user data into consent-categorized storage locations
- Welcome Wizard Flow: Extended from 3 to 4 steps with integrated privacy preferences
- Settings Panel: Replaced generic Reset Data with comprehensive privacy controls
- Team Selection Logic: Now consent-aware with graceful fallback for declined functional cookies

### Fixed

- Data Migration: Seamless migration of existing user preferences to consent-aware structure
- Cross-test Contamination: Fixed test cleanup to properly restore mocked globals
- Same-tab Event Handling: Custom events ensure consent changes are immediately reflected across components

#### GDPR Privacy Compliance System

Implemented comprehensive cookie consent system with CookieConsentContext, consent-aware useLocalStorage hook, automatic data migration, and integrated privacy controls. Enhanced Welcome Wizard with 4-step flow including privacy preferences. Added Privacy & Data section to Settings with granular consent management.

## [3.2.0] - 2025-07-27

### Added

- Welcome Wizard: Interactive onboarding experience for new users
- Optional Team Selection: Users can skip team selection and browse all teams
- Settings Panel: Complete Offcanvas settings with preferences, theme, and time format
- Enhanced Theme Support: Auto/Light/Dark theme switching with system preference detection
- Notification Settings: User-configurable shift reminders and alerts
- Share Functionality: Share app or current view with colleagues
- Settings Reset: Option to clear all preferences and start fresh
- Enhanced User Preferences: Persistent team selection with localStorage
- Bootstrap UI Enhancements: Toast notification system for user feedback
- Progress bar visualization for off-day tracking (CurrentStatus component)
- Tooltips for shift code explanations with enhanced accessibility
- In-app changelog viewer with interactive accordion interface
- Bootstrap Icons integration for improved visual consistency
- Documentation & Planning: Bootstrap UI Enhancement Plan documentation with phased approach
- Comprehensive changelog system following Keep a Changelog format
- Version tracking infrastructure with semantic versioning
- Enhanced component composition patterns
- Context API integration for toast notifications
- Improved accessibility with ARIA labels and tooltips
- Consistent styling with Bootstrap component integration
- React Bootstrap component consistency across all UI elements
- Transfer type badges with explanatory tooltips for better UX
- Seamless tab-content styling for professional appearance
- TeamDetailModal: Complete modal for detailed team information and 7-day schedules

### Changed

- Updated package.json version to 3.2.0
- App.tsx: Complete onboarding flow with welcome wizard integration
- CurrentStatus component: Enhanced to handle null team selection gracefully
- Header component: Added Settings panel trigger and enhanced navigation
- Enhanced Header component with changelog access button
- Improved user feedback with contextual toast notifications
- Centralized Day.js configuration with ISO week numbering support
- Unified date/time formatting utilities across the application
- TransferView: Reorganized controls layout for better space utilization and UX
- TransferInfo interface: Refactored from isHandover boolean to semantic TransferType union
- Shift display: Implemented single source of truth using getShiftDisplayName utility
- TodayView: Converted HTML button cards to proper React Bootstrap Card components
- ScheduleView: Replaced HTML fieldset btn-group with React Bootstrap ButtonGroup
- Component architecture: Improved semantic variable naming and accessibility

### Fixed

- Critical: Sunday week number calculation using ISO week standard (#13)
- Year boundary bug: December 31, 2024 now correctly shows as week 2501.2
- ISO week consistency: All date codes now use ISO week numbering
- Date code accuracy: Night shifts now use correct shift day instead of calendar day
- Cross-day timeline: Fixed timeline to show next shift from tomorrow when needed
- Test environment: dayjs plugin loading and configuration in test suite

#### Major Architecture & Component Updates

Added WelcomeWizard.tsx for onboarding, SettingsPanel.tsx with Offcanvas UI, SettingsContext.tsx for global preferences, dateTimeUtils.ts for centralized date handling. Enhanced App.tsx with complete onboarding flow, CurrentStatus.tsx with null team support, Header.tsx with settings integration. Critical fixes to ISO week numbering and date code calculations.

## [3.1.0] - 2025-07-26

### Added

- Initial Bootstrap UI foundation and component integration
- Toast notification system prototype
- Progress bar visualization for shift tracking
- Enhanced tooltips and accessibility features
- Changelog infrastructure and version tracking

### Changed

- Improved component composition patterns
- Enhanced user interface consistency

### Fixed

- Component testing and integration issues

#### UI Foundation

Established Bootstrap UI component integration and accessibility improvements.

## [3.0.0] - 2025-07-25

### Added

- Weekday display in transfer dates (e.g., "Wed, Jan 15, 2025")
- Currently working team indicator in Current Status view
- Off-day progress tracking ("Day X of 4 off days")
- Consistent card heights across all team displays
- Refactored off-day progress calculation to utils layer
- New getOffDayProgress() utility function with comprehensive tests
- Improved separation of concerns between UI and business logic
- Added comprehensive test coverage (228 tests total)
- Updated test mocks to match actual shift names with emojis
- Resolved test conflicts with multiple team elements
- Enhanced TypeScript type safety

### Changed

- TodayView component now shows consistent content for all teams
- Off teams display "Not working today" instead of space
- Transfer dates include weekday context for better planning
- CurrentStatus component shows both working team and user's team status

### Fixed

- Inconsistent card heights between working and off teams
- Test failures due to multiple identical text elements
- Code formatting and linting issues
- Unicode emoji compatibility in test patterns

#### Technical Highlights

This release focused on UX improvements and code quality, adding 42 comprehensive tests for shift calculations, updating component tests for new UI elements, and refactoring business logic for better maintainability.

## [2.0.0] - 2025-07-23

### Added

- Progressive Web App (PWA) functionality
- Offline support with service worker
- Team shift tracking and calculations
- Transfer/handover detection between teams
- Responsive Bootstrap UI design
- Date navigation and shift visualization
- 5-team continuous shift schedule (M/E/N/Off pattern)
- Today's team overview with active shift highlighting
- Next shift calculation with countdown timer
- Transfer point detection between teams
- Date picker with custom range selection
- Installation prompts for mobile/desktop
- Offline functionality with cached data
- App shortcuts for quick access
- Service worker for background updates
- Bootstrap 5 responsive design
- Color-coded shift badges
- Team highlighting for user's selected team
- Mobile-optimized touch interface

#### Technical Stack

Built with React 19 with TypeScript, Vite build system with PWA plugin, Day.js for date handling, React Bootstrap components, Vitest testing framework, and Biome for linting and formatting.

---

[Unreleased]: https://github.com/tjorim/worktime/compare/v2026.12.1...HEAD
[2026.12.1]: https://github.com/tjorim/worktime/compare/v2026.11.1...v2026.12.1
[2026.11.1]: https://github.com/tjorim/worktime/compare/v2026.8.2...v2026.11.1
[2026.8.2]: https://github.com/tjorim/worktime/compare/v2026.8.1...v2026.8.2
[2026.8.1]: https://github.com/tjorim/worktime/compare/v2026.7.2...v2026.8.1
[2026.7.2]: https://github.com/tjorim/worktime/compare/v4.7.1...v2026.7.2
[4.7.1]: https://github.com/tjorim/worktime/releases/tag/v4.7.1
