/** Request and diagnostic logging. */

import { APP_DIR } from "./config";
import { appendFileSync, existsSync, renameSync, statSync, writeFileSync } from "fs";
import { join } from "path";
import { formatSseEvent } from "./watch";

// ---------------------------------------------------------------------------
// Logging — fans each per-request log line out to the console (as before),
// an in-memory ring buffer (backs GET /logs' initial view and survives
// nothing — it's just cheap to serve from), and a size-capped rotating file
// on disk (survives a restart or crash even with no console attached).
// ---------------------------------------------------------------------------

export const LOG_RING_BUFFER_SIZE = 500;
// Unauthenticated and reachable over the LAN (HOST=0.0.0.0) — cap concurrent
// /logs/events connections so opening many of them can't exhaust file
// descriptors/memory (each holds an open controller and a keepalive timer).
export const MAX_LOG_SSE_SUBSCRIBERS = 50;
export const LOG_FILE_PATH = join(APP_DIR, "hday-helper.log");
export const LOG_FILE_BACKUP_PATH = `${LOG_FILE_PATH}.1`;
export const LOG_FILE_MAX_BYTES = 5 * 1024 * 1024; // 5 MiB

export const logRingBuffer: string[] = [];
export const logSseSubscribers = new Set<ReadableStreamDefaultController<Uint8Array>>();

export function broadcastLogLine(line: string): void {
  if (logSseSubscribers.size === 0) return;
  const payload = formatSseEvent("log_line", { type: "log_line", line });
  for (const controller of logSseSubscribers) {
    try {
      controller.enqueue(payload);
    } catch {
      // Client disconnected between the log call and this broadcast; its
      // stream's cancel() callback removes it from the set.
    }
  }
}

export function appendToLogFile(line: string): void {
  try {
    const stat = existsSync(LOG_FILE_PATH) ? statSync(LOG_FILE_PATH) : null;
    if (stat && stat.size + line.length + 1 > LOG_FILE_MAX_BYTES) {
      // Best-effort rotation: keep exactly one backup, overwriting any older one.
      try {
        renameSync(LOG_FILE_PATH, LOG_FILE_BACKUP_PATH);
      } catch {
        // Backup path unrenameable (e.g. held open on Windows) — truncate in
        // place instead. Losing this batch of history is better than leaving
        // the cap unenforced: every future write would otherwise re-attempt
        // (and re-fail) the same rotation and grow the file without bound.
        try {
          writeFileSync(LOG_FILE_PATH, "", "utf-8");
        } catch {
          // Nothing more we can do; fall through and let the append below run.
        }
      }
    }
    appendFileSync(LOG_FILE_PATH, line + "\n", "utf-8");
  } catch (err) {
    // Logging must never take down request handling (disk full, permissions, ...).
    console.error("Failed to write hday-helper.log:", err);
  }
}

// Pushes an already-formatted line to the ring buffer, log file, and any
// connected /logs/events subscribers — the three sinks reachable over HTTP.
export function recordLogLine(line: string): void {
  logRingBuffer.push(line);
  if (logRingBuffer.length > LOG_RING_BUFFER_SIZE) logRingBuffer.shift();
  appendToLogFile(line);
  broadcastLogLine(line);
}

export function logLine(message: string, isError = false): void {
  const line = `[${new Date().toISOString()}] ${message}`;
  if (isError) console.error(line);
  else console.log(line);
  recordLogLine(line);
}
