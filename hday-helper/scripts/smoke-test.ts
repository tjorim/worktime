/**
 * Starts the built EXE and checks what only the real binary can show: it runs,
 * finds the .env file next to itself when started from elsewhere, serves
 * /health and writes its log, and a second launch hands over to the first and
 * exits. Windows only.
 *
 *   bun hday-helper/scripts/smoke-test.ts <executable>
 */

import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "fs";
import { tmpdir } from "os";
import { basename, join, resolve } from "path";

const executable = process.argv[2];
if (!executable) throw new Error("Usage: bun hday-helper/scripts/smoke-test.ts <executable>");

const dir = mkdtempSync(join(tmpdir(), "hday-smoke-"));
const appDir = join(dir, "app");
// A "#" and a space: both have broken .env paths before.
const shareDir = join(dir, "share #1");
mkdirSync(appDir);
const exe = join(appDir, basename(resolve(executable)));
copyFileSync(executable, exe);
const port = 20000 + Math.floor(Math.random() * 20000);
writeFileSync(join(appDir, ".env"), `PORT=${port}\nSHARE_DIR="${shareDir}"\n`);

const env = { ...process.env };
for (const key of ["PORT", "SHARE_DIR", "HOST", "CORS_ORIGINS", "ALLOWED_HOSTS"]) delete env[key];
const launch = () => Bun.spawn([exe], { cwd: dir, env, stdout: "inherit", stderr: "inherit" });

async function health(): Promise<{ status: string; share_dir: string }> {
  const deadline = Date.now() + 30_000;
  for (;;) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/health`, { signal: AbortSignal.timeout(2_000) });
      return (await response.json()) as { status: string; share_dir: string };
    } catch (err) {
      if (Date.now() > deadline) throw new Error(`No answer on port ${port}: ${err}`);
      await Bun.sleep(250);
    }
  }
}

const helper = launch();
let failed = false;
try {
  const body = await health();
  if (body.status !== "ok" || body.share_dir !== shareDir) {
    throw new Error(`Unexpected /health (expected share_dir ${shareDir}): ${JSON.stringify(body)}`);
  }
  const second = launch();
  const exitCode = await Promise.race([second.exited, Bun.sleep(20_000).then(() => null)]);
  if (exitCode !== 0) {
    second.kill();
    throw new Error(`A second launch should exit with 0, got ${exitCode ?? "no exit (a message box?)"}`);
  }
  console.log("Smoke test passed");
} catch (err) {
  console.error(err);
  failed = true;
} finally {
  try {
    console.log(readFileSync(join(appDir, "hday-helper.log"), "utf-8"));
  } catch {
    console.error("The helper wrote no log file");
    failed = true;
  }
  // /T also ends a warning box started by the helper (see main.ts).
  Bun.spawnSync(["taskkill", "/F", "/T", "/IM", basename(exe)]);
  await helper.exited;
  try {
    rmSync(dir, { recursive: true, force: true });
  } catch {
    // Windows may hold the EXE a moment longer; the temp folder is disposable.
  }
}
process.exit(failed ? 1 : 0);
