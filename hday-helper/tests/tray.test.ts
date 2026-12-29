/**
 * Tests for the platform-independent pieces of `tray.ts` — everything that
 * doesn't touch `user32.dll`/`shell32.dll` and so can actually run in CI
 * (which has no Windows GUI runner; see `hday-helper/README.md`'s tray
 * section). `startTray()`'s actual Win32 work happens in a separate Worker
 * (`tray-worker-entry.ts`, tested in `tray-worker-entry.test.ts`) — here it's
 * exercised only via `isTraySupported()` returning false on this
 * (non-Windows) platform, which makes it resolve to `null` without ever
 * spawning that worker.
 */

import { describe, expect, test } from "bun:test";
import { isTraySupported, openUrlInBrowser, showMessageBox, startTray } from "../src/tray";

describe("isTraySupported", () => {
  test("is false on this (non-Windows) platform", () => {
    // This suite only ever runs on Linux/macOS CI, so process.platform is
    // never "win32" here — this just documents the guard exists and is the
    // reason startTray() and friends are safe to call unconditionally
    // below without ever touching bun:ffi's dlopen or spawning a Worker.
    expect(isTraySupported()).toBe(false);
  });
});

describe("tray functions on a non-Windows platform", () => {
  test("startTray resolves to null without throwing or spawning a worker", async () => {
    await expect(
      startTray("tooltip", {
        onOpenStatus: () => {},
        onSettings: () => {},
        onLogs: () => {},
        onToggleAutostart: () => {},
        onRestart: () => {},
        onQuit: () => {},
        onStartupError: () => {},
      }),
    ).resolves.toBeNull();
  });

  test("openUrlInBrowser and showMessageBox are no-ops", () => {
    expect(openUrlInBrowser("http://127.0.0.1:8080/health")).toBe(false);
    expect(() => showMessageBox("text", "error")).not.toThrow();
  });
});
