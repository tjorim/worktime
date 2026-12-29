/** Validating and saving what `/settings` submits. */

import { accessSync, constants, existsSync, mkdirSync, statSync, writeFileSync } from "fs";
import { ALLOWED_HOSTS, CORS_ORIGINS, ENV_FILE_PATH, ENV_KEYS, type EnvKey, HOST, PORT, SHARE_DIR } from "./config";
import { formatEnvValue } from "./env";

// ---------------------------------------------------------------------------
// Settings — GET/POST /settings rewrites .env from scratch with just the four
// known keys, then triggers a full self-restart so PORT/HOST changes take
// effect (rather than distinguishing which settings are hot-reloadable).
// ---------------------------------------------------------------------------

export interface SettingsFormValues {
  SHARE_DIR: string;
  HOST: string;
  PORT: string;
  CORS_ORIGINS: string;
  ALLOWED_HOSTS: string;
}

// This process's own config, in the same shape a submitted settings form
// takes — the source of truth GET /settings pre-fills the form with, and
// performSettingsRestart() rolls `.env` back to if a restart's replacement
// never confirms it bound.
export function currentEnvValues(): SettingsFormValues {
  return {
    SHARE_DIR,
    HOST,
    PORT: String(PORT),
    CORS_ORIGINS: CORS_ORIGINS.join(","),
    ALLOWED_HOSTS: ALLOWED_HOSTS.join(","),
  };
}

export function writeEnvFile(values: Record<EnvKey, string>): void {
  const lines = ENV_KEYS.map((key) => `${key}=${formatEnvValue(values[key])}`);
  writeFileSync(ENV_FILE_PATH, lines.join("\n") + "\n", "utf-8");
}

export function validateSettingsForm(values: SettingsFormValues): string | null {
  // writeEnvFile() interpolates each value directly into a "KEY=value" .env
  // line; an embedded \r or \n would inject extra lines that a dotenv parser
  // reads as additional (or duplicate, shadowing) keys.
  for (const key of ENV_KEYS) {
    if (/[\r\n\0]/.test(values[key])) {
      return `${key} must not contain line breaks or null characters.`;
    }
  }
  if (!values.SHARE_DIR.trim()) return "SHARE_DIR must not be empty.";
  if (!values.HOST.trim()) return "HOST must not be empty.";
  const port = Number(values.PORT);
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    return "PORT must be a whole number between 1 and 65535.";
  }
  return null;
}

// CSRF defense for POST /settings: browsers attach an `Origin` header to
// cross-origin POSTs (form submissions included) even though this endpoint
// has no CORS preflight to gate them — without this check, any website the
// user's browser visits could silently reconfigure and restart the helper.
// A same-origin request either omits Origin (older browsers, curl, direct
// tools) or sends one matching Host; only a present-and-mismatched Origin
// means cross-origin, so that's the only case rejected.
export function isSameOriginRequest(req: Request): boolean {
  const origin = req.headers.get("Origin");
  if (origin === null) return true;
  const host = req.headers.get("Host");
  if (!host) return false;
  try {
    return new URL(origin).host === host;
  } catch {
    return false;
  }
}

// Verifying a HOST/PORT change can actually bind *before* the current (known
// good) server is stopped for it — otherwise an unbindable value would pass
// validation, get written to .env, and strand the helper: the old server is
// already gone, the detached replacement fails to start, and every future
// launch keeps loading the same bad .env. An unchanged HOST/PORT is skipped
// since it's already proven bindable — trying to rebind it here would always
// collide with the currently running server.
//
// Probing the exact (host, port) pair directly would falsely collide with
// our own still-running listener only when HOST changes, PORT does not, and
// one of the two addresses is the 0.0.0.0 wildcard (which covers every
// interface, including whatever specific address the other one names) — that
// combination is probed on an OS-picked port (port: 0) instead, which only
// proves the new host is bindable *somewhere*, not on the exact target port.
// Every other change (a different PORT is always a different port than the
// one we hold; two distinct non-wildcard hosts never overlap) is probed on
// the exact pair, which also catches an unrelated process already squatting
// on it — something the weaker port-0 probe can't detect. That residual gap
// (0.0.0.0 involved, same PORT) is real: an unrelated process could still
// grab the exact address between this probe and the actual restart. Rather
// than trusting this validation forever, performSettingsRestart() in lifecycle.ts
// closes it with a handoff protocol — where possible it keeps this listener
// up until a spawned replacement actually confirms it bound, and everywhere
// else it at least rolls .env back and rebinds this process if that
// confirmation never comes, instead of stranding the helper (#1295).
//
// Shared with performSettingsRestart()'s stop-vs-spawn ordering below: true
// when `host:port` cannot be bound while this process's own listener
// (HOST:PORT) is still up, because the wildcard covers every interface,
// including whatever specific one the other address names. Two listeners
// that satisfy this can never coexist, no matter how the restart is
// sequenced — the current one must come down before the other can bind.
// Shared with candidateHelperHosts() below: "0.0.0.0" and its IPv6
// equivalent "::" both mean "every interface," not a single concrete
// address — so either one covers whatever specific interface the other
// side of a comparison names.
export function isWildcardBindAddress(host: string): boolean {
  return host === "0.0.0.0" || host === "::";
}

export function couldCollideWithCurrentListener(host: string, port: number): boolean {
  return host !== HOST && port === PORT && (isWildcardBindAddress(host) || isWildcardBindAddress(HOST));
}

export async function checkAddressBindable(host: string, port: number): Promise<string | null> {
  if (host === HOST && port === PORT) return null;

  try {
    if (couldCollideWithCurrentListener(host, port)) {
      const hostProbe = Bun.serve({ hostname: host, port: 0, fetch: () => new Response(null, { status: 204 }) });
      await hostProbe.stop();
    } else {
      const probe = Bun.serve({ hostname: host, port, fetch: () => new Response(null, { status: 204 }) });
      await probe.stop();
    }
    return null;
  } catch (err) {
    return `Could not bind to ${host}:${port} (${err instanceof Error ? err.message : String(err)}). Settings were not saved.`;
  }
}

// Verifying a candidate SHARE_DIR is usable *before* committing to a restart
// — same rationale as checkAddressBindable for HOST/PORT: catch a bad value
// here, with the current (working) instance still up to report it, rather
// than only discovering it via a 503 from /health after restarting into it.
// A directory with nothing in it yet is fine — that's how a fresh or newly
// emptied share gets populated — so this only checks the path can actually
// be created/read/written, not that it already contains any files.
export function checkShareDirUsable(dir: string): string | null {
  try {
    if (!existsSync(dir)) {
      mkdirSync(dir, { recursive: true });
    }
    if (!statSync(dir).isDirectory()) {
      return `SHARE_DIR "${dir}" is not a directory. Settings were not saved.`;
    }
    accessSync(dir, constants.R_OK | constants.W_OK);
    return null;
  } catch (err) {
    return `SHARE_DIR "${dir}" is not accessible (${err instanceof Error ? err.message : String(err)}). Settings were not saved.`;
  }
}
