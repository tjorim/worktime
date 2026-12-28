import { describe, expect, test } from "bun:test";
import { mkdtempSync, rmSync, writeFileSync } from "fs";
import { tmpdir } from "os";
import { join } from "path";
import { formatEnvValue, loadEnvFile, parseEnvFile } from "../src/env";

describe("parseEnvFile", () => {
  test("keeps Windows paths literal, including # and backslash-n", () => {
    const parsed = parseEnvFile(
      ['SHARE_DIR=Z:\\team#1\\new', 'QUOTED="\\\\server\\share\\new"', "ADMIN=\\\\server\\C\\$\\worktime"].join("\r\n"),
    );
    expect(parsed).toEqual({
      SHARE_DIR: "Z:\\team#1\\new",
      QUOTED: "\\\\server\\share\\new",
      ADMIN: "\\\\server\\C$\\worktime",
    });
  });

  test("handles comments, quotes, export, spacing and a byte-order mark", () => {
    const content = '\uFEFFPORT=8080 # the port\n# HOST=ignored\n\nexport A = spaced  \nB="x # y" # note "z"\nC=\n';
    expect(parseEnvFile(content)).toEqual({ PORT: "8080", A: "spaced", B: "x # y", C: "" });
  });

  test("reads \\$ as $, so a folder starting with $ needs the backslash doubled", () => {
    expect(parseEnvFile("A=Z:\\$data\nB=Z:\\\\$data")).toEqual({ A: "Z:$data", B: "Z:\\$data" });
  });

  test("reads back whatever formatEnvValue writes", () => {
    const values = [
      "plain",
      "Z:\\a b",
      "/mnt/Q$/x",
      "/mnt/a\\$HOME",
      "Z:\\team #1",
      " padded ",
      '"quoted"',
      "it's #2",
      "",
    ];
    for (const value of values) {
      expect(parseEnvFile(`K=${formatEnvValue(value)}`).K).toBe(value);
    }
  });
});

describe("loadEnvFile", () => {
  test("never overrides the environment and returns only what it set", () => {
    const dir = mkdtempSync(join(tmpdir(), "hday-env-"));
    try {
      writeFileSync(join(dir, ".env"), "PORT=1\nHOST=from-file\n");
      const env: NodeJS.ProcessEnv = { PORT: "2" };
      expect(loadEnvFile(join(dir, ".env"), env)).toEqual(["HOST"]);
      expect(env).toEqual({ PORT: "2", HOST: "from-file" });
      expect(loadEnvFile(join(dir, "missing"), env)).toEqual([]);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
