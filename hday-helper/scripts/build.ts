/**
 * Builds the standalone executable. CI, the release workflow and local builds
 * all go through here, so they can't drift apart.
 *
 *   bun hday-helper/scripts/build.ts [outfile]
 *
 * The icon and file properties can only be written when this runs on Windows;
 * a cross-compiled EXE works the same but has neither.
 */

import { readFileSync } from "fs";
import { join } from "path";

const root = join(import.meta.dir, "..");
const outfile = process.argv[2] ?? "worktime-hday-helper.exe";

const args = [
  "build",
  join(root, "src", "main.ts"),
  "--compile",
  "--target=bun-windows-x64",
  // The helper reads .env itself — see src/env.ts.
  "--no-compile-autoload-dotenv",
  `--outfile=${outfile}`,
  "--windows-hide-console",
];
if (process.platform === "win32") {
  const version = readFileSync(join(root, "..", "VERSION"), "utf-8").trim();
  args.push(
    `--windows-icon=${join(root, "assets", "app-icon.ico")}`,
    "--windows-title=Worktime .hday Helper",
    "--windows-description=Worktime .hday Helper",
    "--windows-publisher=Worktime",
    `--windows-version=${version}.0`,
  );
}

const build = Bun.spawnSync([process.execPath, ...args], { stdout: "inherit", stderr: "inherit" });
process.exit(build.exitCode);
