# Worktime Backend Guide

Current documentation for the `worktime/backend` service.

This file is intended to replace the old phase-summary documents with one up-to-date overview of how the backend is structured, what it serves, and how to run it.

## Purpose

The backend's responsibility is to expose authenticated PostgreSQL-backed APIs for Worktime's
database features.

The service is built with FastAPI and currently combines:

- PostgreSQL access through SQLAlchemy and Alembic
- OIDC (Keycloak) authentication, plus personal access tokens for non-interactive clients
- in-memory caching for holiday API responses

Legacy shared-`.hday`-file and team endpoints (`/api/hday/*`, `/api/team/*`) have been removed —
that's handled entirely client-side now, via a local helper each user runs themselves
(`hday-helper/README.md`), not by this backend.

There is no `/v1` prefix. All backend routers are mounted under `/api`, plus an `/mcp` mount for
the Model Context Protocol server. See "Route Groups" below for the full list.

## Runtime Shape

At startup, [main.py](app/main.py):

- logs runtime configuration
- initializes the database when `DATABASE_ENABLED=true`
- registers routers for the core, auth, and (when enabled) database-backed APIs
- mounts the MCP server at `/mcp` when available

The app always exposes:

- `GET /`
- `GET /api/health`, `/api/health/liveness`, `/api/health/readiness`
- `GET /api/metrics` (HMAC-protected; 404s unless `METRICS_HMAC_SECRET` is set)
- `GET /api/holidays/*`
- `GET /api/auth/oidc-config`

The app conditionally exposes, when `DATABASE_ENABLED=true`:

- `/api/me`, `/api/access-tokens/*`, `/api/integration-clients/*`, `/api/audit/*`,
  `POST /api/users/register`, `/api/users/*`, `/api/labels/*`, `/api/time-tracking/*`, `/api/work-locations/*`,
  `/api/gantt-tasks/*`, `/api/sync/*`, `/api/preferences`, `/api/read-models/*`, `/api/pebble/*`,
  `/api/time-off/*`, `/api/push/*`

## REST conventions

- Use `PATCH` for partial updates and `PUT` for replacement at a known resource address.
  Omitted PATCH fields retain their current values. An explicit JSON null clears a nullable field where supported.
- Use collection paths without trailing slashes. Resources own their paths, so labels shared by time tracking and
  Gantt live at `/api/labels`. Use `/api/users` directly to avoid a slash redirect.
- Mutable database resources with a stored modification timestamp expose the server's `updated_at` in reads.
  Append-only and provider records expose the timestamps defined by their own contracts.
- Scope personal records to the authenticated caller. Omit redundant `user_id` in new read shapes.
  For time off, use the stable client-generated string `entry_id` in paths and sync writes. The integer `id`
  stays internal to the database.
- `GET /api/preferences` returns 204 with no body when there is no document and the request sends
  `Prefer: return=minimal`. It returns 200 with the stored document whenever one exists. Existing clients
  sending no preference retain the 200 JSON null response for empty accounts.
- Sync push items discriminate on `action`. Push results expose six typed arrays, including empty arrays.
  Only the task result schema describes `conflicting_task_id`; the compatibility wire key remains null for
  other entities.
- The date identifies a work location within the caller's account. `PUT /api/work-locations/{value_date}`
  creates or replaces it. Omitting the optional label on PUT clears it. Writes audit
  `create_work_location` or `update_work_location` according to whether an active record existed.

### Migrating from removed routes

Use the canonical routes below. For work locations, move the date from the request body to the URL.
The label, task, template, Gantt task, time-off, preference and work-location records returned by REST and
the MCP tools that share these schemas omit `user_id`. Sync records and account scoping are unchanged.

| Old route | Canonical route |
| --- | --- |
| `GET/POST /api/users/` | `GET/POST /api/users` |
| `PUT /api/users/{user_id}` | `PATCH /api/users/{user_id}` |
| `GET/POST /api/time-tracking/labels` | `GET/POST /api/labels` |
| `GET/DELETE /api/time-tracking/labels/{label_id}` | `GET/DELETE /api/labels/{label_id}` |
| `PUT /api/time-tracking/labels/{label_id}` | `PATCH /api/labels/{label_id}` |
| `PUT /api/time-tracking/tasks/{task_id}` | `PATCH /api/time-tracking/tasks/{task_id}` |
| `PUT /api/time-tracking/templates/{template_id}` | `PATCH /api/time-tracking/templates/{template_id}` |
| `PUT /api/gantt-tasks/{task_id}` | `PATCH /api/gantt-tasks/{task_id}` |
| `POST /api/work-locations` | `PUT /api/work-locations/{value_date}` |

## Route Groups

### Core routes

- `GET /` returns the API title and version
- `GET /api/health` — lightweight summary with links to the liveness and readiness probes
- `GET /api/health/liveness` — instant alive check with no external I/O; use for liveness probes
- `GET /api/health/readiness` — verifies database connectivity (2-second statement timeout) and OIDC provider reachability; use for readiness probes
- `GET /api/metrics` — HMAC-protected snapshot of in-memory request metrics (requires `METRICS_HMAC_SECRET`)
- `GET /api/holidays/public`, `/school`, `/longweekend`, `/paydates`

### Auth routes

Auth is OIDC/Keycloak-based, not session-cookie-based:

- `GET /api/auth/oidc-config` — discovery info the frontend uses to talk to the OIDC provider directly
- Every other authenticated endpoint accepts a Bearer token: either an OIDC access token (verified
  against the provider's JWKS, see [oidc.py](app/core/oidc.py)) or a personal
  access token (`wtpat_...`, issued via `/api/access-tokens`)
- `get_authenticated_principal` ([auth.py](app/routers/auth.py)) accepts either kind of token;
  `require_oidc_principal` additionally gates endpoints — account deletion, token management — that
  a leaked personal access token must not be able to reach
- In local dev, `DEV_AUTH_BYPASS_TOKEN` skips real OIDC/JWKS verification entirely (see AGENTS.md)

### Database user routes

- `POST /api/users`
- `GET /api/users`
- `GET /api/users/{user_id}`
- `GET /api/users/{user_id}/export`
- `GET /api/users/by-username/{username}`
- `PATCH /api/users/{user_id}`
- `DELETE /api/users/{user_id}`
- `POST /api/users/register` — admin-only pre-provisioning (separate router, same `/api/users` prefix)

These routes manage app users and keep local users aligned with their OIDC identity.

### Account route

- `GET /api/me`

### Access token routes

Personal access tokens (`wtpat_...`) for non-interactive clients (currently the Pebble companion
app), managed from Settings > Connections > API tokens:

- `/api/access-tokens/*` — create, list, revoke

### Integration client routes

- `/api/integration-clients/*` — managed integration-client keys

### Audit routes

- `/api/audit/*` — audit log entries

### Database time-tracking routes

Under `/api/time-tracking`:

- task CRUD under `/tasks`
- running-task lookup under `/tasks/running`
- template CRUD under `/templates`

Label CRUD lives under `/api/labels`.

### Database work-location routes

Under `/api/work-locations`:

- `GET /api/work-locations`
- `GET /{value_date}`
- `PUT /{value_date}`
- `DELETE /{value_date}`

### Database Gantt routes

Under `/api/gantt-tasks`:

- `POST`
- `GET`
- `GET /{task_id}`
- `PATCH /{task_id}`
- `DELETE /{task_id}`

### Database sync routes

Under `/api/sync`:

- `POST /push`
- `GET /pull`
- `GET /status`
- `GET /events` — SSE stream for the notify-then-pull live-update pattern (see AGENTS.md)

### Database preferences route

- `GET /api/preferences`
- `PUT /api/preferences`

### Database time-off routes

- `POST /api/time-off`
- `GET /api/time-off`
- `GET /api/time-off/{entry_id}`
- `PATCH /api/time-off/{entry_id}`
- `DELETE /api/time-off/{entry_id}`

### Read model routes

- `/api/read-models/*` — reusable read-only views (dashboard, next shifts) for mobile and other
  read-only clients (Android, Pebble, MCP)

### Pebble routes

- `/api/pebble/*` — endpoints backing the Pebble watch companion app (see `pebble/README.md`)

### Push notification routes

- `/api/push/*` — Web Push subscription management for planned-task-reminder notifications (no-ops unless
  `VAPID_PUBLIC_KEY`/`VAPID_PRIVATE_KEY` are set), plus FCM device-token registration for Android
  push-wake — see `AGENTS.md`'s "Live updates" section. Without `FCM_SERVICE_ACCOUNT_JSON` set, the
  register/unregister endpoints return 503 and no wake-pings are ever sent (the send side is a silent
  no-op; the endpoints themselves are simply unavailable)

### MCP server

- `/mcp` — Model Context Protocol server mount, exposing schedule/status tools over MCP; see
  `GET /api/mcp/capabilities` for the capability manifest (cross-app contract v1; field meanings and
  MCP tool-annotation rules in `docs/integrations/LOCAL_MCP_SERVER.md`)

## Storage Model

The database layer is PostgreSQL-backed and expects an async SQLAlchemy URL using the `asyncpg` driver
(a `sqlite+aiosqlite://` URL is also accepted for local development and is the default for the test suite; see `app/db/sqlite.py`).

Schema management is handled through Alembic. The backend can be started with DB routes disabled, but the current app is clearly designed to support DB-backed features as a first-class path.

## Authentication

Authentication is OIDC-based (Keycloak in production), plus personal access tokens for
non-interactive clients.

Current configuration lives in:

- [config.py](app/core/config.py)
- [oidc.py](app/core/oidc.py)

Important points:

- the backend verifies OIDC access tokens against the issuer's JWKS (`OIDC_ISSUER_URL`, `OIDC_JWKS_URI`)
- personal access tokens (`wtpat_...`) are looked up by hash and treated as a second, more
  restricted credential kind — see `AGENTS.md` for which endpoints they can and can't reach
- `DEV_AUTH_BYPASS_TOKEN` is a local-dev-only shortcut that skips real verification entirely;
  the app refuses to start with it set outside `ENVIRONMENT=development`
- DB endpoints depend on an authenticated principal (OIDC or PAT, depending on the endpoint)
- user creation, rename, and deletion must stay consistent between the local DB and the OIDC
  provider's identity

## Configuration

Primary runtime settings live in [.env.example](.env.example) and [config.py](app/core/config.py).

Important variables:

- `ENVIRONMENT`
- `HOST`
- `PORT`
- `CORS_ORIGINS`
- `TRUSTED_HOSTS`
- `CACHE_ENABLED`
- `CACHE_TTL`
- `DATABASE_ENABLED`
- `DATABASE_URL`
- `DATABASE_ECHO`
- `DB_HOST` / `DB_PORT` / `DB_NAME` / `DB_USER` / `DB_PASSWORD_FILE`
- `OIDC_ISSUER_URL`
- `OIDC_AUDIENCE`
- `MCP_RESOURCE_URL`
- `OIDC_JWKS_URI`
- `OIDC_ALGORITHMS`
- `DEV_AUTH_BYPASS_TOKEN`
- `RATE_LIMIT_ENABLED` / `RATE_LIMIT_DEFAULT` / `RATE_LIMIT_TRUSTED_PROXY_IP`
- `SENTRY_DSN` / `SENTRY_TRACES_SAMPLE_RATE`
- `METRICS_HMAC_SECRET`
- `INTEGRATION_KEY_HASH_SECRET`
- `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` / `VAPID_SUBJECT`
- `FCM_SERVICE_ACCOUNT_JSON`

Behavior to note:

- wildcard CORS is blocked in production
- `DATABASE_URL` must use `postgresql+asyncpg://...` (or `sqlite+aiosqlite://...` for local dev)
- `TRUSTED_HOSTS` must be a real hostname allowlist in production (refuses to start otherwise)
- `INTEGRATION_KEY_HASH_SECRET` must be set to a real secret in production (refuses to start otherwise)
- `DEV_AUTH_BYPASS_TOKEN` must not be set outside `ENVIRONMENT=development` (refuses to start otherwise)

## Development

Requirements:

- Python 3.15+
- `uv`
- Tests default to SQLite and need no database container (see AGENTS.md). Development defaults to PostgreSQL; set `DATABASE_URL` as below to use SQLite locally. CI also runs the suite against PostgreSQL.
- No local Keycloak/IdP needed — use `DEV_AUTH_BYPASS_TOKEN` instead (see AGENTS.md)

Typical local flow:

```bash
cd backend
uv sync
export DATABASE_URL=sqlite+aiosqlite:///./dev.db
uv run alembic upgrade head
uv run uvicorn app.main:app --reload
```

Useful commands:

```bash
uv run pytest
uv run pytest tests/routers/test_health.py
uv run ruff check app
uv run ty check app
uv run alembic upgrade head
```

OpenAPI docs are available at:

- `/docs`
- `/redoc`

## Docker

The repo includes [Dockerfile](Dockerfile).

Current Docker characteristics:

- Python 3.15 slim base image
- multi-stage build
- dependency installation via `uv`
- healthcheck via `GET /api/health`
- non-root runtime user

## Python Runtime

CI and the container run CPython 3.15, and the supported floor is `requires-python >=3.15` with Ruff/ty targeting `py315`. The backend is a deployed application with no library consumers, and CI tests one interpreter, so a lower floor would claim support nothing checks. **Local development needs Python 3.15.** Rolling back is a revert of the Dockerfile, workflows and floor together.

3.15 features, as assessed in issue #1481:

- **Sampling profiler (Tachyon):** use it for local slow-request/MCP investigations. See [docs/PROFILING.md](docs/PROFILING.md). It is not enabled in production.
- **Lazy imports:** not adopted. `-X lazy_imports=all` crashes at startup inside SQLAlchemy's PostgreSQL dialect registration. The eager import cost (~2 s to ready, ~180 MB RSS) is paid once per long-running process, and first requests are not slowed. Router and model registration stay eager.
- **UTF-8 default:** every file read/write in `app/` passes `encoding="utf-8"` explicitly. Keep doing so for new file I/O; running the tests with `PYTHONWARNDEFAULTENCODING=1 pytest -W error::EncodingWarning` flags any that slip through.
- **Comprehension unpacking (PEP 798):** used where it flattens one level, for example the iCalendar line folding (`"\r\n".join(*_fold(line) for line in lines)`).
- **`frozendict`, `sentinel`, typing additions:** no concrete case simplifies today. PATCH routes distinguish omitted from `null` via Pydantic's `model_fields_set` / `model_dump(exclude_unset=True)`; keep that rather than introducing sentinels.
- **Free-threaded build and experimental JIT:** not validated. Passing tests on the default build say nothing about them; both need their own dependency checks and workload benchmarks.

## Testing

The backend test suite lives under `tests/` and currently covers:

- configuration
- CORS
- health
- audit logging
- holiday caching
- database initialization
- database-backed user, time-tracking, work-location, Gantt, sync, time-off, and read-model APIs
- access tokens, integration clients, and Pebble/MCP endpoints
- authentication behavior (OIDC and personal-access-token paths)

Run the full suite with:

```bash
uv run pytest
```

## Source of Truth

When this guide and the code disagree, trust the code and tests.

The most important files are:

- [main.py](app/main.py)
- [config.py](app/core/config.py)
- [oidc.py](app/core/oidc.py)
- [health.py](app/routers/health.py)
- the database-backed domain modules in `app/routers/`
- the `tests/` directory
