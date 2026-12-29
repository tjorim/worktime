/** Where the helper runs and how it is configured. */

import { dirname, join, resolve } from "path";
import { loadEnvFile } from "./env";
import VERSION_FILE from "../../VERSION" with { type: "text" };

// ---------------------------------------------------------------------------
// Configuration
// ---------------------------------------------------------------------------

export const HELPER_VERSION = VERSION_FILE.trim();

/** True in a built executable, false under `bun run`. */
export const IS_COMPILED = /^(\/\$bunfs|[A-Z]:[\\/]~BUN)/i.test(Bun.main);

// The .env file, the log and the default share folder live next to the EXE.
// Windows starts login programs in System32, so move there first.
if (IS_COMPILED && process.platform === "win32") process.chdir(dirname(process.execPath));

/** The folder that holds `.env` and `hday-helper.log`. */
export const APP_DIR = process.cwd();
export const ENV_FILE_PATH = join(APP_DIR, ".env");

// Loaded before any setting below is read. A restart drops these again so that
// the new process sees later edits to the file.
export let ENV_FILE_ERROR: string | null = null;
export let KEYS_FROM_ENV_FILE: string[] = [];
try {
  KEYS_FROM_ENV_FILE = loadEnvFile(ENV_FILE_PATH);
} catch (err) {
  ENV_FILE_ERROR = `Could not read ${ENV_FILE_PATH}: ${err instanceof Error ? err.message : String(err)}`;
}

export const SHARE_DIR = resolve(process.env.SHARE_DIR ?? "./hday_files");
export const PORT = parseInt(process.env.PORT || "8080", 10) || 8080;
export const HOST = process.env.HOST || "127.0.0.1";
export const CORS_ORIGINS = (process.env.CORS_ORIGINS ?? "http://localhost:5173")
  .split(",")
  .map((s) => s.trim())
  .filter(Boolean);
// Extra Host header values (host:port) allowed on top of the auto-derived set
// computed from HOST/PORT — see isAllowedHostHeader().
export const ALLOWED_HOSTS = (process.env.ALLOWED_HOSTS ?? "")
  .split(",")
  .map((s) => s.trim())
  .filter(Boolean);
export const MAX_REQUEST_BODY_BYTES = 10 * 1024 * 1024; // 10 MiB
export const MAX_SETTINGS_BODY_BYTES = 64 * 1024; // form submissions are tiny; this is generous
export const ENV_KEYS = ["SHARE_DIR", "PORT", "HOST", "CORS_ORIGINS", "ALLOWED_HOSTS"] as const;
export type EnvKey = (typeof ENV_KEYS)[number];
// Set by tests only, so a valid POST /settings can be exercised over real HTTP
// without the test process detaching a second, untracked OS process — see
// hday-helper/tests/helper.test.ts's "GET/POST /settings" suite.
export const SKIP_RESTART_FOR_TESTS = process.env.HDAY_HELPER_SKIP_RESTART_FOR_TESTS === "1";
// Set only on a child spawned by performSettingsRestart() in lifecycle.ts (never by a
// user or by the tray's plain "Restart", which don't need a handoff) — this
// process is a *candidate* replacement that must report back whether it
// actually bound before the parent decides whether to stop itself. See
// openHandoffCoordinator() and notifyRestartHandoff() there.
export const RESTART_HANDOFF_TOKEN = process.env.HDAY_HELPER_RESTART_TOKEN ?? null;
export const RESTART_HANDOFF_CALLBACK = process.env.HDAY_HELPER_RESTART_CALLBACK ?? null;
