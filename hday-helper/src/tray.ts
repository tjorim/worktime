/**
 * Windows system tray icon for the .hday helper (#1291) — main-thread side.
 *
 * The Windows EXE is built without a console (`--windows-hide-console`), so
 * this is its whole interface: a status-colored tray icon (green = share
 * reachable, gray = starting up, red = share unreachable), a context menu
 * (open status, settings, logs, start with Windows, restart, quit), and message boxes for
 * problems the icon can't report.
 *
 * The actual Win32 window/message-pump/menu logic runs in a separate Worker
 * thread (`tray-worker-entry.ts`, bundled to `tray-worker.generated.js`),
 * not here and not on the thread `main.ts` serves HTTP requests from —
 * `Shell_NotifyIcon`'s context menu (`TrackPopupMenu`) blocks synchronously
 * until the user picks an item or dismisses it, and running that on the
 * HTTP server's own thread would freeze request handling for as long as the
 * tray menu stayed open. See `tray-worker-entry.ts`'s header for the full
 * rationale and the message protocol `startTray()` speaks below.
 *
 * This is the one part of the helper with no CI coverage — there's no
 * Windows GUI runner to verify a real `Shell_NotifyIconW`/`WndProc` round
 * trip against, only whatever this file's own logic tests can check without
 * actually calling into `user32.dll`/`shell32.dll`. See the "Tray icon
 * (Windows) — manual QA" section in `hday-helper/README.md` before shipping
 * a change here.
 */

import { readFileSync } from "fs";
import okPngPath from "../assets/tray-icon-ok.png" with { type: "file" };
import startingPngPath from "../assets/tray-icon-starting.png" with { type: "file" };
import errorPngPath from "../assets/tray-icon-error.png" with { type: "file" };
import trayWorkerBundlePath from "./tray-worker.generated.js" with { type: "file" };
import { loadWin32 } from "./win32/ffi";
import { MB_ICONERROR, MB_ICONWARNING, MB_SETFOREGROUND, SW_SHOWNORMAL } from "./win32/constants";
import { toFixedUtf16LE } from "./win32/structs";

export type TrayStatus = "starting" | "ok" | "error";

export interface TrayCallbacks {
  onOpenStatus: () => void;
  onSettings: () => void;
  onLogs: () => void;
  onToggleAutostart: () => void;
  onRestart: () => void;
  onQuit: () => void;
  /** Why no tray icon could be created. */
  onStartupError: (detail: string) => void;
}

export interface TrayHandle {
  updateStatus(status: TrayStatus): void;
  /** Asks the tray worker to remove the icon and clean up before resolving — bounded by a short grace period so a wedged worker can never hang process shutdown. */
  destroy(): Promise<void>;
}

// How long to wait for the worker to report ready/failed before giving up
// and continuing without a tray icon at all (never hangs startup).
const STARTUP_TIMEOUT_MS = 10_000;
// How long destroy() waits for the worker's cleanup to finish before just
// terminating it — this runs during process shutdown, so it must be short.
const SHUTDOWN_GRACE_MS = 1_000;

/** The tray icon and message boxes exist on Windows only. */
export function isTraySupported(): boolean {
  return process.platform === "win32";
}

/** A null-terminated UTF-16 string, as the `W` Win32 APIs take them. */
function wide(text: string): Uint8Array {
  return toFixedUtf16LE(text, text.length + 1);
}

/** Opens a URL in the user's default browser and reports whether Windows accepted it. No-op elsewhere. */
export function openUrlInBrowser(url: string): boolean {
  if (!isTraySupported()) return false;
  const result = loadWin32().shell32.ShellExecuteW(null, wide("open"), wide(url), null, null, SW_SHOWNORMAL);
  // ShellExecuteW signals success with any value above 32.
  return Number(result) > 32;
}

/** Shows a message box and blocks until it is dismissed. No-op elsewhere. */
export function showMessageBox(text: string, kind: "error" | "warning"): void {
  if (!isTraySupported()) return;
  const icon = kind === "error" ? MB_ICONERROR : MB_ICONWARNING;
  loadWin32().user32.MessageBoxW(null, wide(text), wide("Worktime .hday Helper"), icon | MB_SETFOREGROUND);
}

interface WorkerOutgoingMessage {
  type: "ready" | "initFailed" | "command" | "shutdownComplete";
  reason?: string;
  command?: "openStatus" | "settings" | "logs" | "toggleAutostart" | "restart" | "quit";
}

/**
 * Starts the tray worker and waits for it to report ready or failed. Returns
 * `null` (after passing why to `onStartupError`) on any failure — a tray that
 * can't be created must never take the HTTP server down with it.
 */
export async function startTray(
  tooltip: string,
  callbacks: TrayCallbacks,
  { offerAutostart = false }: { offerAutostart?: boolean } = {},
): Promise<TrayHandle | null> {
  if (!isTraySupported()) return null;

  let icons: Record<TrayStatus, Uint8Array>;
  try {
    icons = {
      ok: readFileSync(okPngPath),
      starting: readFileSync(startingPngPath),
      error: readFileSync(errorPngPath),
    };
  } catch (err) {
    callbacks.onStartupError(`Failed to read tray icon assets: ${err}`);
    return null;
  }

  let worker: Worker;
  try {
    worker = new Worker(trayWorkerBundlePath);
  } catch (err) {
    callbacks.onStartupError(`Failed to start the tray worker: ${err}`);
    return null;
  }

  return new Promise<TrayHandle | null>((resolve) => {
    let settled = false;

    const failStartup = (reason: unknown) => {
      if (settled) return;
      settled = true;
      clearTimeout(timeout);
      callbacks.onStartupError(`Tray initialization failed: ${reason}`);
      worker.terminate();
      resolve(null);
    };

    const timeout = setTimeout(() => failStartup("worker did not respond within timeout"), STARTUP_TIMEOUT_MS);

    worker.onerror = (err) => failStartup(err.message ?? err);

    worker.onmessage = (event: MessageEvent<WorkerOutgoingMessage>) => {
      const msg = event.data;
      if (!settled) {
        if (msg.type === "ready") {
          settled = true;
          clearTimeout(timeout);
          resolve(makeHandle(worker));
        } else if (msg.type === "initFailed") {
          failStartup(msg.reason);
        }
        return;
      }
      if (msg.type === "command" && msg.command) {
        switch (msg.command) {
          case "openStatus":
            callbacks.onOpenStatus();
            break;
          case "settings":
            callbacks.onSettings();
            break;
          case "logs":
            callbacks.onLogs();
            break;
          case "toggleAutostart":
            callbacks.onToggleAutostart();
            break;
          case "restart":
            callbacks.onRestart();
            break;
          case "quit":
            callbacks.onQuit();
            break;
        }
      }
    };

    worker.postMessage({ type: "init", icons, tooltip, offerAutostart });
  });
}

function makeHandle(worker: Worker): TrayHandle {
  let destroyed = false;
  return {
    updateStatus(status: TrayStatus) {
      worker.postMessage({ type: "status", status });
    },
    async destroy() {
      if (destroyed) return;
      destroyed = true;
      await new Promise<void>((resolve) => {
        let done = false;
        const finish = () => {
          if (done) return;
          done = true;
          resolve();
        };
        const graceTimer = setTimeout(finish, SHUTDOWN_GRACE_MS);
        worker.onmessage = (event: MessageEvent<WorkerOutgoingMessage>) => {
          if (event.data?.type === "shutdownComplete") {
            clearTimeout(graceTimer);
            finish();
          }
        };
        worker.onerror = () => {
          clearTimeout(graceTimer);
          finish();
        };
        worker.postMessage({ type: "shutdown" });
      });
      worker.terminate();
    },
  };
}
