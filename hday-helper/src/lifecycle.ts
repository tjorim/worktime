/** Starting, restarting and quitting the server. */

import { type TrayHandle } from "./tray";
import { ENV_KEYS, KEYS_FROM_ENV_FILE, HOST, PORT, RESTART_HANDOFF_CALLBACK, RESTART_HANDOFF_TOKEN } from "./config";
import { logLine } from "./logging";
import { loggedHandleRequest } from "./routes";
import { type SettingsFormValues, couldCollideWithCurrentListener, writeEnvFile } from "./settings";

/** The server and tray handles, shared between bootstrap and the restart/quit paths. */
export const runtime: { httpServer: ReturnType<typeof Bun.serve> | null; trayHandle: TrayHandle | null } = {
  httpServer: null, // set at bootstrap; performSettingsRestart() may reassign it
  trayHandle: null, // Windows only — see tray.ts's startTray()
};

// Tail end of the tray's manual "Restart" menu item: stop serving, spawn a
// replacement process (inheriting this process's env unchanged — a plain
// restart doesn't change SHARE_DIR/HOST/PORT/CORS_ORIGINS, so there's no
// staleness to fix), and exit. HOST/PORT are unchanged, so — unlike
// performSettingsRestart() below — there's no alternate address to hand off
// to first: this process must give up the port before the replacement can
// even attempt to bind it, with no way to confirm success before exiting.
export async function spawnReplacementAndExit(logMessage: string): Promise<void> {
  logLine(logMessage);
  await runtime.trayHandle?.destroy();
  try {
    await runtime.httpServer?.stop();
  } catch (err) {
    logLine(`Failed to stop server cleanly before restart: ${err instanceof Error ? err.message : String(err)}`, true);
  }

  // This process may itself be a settings-restart candidate that inherited
  // HDAY_HELPER_RESTART_TOKEN/CALLBACK (see performSettingsRestart() below) —
  // those must not propagate to a plain restart's replacement. Its
  // coordinator is long closed by the time any future restart happens, so a
  // child that inherited them would bind fine, retry reporting success
  // against a dead callback, then shut itself back down as an unconfirmed
  // handoff (see notifyRestartHandoff()) — leaving nothing running.
  const childEnv = { ...process.env };
  delete childEnv.HDAY_HELPER_RESTART_TOKEN;
  delete childEnv.HDAY_HELPER_RESTART_CALLBACK;
  // Let the replacement read .env again, with any edits made since startup.
  for (const key of KEYS_FROM_ENV_FILE) delete childEnv[key];

  try {
    const child = Bun.spawn([process.execPath, ...process.argv.slice(1)], {
      cwd: process.cwd(),
      env: childEnv,
      stdio: ["ignore", "ignore", "ignore"],
      detached: true,
    });
    child.unref();
  } catch (err) {
    logLine(`Failed to spawn replacement process: ${err instanceof Error ? err.message : String(err)}`, true);
  }

  process.exit(0);
}

export interface HandoffOutcome {
  ok: boolean;
  error?: string;
}

// Opens a short-lived, loopback-only coordination channel a spawned candidate
// replacement can call back into to report whether it actually bound — see
// performSettingsRestart() below and the RESTART_HANDOFF_TOKEN/CALLBACK
// handling in main.ts. Deliberately independent of HOST/PORT (and of
// `httpServer`/handleRequest's own routing, CORS, and Host-header allowlist):
// it has to keep working even when the restart requires stopping the main
// listener first, and a random unguessable token is by itself enough
// authorization for a one-shot, loopback-only, single-use signal.
export function openHandoffCoordinator(): {
  url: string;
  token: string;
  outcome: Promise<HandoffOutcome>;
  close: () => void;
} {
  const token = crypto.randomUUID();
  let resolveOutcome!: (outcome: HandoffOutcome) => void;
  const outcome = new Promise<HandoffOutcome>((resolve) => {
    resolveOutcome = resolve;
  });

  const coordinator = Bun.serve({
    hostname: "127.0.0.1",
    port: 0,
    fetch: async (req) => {
      if (req.method !== "POST") return new Response(null, { status: 405 });
      let body: { token?: unknown; ok?: unknown; error?: unknown };
      try {
        body = await req.json();
      } catch {
        return new Response(null, { status: 400 });
      }
      if (body.token !== token) return new Response(null, { status: 403 });
      resolveOutcome({ ok: body.ok === true, error: typeof body.error === "string" ? body.error : undefined });
      return new Response(null, { status: 204 });
    },
  });

  return {
    url: `http://127.0.0.1:${coordinator.port}/`,
    token,
    outcome,
    close: () => {
      // Not force-closed: the report that just resolved `outcome` is itself
      // an in-flight request on this same server, still waiting on the 204
      // response above to reach the replacement. Force-closing here would
      // race that response — if lost, the replacement (thinking its report
      // never arrived) retries against a coordinator that's already gone,
      // then shuts itself back down as an unconfirmed handoff even though
      // this side already knows it succeeded, potentially leaving neither
      // process listening. A plain stop() only stops accepting *new*
      // connections, letting that response finish delivering normally.
      try {
        coordinator.stop();
      } catch {
        // Already stopped — nothing more to clean up.
      }
    },
  };
}

// The child-side counterpart to openHandoffCoordinator() above — called only
// when this process was itself spawned as a settings-restart candidate (see
// RESTART_HANDOFF_TOKEN/CALLBACK in config.ts); a no-op (treated
// as already "confirmed") for a plain launch or a tray restart, neither of
// which set them. Retries briefly since the parent's coordinator can take a
// moment to come up after spawning this process. Returns whether the report
// was actually delivered — main.ts shuts this process back
// down when a *successful* bind couldn't be confirmed, rather than leave it
// running unconfirmed: the parent's own wait will have already timed out by
// then and rolled back to the previous configuration, so an unconfirmed
// "success" left running here would otherwise become a second, orphaned
// listener on top of that.
export async function notifyRestartHandoff(ok: boolean, error?: string): Promise<boolean> {
  if (!RESTART_HANDOFF_TOKEN || !RESTART_HANDOFF_CALLBACK) return true;

  const attempts = 5;
  for (let attempt = 1; attempt <= attempts; attempt++) {
    try {
      const res = await fetch(RESTART_HANDOFF_CALLBACK, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ token: RESTART_HANDOFF_TOKEN, ok, error }),
      });
      if (res.ok) return true;
    } catch {
      // Parent's coordinator may not be listening yet, or may already be gone.
    }
    if (attempt < attempts) await new Promise((r) => setTimeout(r, 200));
  }
  return false;
}

// Generous relative to an in-process bind attempt (milliseconds) plus its own
// EADDRINUSE retry loop (BIND_RETRY_ATTEMPTS * BIND_RETRY_DELAY_MS, a few
// seconds) — this only needs to cover genuine slowness, not the happy path.
export const RESTART_HANDOFF_TIMEOUT_MS = 15_000;

// Settings-triggered restart (POST /settings): unlike spawnReplacementAndExit
// (the tray's plain "Restart"), a HOST/PORT change is an unproven hypothesis
// until some process has actually bound it — checkAddressBindable only rules
// out the *obviously* unbindable cases, and can still be fooled by an
// unrelated process grabbing the exact target address in between (see its
// comment, and #1295). This closes that gap with a handoff: spawn the
// replacement, let it attempt the real bind on the real target address, and
// only commit to the change once it reports back success over
// openHandoffCoordinator() — rolling `.env` back to `oldValues` and keeping
// this process alive otherwise, rather than stopping unconditionally and
// hoping.
//
// When the target address is the one this process already holds — an
// unchanged HOST/PORT, or the wildcard/same-port overlap
// couldCollideWithCurrentListener() identifies — the two listeners can never
// coexist, so this still has to stop first and hand off blind on that front;
// the coordinator (loopback-only, independent of HOST/PORT) still lets it
// detect a failed bind afterward and roll back rather than exiting regardless.
//
// The caller (POST /settings) must send its HTTP response before doing
// anything that might call process.exit() — otherwise the response can be
// cut off mid-flight, never reaching the browser that submitted the form.
// So on success this hands back a `finish` callback (stop-if-needed, then
// exit) for the caller to invoke only *after* the response has actually
// been returned — exactly the role the settings-restart path's `setTimeout`
// already played before this handoff protocol existed. On failure, by
// contrast, this process's own recovery (rolling `.env` back, rebinding if
// it had already given up the address) is already complete by the time this
// returns — nothing is deferred, and `newValues` was never actually applied.
export type SettingsRestartOutcome = { ok: true; finish: () => Promise<void> } | { ok: false; error: string };

export async function performSettingsRestart(
  oldValues: SettingsFormValues,
  newValues: SettingsFormValues,
  newHost: string,
  newPort: number,
): Promise<SettingsRestartOutcome> {
  writeEnvFile(newValues);
  logLine(`Settings saved via /settings; restarting on ${newHost}:${newPort}`);

  const mustStopFirst = (newHost === HOST && newPort === PORT) || couldCollideWithCurrentListener(newHost, newPort);

  const coordinator = openHandoffCoordinator();
  const childEnv = { ...process.env };
  for (const key of [...ENV_KEYS, ...KEYS_FROM_ENV_FILE]) delete childEnv[key];
  childEnv.HDAY_HELPER_RESTART_TOKEN = coordinator.token;
  childEnv.HDAY_HELPER_RESTART_CALLBACK = coordinator.url;

  const rollback = async (reason: string): Promise<SettingsRestartOutcome> => {
    coordinator.close();
    writeEnvFile(oldValues);
    logLine(`Restart to ${newHost}:${newPort} failed (${reason}); keeping ${HOST}:${PORT}`, true);
    if (runtime.httpServer === null) {
      // Already gave up the address trying to hand off — rebind it
      // ourselves so this process keeps serving instead of exiting stranded.
      try {
        runtime.httpServer = await startServer();
      } catch (rebindErr) {
        // Both the candidate address and now the one this process used to
        // hold are unbindable — there's no configuration left it can serve.
        // Exit (once this response has actually been sent, same as every
        // other deferred exit here) rather than linger alive with no
        // listener at all, which would be worse than the stranding this
        // handoff exists to prevent: at least a manual
        // restart can recover from a process that's actually gone.
        logLine(
          `Could not rebind ${HOST}:${PORT} either (${rebindErr instanceof Error ? rebindErr.message : String(rebindErr)}) — exiting`,
          true,
        );
        setTimeout(() => process.exit(1), 50);
      }
    }
    return { ok: false, error: `Could not start the helper on ${newHost}:${newPort} (${reason}). Settings were not saved.` };
  };

  if (mustStopFirst) {
    // Deliberately not awaited: this process is still in the middle of
    // handling the very request whose response will become this restart's
    // outcome, and Server.stop()'s promise only resolves once every active
    // connection — including this one — has finished. Awaiting it here would
    // deadlock: this request can't finish until stop() resolves, and stop()
    // won't resolve until this request finishes. Firing it without waiting
    // still starts releasing the port immediately (the replacement's own
    // EADDRINUSE retry loop in startServer() absorbs whatever gap remains).
    runtime.httpServer?.stop().catch((err: unknown) => {
      logLine(`Failed to stop server cleanly before restart: ${err instanceof Error ? err.message : String(err)}`, true);
    });
    runtime.httpServer = null;
  }

  try {
    const child = Bun.spawn([process.execPath, ...process.argv.slice(1)], {
      cwd: process.cwd(),
      env: childEnv,
      stdio: ["ignore", "ignore", "ignore"],
      detached: true,
    });
    child.unref();
  } catch (err) {
    return await rollback(`failed to spawn replacement process: ${err instanceof Error ? err.message : String(err)}`);
  }

  const timeout = new Promise<HandoffOutcome>((resolve) =>
    setTimeout(
      () => resolve({ ok: false, error: "replacement did not confirm startup in time" }),
      RESTART_HANDOFF_TIMEOUT_MS,
    ),
  );
  const result = await Promise.race([coordinator.outcome, timeout]);
  coordinator.close();

  if (!result.ok) {
    return await rollback(result.error ?? "unknown error");
  }

  logLine(`Replacement confirmed on ${newHost}:${newPort} — handing off`);
  return {
    ok: true,
    finish: async () => {
      await runtime.trayHandle?.destroy();
      if (!mustStopFirst) {
        // Otherwise already stopped above, before the replacement was spawned.
        try {
          await runtime.httpServer?.stop();
        } catch (err) {
          logLine(`Failed to stop server cleanly after handoff: ${err instanceof Error ? err.message : String(err)}`, true);
        }
      }
      process.exit(0);
    },
  };
}

export async function quitFromTray(): Promise<void> {
  logLine("Quit requested from tray menu");
  await runtime.trayHandle?.destroy();
  try {
    await runtime.httpServer?.stop();
  } catch (err) {
    logLine(`Failed to stop server cleanly before quitting: ${err instanceof Error ? err.message : String(err)}`, true);
  }
  process.exit(0);
}

// A self-restart (see spawnReplacementAndExit and performSettingsRestart)
// spawns the replacement before this process's own `server.stop()` is
// guaranteed to have fully released the port on every platform — retry
// binding for a few seconds instead of failing immediately on EADDRINUSE.
export const BIND_RETRY_ATTEMPTS = 20;
export const BIND_RETRY_DELAY_MS = 150;

export async function startServer(): Promise<ReturnType<typeof Bun.serve>> {
  for (let attempt = 1; attempt <= BIND_RETRY_ATTEMPTS; attempt++) {
    try {
      return Bun.serve({
        hostname: HOST,
        port: PORT,
        fetch: loggedHandleRequest,
      });
    } catch (err) {
      const isAddrInUse = err instanceof Error && "code" in err && err.code === "EADDRINUSE";
      if (isAddrInUse && attempt < BIND_RETRY_ATTEMPTS) {
        await new Promise((r) => setTimeout(r, BIND_RETRY_DELAY_MS));
        continue;
      }
      throw err;
    }
  }
  // Unreachable: the loop above always either returns or throws.
  throw new Error("unreachable");
}
