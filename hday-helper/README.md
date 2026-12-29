# Worktime .hday Helper

A minimal, self-contained HTTP server that reads and writes `.hday` files from a local or
network-share directory. Compiled to a single Windows EXE with Bun — no
runtime installation required.

It runs on your own PC, next to the browser that uses it, and reads and writes the share with your
Windows account. It is not a shared server: it has no login and no TLS, so anyone who can reach it
can read and change every `.hday` file it serves, and its settings.

## What it does

- Exposes `/hday/:username` and `/team/:teamId` HTTP endpoints for `.hday` file and team-config access
- Notifies clients over SSE (`/hday/:username/events`) when a user's `.hday` file changes on disk
- Reads `.hday` files from the share root; reads team config (`.conf`, `.people`) from `{SHARE_DIR}/config/`
- Reads from / writes to a configurable directory (local path or UNC/mapped-drive path)
- No database, no OIDC, no authentication — pure file I/O over HTTP
- `/settings` lets you view and edit `SHARE_DIR`/`PORT`/`HOST`/`CORS_ORIGINS`/`ALLOWED_HOSTS` from a
  browser instead of hand-editing `.env` and restarting manually — saving restarts the helper for you
- Rejects any request whose `Host` header isn't one of the helper's own addresses (see
  [Host header allowlist](#host-header-allowlist)) — a DNS-rebinding defense that applies to every
  route, not just the mutating ones
- Logs each request (method, path, status, timing) to the console, an in-memory ring buffer, and a
  rotating log file next to the executable — reachable from a browser at `/logs`, so diagnostics
  stay available even with no console window open
- On Windows, runs from a system tray icon instead of an open console window — see
  [Tray icon (Windows)](#tray-icon-windows) below

## Quick start

1. Download `worktime-hday-helper.exe` from the latest [release][releases] (or, for an unreleased
   build, from the [Actions artifacts][ci])
2. Place it in any folder
3. Create a `.env` file next to it (optional):
   ```env
   SHARE_DIR=Z:\worktime
   CORS_ORIGINS=https://worktime.example.com
   PORT=8080
   ```
4. Double-click `worktime-hday-helper.exe` or run from a terminal:
   ```cmd
   worktime-hday-helper.exe
   ```
5. Open **Worktime → Settings → About → Developer Options** and enter
   `http://127.0.0.1:8080` as the `.hday` helper URL.

Once it's running, you can also open `http://127.0.0.1:8080/settings` in a browser to change
configuration without editing `.env` by hand, or `http://127.0.0.1:8080/logs` to see what it's doing.

## Configuration

All settings are read from environment variables, or from a `.env` file next to the EXE (the working
directory under `bun run`). Variables already in the environment win. Values are taken
literally, so Windows paths need no escaping, with one exception: `\$` reads as `$`, which is how
`/settings` writes it. For a folder whose name starts with `$`, type `\\$` by hand; a `#` starts a comment only at the start of a line or
after a space (quote a value that contains ` #`).

| Variable       | Default               | Description                                     |
|----------------|-----------------------|-------------------------------------------------|
| `SHARE_DIR`    | `./hday_files`        | Path to the directory containing `*.hday` files |
| `PORT`         | `8080`                | TCP port the server listens on                  |
| `HOST`         | `127.0.0.1`           | Bind address (`0.0.0.0` to allow LAN access)    |
| `CORS_ORIGINS` | `http://localhost:5173` | Comma-separated list of allowed CORS origins. Use `*` only for local dev. |
| `ALLOWED_HOSTS` | (empty)              | Comma-separated extra `host:port` values to accept in the request `Host` header, on top of the addresses `HOST`/`PORT` already imply — see [Host header allowlist](#host-header-allowlist) below. |

### Host header allowlist

Every request — not just `POST /settings` — is checked against an allowlist of `Host` header
values before it's handled, closing a [DNS-rebinding](https://github.blog/security/application-security/dns-rebinding-attacks-explained-the-lookup-is-coming-from-inside-the-house/)
gap that a same-origin/CSRF check alone can't: an attacker who controls DNS resolution for a
domain can make a victim's browser send a request whose `Origin` and `Host` both carry that
attacker-controlled value while actually connecting to this server, defeating an `Origin`-vs-`Host`
comparison entirely. A request with an unrecognized `Host` gets HTTP 403, before any route runs.

The allowed set is derived automatically from `HOST`/`PORT`:

- A specific bind address (`HOST=127.0.0.1`, or a concrete LAN IP) allows exactly that address.
- `HOST=0.0.0.0` (LAN access) expands to `127.0.0.1` plus every non-internal IPv4 address this
  machine has — the same list offered as copy-paste URLs on `/settings`. `HOST=::` (its IPv6
  equivalent) expands the same way, plus `[::1]` for an IPv6 loopback client. Neither `0.0.0.0` nor
  `::` is ever treated as an allow-all wildcard.
- A request's `Host` header may omit HTTP's default port (`:80`) entirely whenever the allowed value
  it would otherwise match already ends in `:80` — that covers `PORT=80` and any `ALLOWED_HOSTS`
  entry naming port 80 (e.g. a reverse proxy listening on `:80`), regardless of what `PORT` itself
  is set to.

`ALLOWED_HOSTS` adds extra `host:port` values to that auto-derived set, for reaching the
helper by a name the IP-based list can't express — an mDNS name, or a hostname a reverse proxy in
front of the helper is configured to serve. Leave it empty unless you need one.

### Network share (UNC path)

```env
SHARE_DIR=\\server\share\worktime
```

Or with a mapped drive letter:

```env
SHARE_DIR=Z:\worktime
```

## Tray icon (Windows)

The Windows EXE has no console window. It shows a system tray icon instead —
tinted green when the share is reachable, gray while starting up, red when it isn't (the same
states `/health` reports). Left- or right-clicking it opens a context menu:

| Item                  | Action                                          |
|-----------------------|--------------------------------------------------|
| Open helper status    | Opens `/health` in the default browser            |
| Settings              | Opens `/settings` in the default browser          |
| View logs             | Opens `/logs` in the default browser              |
| Start with Windows    | Ticked when the helper starts at sign-in; click to turn that on or off |
| Restart               | Restarts the helper (same effect as saving `/settings` with no changes) |
| Quit                  | Stops the server and exits                        |

"Start with Windows" registers the EXE where it is now, under the current user's
`HKCU\Software\Microsoft\Windows\CurrentVersion\Run` key (no administrator rights). After moving or
renaming the EXE the item shows as off; click it again.

Launching the EXE while the helper is already running opens its status page. Problems the icon can't
report appear in a message box: a failed start (for example, the port is
already in use), or a tray icon that couldn't be created, in which case the HTTP server keeps running
and you stop it from Task Manager. Everything else goes to `hday-helper.log` and `/logs`.

The tray icon variants are pre-rendered PNGs under `hday-helper/assets/` (tinted from
`frontend/public/assets/icons/icon-16.png` by `hday-helper/scripts/generate-tray-icons.ts`), not
generated at runtime — re-run that script and commit the result if the source logo changes.

The Win32 window/message-pump/menu logic runs in a separate Worker thread
(`hday-helper/src/tray-worker-entry.ts`), not on the thread that serves HTTP requests — the tray
context menu (`TrackPopupMenu`) blocks synchronously until the user picks an item or dismisses it,
and running that on the HTTP server's own thread would freeze request handling for as long as the
menu stayed open. That worker is pre-bundled to plain JS at build time
(`hday-helper/src/tray-worker.generated.js`, via `hday-helper/scripts/bundle-tray-worker.ts`) since
loading a `.ts` file directly into a `new Worker(...)` doesn't get transpiled inside a `bun build
--compile` standalone executable — re-run that script and commit the result if
`tray-worker-entry.ts` or anything under `hday-helper/src/win32/` changes.

### Manual QA checklist

The tray/window half of this feature (`hday-helper/src/tray.ts`, `hday-helper/src/tray-worker-entry.ts`,
`hday-helper/src/win32/`) has no CI coverage — there's no Windows GUI runner to verify a real
`Shell_NotifyIconW`/`WndProc` round trip against, only what `bun test` can check without actually
calling into `user32.dll`/`shell32.dll` (see `hday-helper/tests/tray.test.ts`,
`tray-worker-entry.test.ts`, `win32-structs.test.ts`). Before shipping a change to any of them,
manually verify on real Windows:

- [ ] Double-clicking the EXE shows a tray icon and no console window, also with Windows Terminal as
      the default terminal
- [ ] The tray icon is gray briefly on startup, then green (with a share directory that's reachable)
- [ ] Making the share unreachable (e.g. disconnecting the mapped drive) turns the icon red within
      a few seconds; reconnecting it turns the icon back to green
- [ ] Left-click and right-click both open the same context menu, positioned at the cursor
- [ ] Each menu item does what it says: Open helper status / Settings / View logs open the right
      page in the default browser; Restart briefly drops and re-adds the tray icon; Quit exits
      the process and removes the tray icon (no ghost icon left behind)
- [ ] Clicking away from an open context menu (instead of choosing an item) dismisses it normally
- [ ] With the network share deliberately made slow/unreachable, the HTTP server (e.g. `/health`)
      keeps responding promptly — confirms the status poll's async fs check isn't blocking it
- [ ] While the tray context menu is open (not just while the tray is idle), the HTTP server (e.g.
      `/health`) still responds promptly — confirms the Win32 message pump and the blocking
      `TrackPopupMenu` call are actually isolated to the tray worker thread, not the HTTP server's
- [ ] Force a tray init failure (e.g. temporarily rename one of the `hday-helper/assets/
      tray-icon-*.png` files before building) and confirm a warning appears while `/health` still
      responds
- [ ] Starting a second copy opens the status page and leaves one tray icon
- [ ] With another program on the port, a message box says the port is in use
- [ ] "Start with Windows" gets a tick when clicked, the helper starts after signing in again (with
      its `.env` applied), and clicking it again removes the tick
- [ ] The EXE shows the app icon and version in Explorer

## API

### `GET /health`

Returns the server status, the helper's own version, and whether the share directory is accessible.

```json
{ "status": "ok", "version": "2026.8.2", "share": "accessible", "share_dir": "Z:\\worktime" }
```

HTTP 200 when accessible, 503 when the share directory cannot be reached.

### `GET /hday/:username`

Returns a user's `.hday` file content, always including parsed events.

```json
{
  "username": "jsmith",
  "raw": "2025/01/15 # Day off\n",
  "etag": "sha256:abc123...",
  "events": [{ "date": "2025-01-15", "label": "Day off" }]
}
```

`events` is an empty array if the file exists but cannot be parsed.
HTTP 200 on success, 404 if the file does not exist, 503 if the share is unreachable.

### `PUT /hday/:username`

Creates or updates a user's `.hday` file.

Request body:
```json
{
  "raw": "2025/01/15 # Day off\n",
  "etag": "sha256:abc123..."
}
```

| Field    | Required | Description                                                    |
|----------|----------|----------------------------------------------------------------|
| `raw`    | one of   | Raw `.hday` text to write                                      |
| `events` | one of   | Parsed events to serialize and write (takes precedence)        |
| `etag`   | no       | Expected current etag; omit to create a new file               |

Returns HTTP 200 `{ "etag": "sha256:..." }` on success, 409 if the etag doesn't match
(conflict), 422 if neither `raw` nor `events` is provided, 503 if the share is unreachable.

### `GET /hday/:username/events`

Server-Sent Events stream that notifies a client when that user's `.hday` file changes on
disk — written by this server (`PUT`) or edited directly on the share by other tooling. Mirrors
the main app's own notify-then-pull pattern: the event carries only the file's current etag, not
its content, so a client that already knows that etag (e.g. because it just wrote it) can ignore
the notification instead of re-fetching.

```text
event: hday_changed
data: {"type":"hday_changed","username":"jsmith","etag":"sha256:abc123..."}
```

A `: keepalive` comment is sent every 15s. One directory watcher is shared across all connected
clients, started on the first subscriber and stopped once the last one disconnects.

### `GET /team/:teamId`

Returns team name and member list parsed from `{SHARE_DIR}/config/{teamId}.conf` and
`{SHARE_DIR}/config/{teamId}.people`.

```json
{
  "team_id": "myteam",
  "name": "My Team",
  "sections": [
    { "title": "Management", "members": [{ "username": "jsmith", "display_name": "Jane Smith" }] }
  ],
  "members": [{ "username": "jsmith", "display_name": "Jane Smith" }]
}
```

If the `.people` file has no `<h2>` section headers, `sections` contains a single entry with `title: null`.
HTTP 200 on success, 404 if team config/people files not found, 503 if the share is unreachable.

### `GET /team/:teamId/hday`

Returns team info plus each member's `.hday` file content, always including parsed events.
Members without a `.hday` file get `raw: ""`, `etag: null`, `events: []`.

```json
{
  "team_id": "myteam",
  "name": "My Team",
  "sections": [
    {
      "title": "Management",
      "members": [
        { "username": "jsmith", "display_name": "Jane Smith", "raw": "...", "etag": "sha256:...", "events": [...] }
      ]
    }
  ],
  "members": [
    { "username": "jsmith", "display_name": "Jane Smith", "raw": "...", "etag": "sha256:...", "events": [...] }
  ]
}
```

HTTP 200 on success, 404 if team not found, 503 if the share is unreachable.
Response headers include `X-File-Read-Ms` and `X-Parse-Time-Ms`.

### `GET /settings`

Returns an HTML form pre-filled with the current `SHARE_DIR`/`HOST`/`PORT`/`CORS_ORIGINS`/`ALLOWED_HOSTS`
values, plus one or more ready-to-paste `.hday` helper URLs (with a Copy button) for Worktime's
Developer Options field. `HOST=127.0.0.1` or another specific address is shown as-is; `HOST=0.0.0.0`
isn't itself a dialable address, so it's expanded into `http://127.0.0.1:PORT` (this machine) plus
`http://<address>:PORT` for every non-internal IPv4 address found on the host (other machines on
the LAN — the reason to bind `0.0.0.0` in the first place).

### `POST /settings`

Submits the form (`application/x-www-form-urlencoded`, the five fields above) and rewrites `.env`
next to the executable with **just those five keys** — any other lines, comments, or extra keys in
an existing `.env` are not preserved. Before anything is written, the new `HOST`/`PORT` are checked
to actually be bindable (skipped when unchanged) so a typo can't strand the helper mid-restart, and
the new `SHARE_DIR` is checked to be a usable directory — created if it doesn't exist yet (an empty
share, e.g. for a first-time setup, is expected and fine), rejected if it can't be created or isn't
read/write accessible. If saved, the helper immediately restarts itself to apply the change (needed
for `PORT`/`HOST`, and simpler than special-casing which settings are hot-reloadable), and the
response page polls the new address and redirects back to `/settings` once it's back up. Returns
HTTP 400 with the form re-rendered if a value is invalid, unbindable, or an unusable `SHARE_DIR`, 403
if the request's `Origin` doesn't match its own `Host` (CSRF defense — a cross-site form submission
can't reconfigure the helper) or if the request's `Host` itself isn't allowed (see
[Host header allowlist](#host-header-allowlist) — checked ahead of every route, this one included),
413 if the body is too large.

### `GET /logs`

Returns the last ~500 logged request lines. Plain text (`text/plain`) by default, suitable for
`curl` or scripts; returns a minimally-styled auto-scrolling HTML viewer instead when the request's
`Accept` header includes `text/html` (i.e. when opened in a browser), which stays live via
`/logs/events`.

Logs are also written to a rotating file (`hday-helper.log`, capped at 5 MiB with one backup) next
to the executable, so history survives a restart or crash even with no console attached.

### `GET /logs/events`

Server-Sent Events stream that pushes each new log line as it's written.

```text
event: log_line
data: {"type":"log_line","line":"[2026-01-01T00:00:00.000Z] GET /health -> 200 (1.2ms)"}
```

A `: keepalive` comment is sent every 15s, mirroring `/hday/:username/events`. Capped at 50
concurrent subscribers — further connection attempts get HTTP 503 until one disconnects.

## Building from source

Requires [Bun](https://bun.sh/) at the version in [`.bun-version`](.bun-version), which CI and
releases use too.

```bash
# From the repo root:
bun hday-helper/scripts/build.ts                                   # worktime-hday-helper.exe
bun hday-helper/scripts/smoke-test.ts ./worktime-hday-helper.exe   # on Windows: start it and check it
```

The script holds the compile flags. Cross-compiling from Linux or macOS works, but Bun can
only write its icon and file properties on Windows.

The source is split by concern under `src/`: `main.ts` (startup and tray wiring), `config.ts`,
`env.ts`, `routes.ts` (HTTP API), `pages.ts` (HTML), `settings.ts`, `lifecycle.ts` (restart and
quit), `files.ts`, `team.ts`, `watch.ts` (change notifications), `logging.ts`, `hosts.ts`, `http.ts`,
`tray*.ts` and `win32/`.

## Testing

```bash
# From the repo root:
bun test hday-helper/tests
```

Tests spawn the real `src/main.ts` script as a child process against a throwaway
`SHARE_DIR` and exercise it over real HTTP — black-box, no test-only exports needed.
Covers routing, path-traversal defense, write-conflict/ETag semantics, the request
size cap, team aggregation, CORS, the log ring buffer/SSE stream, and `/settings`
form validation and persistence. The `/settings` tests run against their own
dedicated instance with `HDAY_HELPER_SKIP_RESTART_FOR_TESTS=1` set, so a valid save
can be exercised without the shared test instance actually restarting mid-suite; a
separate, single end-to-end test (no env var) verifies the real self-restart on its
own throwaway port.

[ci]: https://github.com/tjorim/worktime/actions/workflows/build-hday-helper.yml
[releases]: https://github.com/tjorim/worktime/releases
