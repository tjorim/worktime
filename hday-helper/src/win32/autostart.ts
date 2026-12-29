/**
 * "Start with Windows": a value under the current user's `Run` registry key,
 * which Windows executes at sign-in. No administrator rights needed. Only
 * call these on Windows, from the built EXE (`process.execPath` is the thing
 * registered).
 */

import { loadWin32 } from "./ffi";
import { toFixedUtf16LE } from "./structs";

export const RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
export const RUN_VALUE = "WorktimeHdayHelper";

// (HKEY)(ULONG_PTR)(LONG)0x80000001 — sign-extended on x64.
const HKEY_CURRENT_USER = 0xffffffff80000001n;
const REG_SZ = 1;
const RRF_RT_REG_SZ = 0x00000002;

function wide(text: string): Uint8Array {
  return toFixedUtf16LE(text, text.length + 1);
}

/** The registered command line: the EXE's path, quoted for the spaces it may contain. */
export function autostartCommand(execPath: string): string {
  return `"${execPath}"`;
}

/** True only when sign-in starts *this* EXE; a moved or renamed one reads as off, and enabling repairs it. */
export function isAutostartEnabled(): boolean {
  const data = new Uint8Array(65_536);
  const size = new Uint8Array(4);
  new DataView(size.buffer).setUint32(0, data.length, true);
  const status = loadWin32().advapi32.RegGetValueW(
    HKEY_CURRENT_USER,
    wide(RUN_KEY),
    wide(RUN_VALUE),
    RRF_RT_REG_SZ,
    null,
    data,
    size,
  );
  if (status !== 0) return false;
  // The size includes the terminating null.
  const bytes = new DataView(size.buffer).getUint32(0, true);
  const value = new TextDecoder("utf-16le").decode(data.subarray(0, Math.max(0, bytes - 2)));
  return value.toLowerCase() === autostartCommand(process.execPath).toLowerCase();
}

/** Turns "Start with Windows" on or off, and reports whether the registry accepted it. */
export function setAutostart(enabled: boolean): boolean {
  const { advapi32 } = loadWin32();
  if (!enabled) return advapi32.RegDeleteKeyValueW(HKEY_CURRENT_USER, wide(RUN_KEY), wide(RUN_VALUE)) === 0;
  const command = wide(autostartCommand(process.execPath));
  return (
    advapi32.RegSetKeyValueW(HKEY_CURRENT_USER, wide(RUN_KEY), wide(RUN_VALUE), REG_SZ, command, command.length) === 0
  );
}
