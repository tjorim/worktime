/**
 * The helper's own `.env` reader. Bun's autoloading is switched off in the
 * built executables (see `scripts/build.ts`): it differs between Bun releases,
 * cuts a value at any `#` and turns `\n` inside quotes into a line break, all
 * of which can corrupt a Windows path. Here every value is literal.
 */

import { readFileSync } from "fs";

const LINE_RE = /^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/;
const QUOTED_RE = /^(["'])(.*?)\1\s*(?:#.*)?$/;

/**
 * Parses `KEY=value` lines. A `#` starts a comment only at the start of a line
 * or after whitespace; quotes around a value are removed. `\$` reads as `$`,
 * which is how `/settings` has always written it.
 */
export function parseEnvFile(content: string): Record<string, string> {
  const values: Record<string, string> = {};
  // Notepad may start the file with a byte-order mark; trim() removes it.
  for (const line of content.split(/\r?\n/)) {
    const match = LINE_RE.exec(line.trim());
    if (!match) continue;
    const [, key, rest] = match as unknown as [string, string, string];
    const quoted = QUOTED_RE.exec(rest);
    const value = quoted ? quoted[2]! : rest.replace(/(^|\s+)#.*$/, "");
    values[key] = value.replace(/\\\$/g, "$");
  }
  return values;
}

/** The inverse of `parseEnvFile` for one value without line breaks. */
export function formatEnvValue(value: string): string {
  const escaped = value.replace(/\$/g, "\\$");
  if (!/#|^\s|\s$|^["']/.test(value)) return escaped;
  const quote = value.includes("'") ? '"' : "'";
  return `${quote}${escaped}${quote}`;
}

/**
 * Sets the variables from the file at `path` that the environment doesn't
 * already define, and returns their names. A missing file is not an error.
 */
export function loadEnvFile(path: string, env: NodeJS.ProcessEnv = process.env): string[] {
  let content: string;
  try {
    content = readFileSync(path, "utf-8");
  } catch (err) {
    if ((err as NodeJS.ErrnoException).code === "ENOENT") return [];
    throw err;
  }
  const loaded: string[] = [];
  for (const [key, value] of Object.entries(parseEnvFile(content))) {
    if (env[key] !== undefined) continue;
    env[key] = value;
    loaded.push(key);
  }
  return loaded;
}
