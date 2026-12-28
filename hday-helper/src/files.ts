/** Reading and writing `.hday` files in the share directory. */

import { createHash } from "crypto";
import { accessSync, constants, existsSync, renameSync, readFileSync, statSync, unlinkSync, writeFileSync } from "fs";
import { access as accessAsync, readFile, stat as statAsync } from "fs/promises";
import { basename, join, resolve, sep } from "path";
import { SHARE_DIR } from "./config";

// ---------------------------------------------------------------------------
// Per-user write mutex — serializes concurrent writes to the same .hday file
// ---------------------------------------------------------------------------

export const writeLocks = new Map<string, Promise<unknown>>();

export function withUserLock<T>(filePath: string, fn: () => Promise<T>): Promise<T> {
  const prev = writeLocks.get(filePath) ?? Promise.resolve();
  const next = prev.then(fn, fn);
  // Non-rejecting tail used as chain anchor; pruned from the map on completion
  // to prevent unbounded growth. Guard ensures we don't prune a newer entry.
  let tail: Promise<unknown>;
  const cleanup = () => { if (writeLocks.get(filePath) === tail) writeLocks.delete(filePath); };
  tail = next.then(cleanup, cleanup);
  writeLocks.set(filePath, tail);
  return next;
}

// ---------------------------------------------------------------------------
// Custom error types
// ---------------------------------------------------------------------------

export class HdayFileNotFoundError extends Error {
  constructor(username: string) {
    super(`File not found for user: ${username}`);
    this.name = "HdayFileNotFoundError";
  }
}

export class HdayConflictError extends Error {
  constructor() {
    super("Conflict: file has changed since last read");
    this.name = "HdayConflictError";
  }
}

export class ShareNotAccessibleError extends Error {
  constructor(detail: string) {
    super(detail);
    this.name = "ShareNotAccessibleError";
  }
}

export class TeamNotFoundError extends Error {
  constructor(detail: string) {
    super(detail);
    this.name = "TeamNotFoundError";
  }
}

export class PayloadTooLargeError extends Error {
  constructor() {
    super("Request body exceeds the maximum allowed size");
    this.name = "PayloadTooLargeError";
  }
}

// ---------------------------------------------------------------------------
// Etag helpers
// ---------------------------------------------------------------------------

export function computeEtag(content: string): string {
  return `sha256:${createHash("sha256").update(content, "utf8").digest("hex")}`;
}

// ---------------------------------------------------------------------------
// Username sanitization + path resolution
// ---------------------------------------------------------------------------

export const USERNAME_RE = /^[a-zA-Z0-9][a-zA-Z0-9._-]*$/;

export function getHdayPath(username: string): string {
  if (!USERNAME_RE.test(username) || username.includes("..")) {
    throw new RangeError("Invalid username format");
  }

  // basename() acts as an additional path-injection sanitizer
  const safeFilename = basename(`${username}.hday`);

  const resolvedShare = resolve(SHARE_DIR);
  const filePath = resolve(join(resolvedShare, safeFilename));

  // Ensure the resolved path stays inside the share directory
  if (!filePath.startsWith(resolvedShare.endsWith(sep) ? resolvedShare : resolvedShare + sep)) {
    throw new RangeError("Invalid username format");
  }

  return filePath;
}

// ---------------------------------------------------------------------------
// Team path helpers — config files live in {SHARE_DIR}/config/
// ---------------------------------------------------------------------------

export function getConfigDir(): string {
  return resolve(join(SHARE_DIR, "config"));
}

export function getTeamFilePath(teamId: string, ext: string): string {
  if (!USERNAME_RE.test(teamId) || teamId.includes("..")) {
    throw new RangeError("Invalid team_id format");
  }
  const safeFilename = basename(`${teamId}.${ext}`);
  const configDir = getConfigDir();
  const filePath = resolve(join(configDir, safeFilename));
  if (!filePath.startsWith(configDir.endsWith(sep) ? configDir : configDir + sep)) {
    throw new RangeError("Invalid team_id format");
  }
  return filePath;
}

// ---------------------------------------------------------------------------
// File-system helpers
// ---------------------------------------------------------------------------

export function checkShareAccessible(): void {
  try {
    const stat = statSync(SHARE_DIR);
    if (!stat.isDirectory()) {
      throw new ShareNotAccessibleError("Share path is not a directory");
    }
    accessSync(SHARE_DIR, constants.R_OK | constants.W_OK);
  } catch (err) {
    if (err instanceof ShareNotAccessibleError) throw err;
    throw new ShareNotAccessibleError(
      `Share directory not accessible: ${err instanceof Error ? err.message : String(err)}`,
    );
  }
}

export function isShareAccessible(): boolean {
  try {
    checkShareAccessible();
    return true;
  } catch {
    return false;
  }
}

// Async twin of isShareAccessible(), used only by the tray's periodic status
// poll (see bootstrap below). statSync/accessSync are fine inside a request
// handler — they block only that one request, same as any other synchronous
// work a handler does — but a *timer* calling them on an interval regardless
// of traffic is different: on a slow or unreachable network share (this
// function's whole reason to exist), the sync syscalls can block for the
// OS's full network timeout, freezing every other request the single-threaded
// server is trying to handle at the same time. fs/promises' stat/access run
// on Node/Bun's libuv thread pool instead, so the event loop stays free.
export async function isShareAccessibleAsync(): Promise<boolean> {
  try {
    const stat = await statAsync(SHARE_DIR);
    if (!stat.isDirectory()) return false;
    await accessAsync(SHARE_DIR, constants.R_OK | constants.W_OK);
    return true;
  } catch {
    return false;
  }
}

export function readHdayFile(username: string): { raw: string; etag: string } {
  checkShareAccessible();

  const filePath = getHdayPath(username);

  if (!existsSync(filePath)) {
    throw new HdayFileNotFoundError(username);
  }

  const raw = readFileSync(filePath, "utf-8");
  return { raw, etag: computeEtag(raw) };
}

export async function readHdayFileAsync(username: string): Promise<{ raw: string; etag: string }> {
  checkShareAccessible();

  const filePath = getHdayPath(username);

  try {
    const raw = await readFile(filePath, "utf-8");
    return { raw, etag: computeEtag(raw) };
  } catch (err) {
    if (err instanceof Error && "code" in err && err.code === "ENOENT") {
      throw new HdayFileNotFoundError(username);
    }
    throw err;
  }
}

export function writeHdayFile(username: string, content: string, expectedEtag: string | null): Promise<string> {
  checkShareAccessible();

  const filePath = getHdayPath(username);
  return withUserLock(filePath, async () => {
    const fileExists = existsSync(filePath);

    // Conflict detection (inside lock so ETag check and write are atomic)
    if (expectedEtag === null) {
      // No etag means "create new file" — must not already exist.
      if (fileExists) {
        throw new HdayConflictError();
      }
    } else {
      if (!fileExists) {
        // Client sent an etag but the file no longer exists — precondition failure.
        throw new HdayConflictError();
      }
      const currentRaw = readFileSync(filePath, "utf-8");
      if (computeEtag(currentRaw) !== expectedEtag) {
        throw new HdayConflictError();
      }
    }

    // Unique temp path prevents concurrent requests from clobbering each other's tmp file
    const tmpPath = `${filePath}.${Math.random().toString(36).slice(2)}.tmp`;
    try {
      writeFileSync(tmpPath, content, "utf-8");
      renameSync(tmpPath, filePath);
    } finally {
      try {
        if (existsSync(tmpPath)) unlinkSync(tmpPath);
      } catch {
        // ignore cleanup failure
      }
    }

    return computeEtag(content);
  });
}
