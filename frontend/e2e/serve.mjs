/**
 * Builds and serves the app for the browser tests:
 *
 * - http://localhost:8000  the app with the mock API (MSW) and no app service worker
 * - http://localhost:4174  the plain production build with its real service worker
 *
 * The builds run one after the other because both write Paraglide's messages into
 * src/paraglide. A dev server and a build doing that at the same time is how the whole
 * suite used to fail at random. Neither writes into dist/, so a local build stays intact.
 */
import { build, preview } from "vite";

const variants = [
  { port: 4174, outDir: "node_modules/.e2e-pwa-dist", msw: false },
  { port: 8000, outDir: "node_modules/.e2e-mock-dist", msw: true },
];

// vite.config.ts reads VITE_MSW when it is loaded, so set it per build.
for (const { outDir, msw } of variants) {
  if (msw) process.env.VITE_MSW = "true";
  else delete process.env.VITE_MSW;
  await build({
    logLevel: "warn",
    build: { outDir, emptyOutDir: true, reportCompressedSize: false },
  });
}

// Playwright waits for port 4174, so it opens last.
for (const { port, outDir } of variants.toReversed()) {
  await preview({ build: { outDir }, preview: { port, strictPort: true, open: false } });
}
