/**
 * Worktime .hday Helper — lightweight local file server
 *
 * Reads and writes `.hday` files from a local or network-share directory and
 * exposes them as JSON over HTTP.  Intentionally minimal: no database, no OIDC,
 * no authentication — designed to be compiled to a single Windows EXE with
 * `bun build --compile`.
 *
 * ## Configuration (env vars, also loadable via a `.env` file)
 *
 * | Variable       | Default               | Description                         |
 * |----------------|-----------------------|-------------------------------------|
 * | SHARE_DIR      | ./hday_files          | Directory that holds `*.hday` files |
 * | PORT           | 8080                  | HTTP port to listen on              |
 * | HOST           | 127.0.0.1             | Bind address                        |
 * | CORS_ORIGINS   | http://localhost:5173 | Comma-separated allowed origins     |
 * | ALLOWED_HOSTS  | (empty)               | Comma-separated extra Host header values (host:port) to allow, on top of the auto-derived set — see isAllowedHostHeader() |
 *
 * The Windows EXE has no console window: it runs from a status-colored system
 * tray icon and reports startup problems in message boxes (see `tray.ts`).
 *
 * ## API
 *
 * GET  /health              — health, own version, and share-directory status
 * GET  /hday/:username      — read a user's .hday file (always includes parsed events)
 * PUT  /hday/:username      — create or update a user's .hday file
 * GET  /hday/:username/events — SSE stream: notifies when that user's file changes on disk
 * GET  /team/:teamId        — read team config + member list
 * GET  /team/:teamId/hday   — read aggregated team .hday files (always includes parsed events)
 * GET  /settings            — HTML form to view/edit SHARE_DIR/PORT/HOST/CORS_ORIGINS/ALLOWED_HOSTS
 * POST /settings            — rewrite .env with the submitted values and restart
 * GET  /logs                — recent log lines (plain text, or an HTML viewer for a browser)
 * GET  /logs/events         — SSE stream: new log lines as they're written
 */

import { existsSync, mkdirSync } from "fs";
import { basename } from "path";
import { isTraySupported, openUrlInBrowser, showMessageBox, startTray, type TrayStatus } from "./tray";
import { CORS_ORIGINS, ENV_FILE_ERROR, HELPER_VERSION, HOST, IS_COMPILED, PORT, RESTART_HANDOFF_TOKEN, SHARE_DIR } from "./config";
import { isShareAccessibleAsync } from "./files";
import { candidateHelperUrls, isHelperAt } from "./hosts";
import { notifyRestartHandoff, quitFromTray, runtime, spawnReplacementAndExit, startServer } from "./lifecycle";
import { LOG_FILE_PATH, logLine } from "./logging";
import { isAutostartEnabled, setAutostart } from "./win32/autostart";

// A message box blocks the thread that shows it, so a warning from a running
// helper is shown by a second copy of the EXE that does nothing else — see
// showWarningWithoutBlocking().
const WARNING_TO_SHOW = process.env.HDAY_HELPER_SHOW_WARNING;
if (WARNING_TO_SHOW) {
  showMessageBox(WARNING_TO_SHOW, "warning");
  process.exit(0);
}

// ---------------------------------------------------------------------------
// Bootstrap
// ---------------------------------------------------------------------------

if (ENV_FILE_ERROR) logLine(ENV_FILE_ERROR, true);

// Create the share directory on first run if it doesn't exist
if (!existsSync(SHARE_DIR)) {
  try {
    mkdirSync(SHARE_DIR, { recursive: true });
    logLine(`Created share directory: ${SHARE_DIR}`);
  } catch (err) {
    logLine(`Warning: could not create share directory "${SHARE_DIR}": ${err}`, true);
  }
}

try {
  runtime.httpServer = await startServer();
} catch (err) {
  const isAddrInUse = err instanceof Error && "code" in err && err.code === "EADDRINUSE";
  // Launching the EXE again shows the helper that is already running.
  if (isAddrInUse && isTraySupported() && !RESTART_HANDOFF_TOKEN) {
    const url = candidateHelperUrls(HOST, PORT)[0]!;
    if (await isHelperAt(url)) {
      logLine(`Already running on ${url} — opening its status page`);
      openUrlInBrowser(`${url}/health`);
      process.exit(0);
    }
  }
  const message = isAddrInUse
    ? `Could not start: port ${PORT} is already in use on ${HOST}. ` +
      `Stop whatever else is using the port, or set PORT to a different value ` +
      `(e.g. PORT=8081) in the .env file next to the executable.`
    : `Could not start the .hday helper: ${err instanceof Error ? err.message : String(err)}`;
  logLine(message, true);
  // A no-op unless this process is itself a settings-restart candidate (see
  // RESTART_HANDOFF_TOKEN/CALLBACK) — reports the failed bind back to the
  // process that spawned us so it can roll back instead of leaving both
  // configurations stranded.
  await notifyRestartHandoff(false, err instanceof Error ? err.message : String(err));
  // A settings-restart candidate stays quiet: its parent keeps running and
  // shows the failure on the settings page.
  if (!RESTART_HANDOFF_TOKEN) showMessageBox(message, "error");
  process.exit(1);
}

if (!(await notifyRestartHandoff(true))) {
  // Could not confirm success to the parent in time — treat this as a failed
  // handoff rather than linger as an unconfirmed, possibly orphaned extra
  // listener: the parent will already have rolled back and rebound the
  // previous configuration once its own wait timed out.
  logLine("Could not confirm this restart to the previous process in time — shutting down.", true);
  try {
    await runtime.httpServer?.stop();
  } catch {
    // Best-effort — exiting regardless.
  }
  process.exit(1);
}

logLine(
  `Worktime .hday Helper ${HELPER_VERSION} listening on http://${HOST}:${PORT} ` +
    `(share: ${SHARE_DIR}, CORS: ${CORS_ORIGINS.join(", ")})`,
);

function showWarningWithoutBlocking(text: string): void {
  Bun.spawn([process.execPath, ...process.argv.slice(1)], {
    env: { ...process.env, HDAY_HELPER_SHOW_WARNING: text },
    stdio: ["ignore", "ignore", "ignore"],
    detached: true,
  }).unref();
}

function openFromTray(url: string): void {
  if (!openUrlInBrowser(url)) logLine(`Failed to open ${url} in the default browser`, true);
}

// Windows-only; a no-op everywhere else — see tray.ts.
const trayHelperUrl = candidateHelperUrls(HOST, PORT)[0]!;
runtime.trayHandle = await startTray(`Worktime .hday Helper — ${HOST}:${PORT}`, {
  onOpenStatus: () => openFromTray(`${trayHelperUrl}/health`),
  onSettings: () => openFromTray(`${trayHelperUrl}/settings`),
  onLogs: () => openFromTray(`${trayHelperUrl}/logs`),
  onToggleAutostart: () => {
    const enable = !isAutostartEnabled();
    if (setAutostart(enable)) logLine(`Start with Windows turned ${enable ? "on" : "off"}`);
    else logLine("Could not change the Start with Windows setting in the registry", true);
  },
  onRestart: () => {
    void spawnReplacementAndExit("Restart requested from tray menu");
  },
  onQuit: () => {
    void quitFromTray();
  },
  onStartupError: (detail) => logLine(detail, true),
}, { offerAutostart: IS_COMPILED });

const TRAY_STATUS_POLL_INTERVAL_MS = 5_000;

if (isTraySupported() && !runtime.trayHandle) {
  showWarningWithoutBlocking(
    `The helper is running without its tray icon.\n\nStatus: ${trayHelperUrl}/health\n` +
      `To stop it, end ${basename(process.execPath)} in Task Manager.\n\n` +
      `Details are in ${LOG_FILE_PATH}.`,
  );
}

if (runtime.trayHandle) {
  // A self-scheduling setTimeout, not setInterval: the latter would fire the
  // next check regardless of whether the previous one has resolved, and an
  // unreachable network share's OS-level connect/DNS timeout can easily run
  // longer than TRAY_STATUS_POLL_INTERVAL_MS. Piling up overlapping
  // stat/access calls that way would consume libuv's (small, fixed-size)
  // threadpool, delaying unrelated fs work elsewhere in the app — e.g. a
  // real /hday/:username request's own file read. Scheduling the next check
  // only after the current one settles guarantees at most one in flight.
  const pollShareStatusForTray = async () => {
    try {
      const status: TrayStatus = (await isShareAccessibleAsync()) ? "ok" : "error";
      runtime.trayHandle?.updateStatus(status);
    } finally {
      setTimeout(() => void pollShareStatusForTray(), TRAY_STATUS_POLL_INTERVAL_MS);
    }
  };
  void pollShareStatusForTray();
}
