/** Change notifications for `.hday` files. */

import { watch, type FSWatcher } from "fs";
import { SHARE_DIR } from "./config";
import { readHdayFile } from "./files";
import { logLine } from "./logging";

// ---------------------------------------------------------------------------
// Change notifications — SSE stream for GET /hday/:username/events
//
// Mirrors the main app's own notify-then-pull SSE contract (`sync_changed`
// over `GET /api/sync/events`): the event is only a freshness hint carrying
// the file's current etag, not the file content itself. Clients that already
// know that etag (e.g. because they just pushed it themselves) can ignore
// the notification instead of re-fetching.
//
// A single `fs.watch` on SHARE_DIR is shared across every connected client —
// not one watcher per connection — created lazily on the first subscriber
// and closed once the last one disconnects.
// ---------------------------------------------------------------------------

export const HDAY_SSE_KEEPALIVE_MS = 15_000;
// A single write (temp file + rename, see writeHdayFile) fires more than one
// raw fs.watch event for the same logical change; debounce them into one
// broadcast instead of reading the file and notifying twice.
export const HDAY_SSE_DEBOUNCE_MS = 250;
export const SSE_ENCODER = new TextEncoder();

export interface HdaySseSubscriber {
  controller: ReadableStreamDefaultController<Uint8Array>;
  /** Last etag sent to this subscriber, so directory-watch noise that doesn't
   * actually change the file's content doesn't trigger a redundant event.
   * `null` is a real, distinct value here (the file was deleted) — `hasSent`
   * is what distinguishes "haven't notified yet" from "last notified: gone",
   * so a fresh subscriber isn't mistaken for one that already saw a delete. */
  lastSentEtag: string | null;
  hasSent: boolean;
}

export const hdaySseSubscribers = new Map<string, Set<HdaySseSubscriber>>();
export const hdaySsePendingChecks = new Map<string, ReturnType<typeof setTimeout>>();
export let shareDirWatcher: FSWatcher | null = null;

export function formatSseEvent(event: string, data: unknown): Uint8Array {
  return SSE_ENCODER.encode(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`);
}

export function broadcastHdayChanged(username: string): void {
  const subscribers = hdaySseSubscribers.get(username);
  if (!subscribers || subscribers.size === 0) return;

  let etag: string | null;
  try {
    etag = readHdayFile(username).etag;
  } catch {
    // Deleted, or the share briefly dropped — either way there's no current
    // etag to report; a null etag still tells the client "something changed".
    etag = null;
  }

  const payload = formatSseEvent("hday_changed", { type: "hday_changed", username, etag });
  for (const subscriber of subscribers) {
    if (subscriber.hasSent && subscriber.lastSentEtag === etag) continue;
    subscriber.lastSentEtag = etag;
    subscriber.hasSent = true;
    try {
      subscriber.controller.enqueue(payload);
    } catch {
      // Client disconnected between the watch event and this broadcast;
      // the stream's cancel() callback (below) removes it from the map.
    }
  }
}

export function scheduleHdayChangeCheck(username: string): void {
  const existing = hdaySsePendingChecks.get(username);
  if (existing) clearTimeout(existing);
  hdaySsePendingChecks.set(
    username,
    setTimeout(() => {
      hdaySsePendingChecks.delete(username);
      broadcastHdayChanged(username);
    }, HDAY_SSE_DEBOUNCE_MS),
  );
}

// writeHdayFile() writes to a temp file and rename()s it over the target
// (see its comment for why). A rename between two names in the same watched
// directory only surfaces as a single fs.watch event, and which of the two
// names it reports is runtime/platform-dependent — observed as the temp
// file's own name (not the target's) under Bun on Linux. Recognizing that
// pattern too means the watcher still fires from this server's own writes,
// not just from a direct external overwrite of "<username>.hday".
export const TEMP_HDAY_FILENAME_RE = /^(.+)\.hday\.[^.]+\.tmp$/;

export function usernameFromWatchedFilename(name: string): string | null {
  if (name.endsWith(".hday")) return name.slice(0, -".hday".length);
  const tmpMatch = name.match(TEMP_HDAY_FILENAME_RE);
  return tmpMatch ? tmpMatch[1]! : null;
}

export function ensureShareDirWatcherStarted(): void {
  if (shareDirWatcher) return;
  try {
    shareDirWatcher = watch(SHARE_DIR, (_eventType, filename) => {
      if (!filename) return; // not every platform/event supplies one
      const username = usernameFromWatchedFilename(filename.toString());
      if (username && hdaySseSubscribers.has(username)) {
        scheduleHdayChangeCheck(username);
      }
    });
  } catch (err) {
    logLine(`Failed to watch share directory for .hday changes: ${err}`, true);
  }
}

export function stopShareDirWatcherIfIdle(): void {
  if (hdaySseSubscribers.size === 0 && shareDirWatcher) {
    shareDirWatcher.close();
    shareDirWatcher = null;
  }
}

/** Register a subscriber for one user's change notifications; returns an unsubscribe function. */
export function subscribeToHdayChanges(
  username: string,
  controller: ReadableStreamDefaultController<Uint8Array>,
): () => void {
  let subscribers = hdaySseSubscribers.get(username);
  if (!subscribers) {
    subscribers = new Set();
    hdaySseSubscribers.set(username, subscribers);
  }
  const subscriber: HdaySseSubscriber = { controller, lastSentEtag: null, hasSent: false };
  subscribers.add(subscriber);
  ensureShareDirWatcherStarted();

  return () => {
    subscribers!.delete(subscriber);
    if (subscribers!.size === 0) {
      hdaySseSubscribers.delete(username);
    }
    stopShareDirWatcherIfIdle();
  };
}
