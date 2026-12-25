# E2E tests

Playwright, config in `../playwright.config.ts`. `serve.mjs` builds the app twice, one
build after the other, and serves both on two neighboring ports; no real backend is needed:

- The mock build (`VITE_MSW=true`), with the API mocked by
  `src/mocks/`, the component fixtures in `fixtures/` and no app service worker. It is not
  minified. Nearly every spec runs against it.
- The plain production build, for the `*.pwa.spec.ts` files.

A build loads in a handful of static files where the dev server sends every module
separately, so several workers can share one machine: CI runs four.

Every checkout gets its own pair of ports, derived from its path, and a run always builds and
starts its own server. Worktrees can therefore run the suite side by side without testing each
other's code. `PLAYWRIGHT_PORT` overrides the first port. `node e2e/serve.mjs` by hand serves
the mock build on port 8000 and the production build on 4174.

## Auth and onboarding

Worktime's core schedule/calendar UI doesn't actually sit behind a login wall
— it works fully offline, and signing in only adds cross-device sync. The
real friction for e2e is the first-run experience: a "Welcome to Worktime"
wizard, a "select your schedule" prompt, and the Time Tracking tab being
disabled until turned on in Settings → Features. Clicking through all of that
in every test would make the suite slow and brittle, so we use Playwright's
own recommended pattern instead — set up once, save the session, reuse it:

- **New authenticated e2e specs**: name the file `*.authenticated.spec.ts`. It
  automatically runs under the `chromium-authenticated` project (see
  `playwright.config.ts`), which depends on the `setup` project
  (`auth.setup.ts`) and loads its `storageState`. See
  `weekly-summary.authenticated.spec.ts` / `calendar.authenticated.spec.ts`
  for the pattern. Existing specs are unaffected — the default `chromium`
  project still starts from a clean, unseeded session, which is what
  `onboarding.spec.ts` needs to confirm the real first-run wizard still shows.

- **Service worker and production-build specs**: name the file `*.pwa.spec.ts`. It
  runs under the `chromium-pwa` project against the plain production build (in
  `node_modules/.e2e-pwa-dist`, so it never overwrites `dist/`), because the mock build
  leaves the service worker out. See `pwa-offline.pwa.spec.ts`: offline use of the
  code-split routes from the Workbox precache, and recovery when a route chunk
  fails to load. These specs have no MSW, so stick to public routes such as `/privacy`.

- **Manual debugging in a real browser**:
  ```bash
  VITE_MSW=true pnpm exec vite --no-open      # terminal 1
  pnpm exec playwright test --project=setup   # once, generates e2e/.auth/user.json
  node e2e/open-app.mjs                       # terminal 2 — opens an onboarded window
  ```

`auth.setup.ts` seeds three things into localStorage before saving storageState:

1. The same `oidc.user:<authority>:<client_id>` entry a real Keycloak login
   would leave behind (matching `src/config/oidc.ts`'s storage format), so
   the header shows "Synced" instead of an anonymous/offline state.
2. The app's own `worktime_user_state` entry (see
   `src/app/providers/SettingsContext.tsx`) with `hasCompletedOnboarding: true`,
   a `scheduleType`, and `settings.enableTimeTracking: true` — the same shape
   the app itself persists after a real user finishes the wizard.
3. The preferences owner (`USER_STATE_OWNER_STORAGE_KEY` in
   `src/config/storageKeys.ts`), set to the fake OIDC user's subject. This
   makes the seeded preferences account-owned rather than unclaimed legacy
   state, which the account-isolation flow deliberately restores instead of
   uploading.

This is test/dev tooling only — `src/config/oidc.ts`,
`src/app/providers/AuthContext.tsx`, and `src/app/providers/SettingsContext.tsx` are
untouched, and a real first-time visitor sees exactly the same wizard as
before.

## Accessibility scans

`accessibility.spec.ts` (public routes) and `accessibility.authenticated.spec.ts`
(onboarded, signed-in routes) run `@axe-core/playwright` with the `wcag2a`,
`wcag2aa`, `wcag21a` and `wcag21aa` tags in light, dark and a 390px-wide
viewport, and fail on any violation. The shared helper and the (empty)
allow-list live in `axe.ts`; an allow-list entry needs a reason. Add new routes
to the route lists in those specs. Screen-reader behaviour and anything axe
cannot compute still needs a manual review.

## API fixture contracts

`pnpm typecheck` includes all E2E specs, fixture pages and Playwright configs.
Use `jsonResponse<GeneratedResponse>(body)` for test-local fetch/MSW responses,
`jsonBody<GeneratedResponse>(body)` for injected `json()` doubles, and
`routeJson<GeneratedResponse>(body)` for Playwright fulfilment. Import records
from `@/api-types`. These helpers deliberately prevent type inference from
accepting an arbitrary successful body. Browser-evaluated functions cannot
capture runtime imports: use `satisfies GeneratedResponse` inside them instead.
Shared MSW handlers retain their generated response generics and also name the
response type at `HttpResponse.json`.

`syncPushResults(overrides)` supplies the six collections the backend always
sends; `syncRecordResult(overrides)` supplies required nullable result metadata.
Preferences envelopes and account fixtures must include their response metadata;
request bodies may still omit fields with defaults.

Use `uncheckedJson(reason, body, init)` or `uncheckedBody(reason, body)` only for
intentional errors, malformed inputs, unconsumed control responses, or the
separate hday-helper service. Keep the reason visible beside the fixture and
retain the assertions testing the exceptional behaviour. SSE framing and raw
non-JSON diagnostic constructors have local `fixture-contract` comments. Local
storage, IndexedDB, backup files and OIDC provider sessions are persistence or
external-service contracts, not this backend's API records.

`tests/mocks/fixtureContracts.test.ts` scans shared handlers, unit/integration
tests and E2E sources for unchecked response constructors, `json()` doubles and
browser fulfilment. Its synthetic regressions check the guard itself; compile-only
negative cases in `tests/types/apiFixtures.ts` check generated required fields and
nested shapes. This is static enforcement, not runtime JSON-schema validation,
and does not infer which endpoint a developer intended a fixture to represent.

The obsolete `/api/time-tracking/state` and `/api/time-off/requests` mocks and
mock-only scenarios were removed: the app has no callers or backend routes for
them. Tracking and time off use local collections and the real sync handlers.

## Themes and review screenshots

A normal run writes no review screenshots. Specs whose assertions do not depend on
colour loop over `behaviourThemes` (`review.ts`), which is light mode only. Specs that
scan with axe or read computed colours keep both themes. Use `behaviourThemes` for a new
spec unless it checks colour, and `reviewScreenshot(page, options)` for its captures.

For a pull request that changes the UI, run the relevant specs with
`E2E_REVIEW=1 pnpm test:e2e <spec>`. That adds dark mode and writes the captures to
`frontend/test-results/review-screenshots/` or the test's own output folder. Attach the
relevant ones to the pull request. Playwright clears its output directory at the start of
each run.
