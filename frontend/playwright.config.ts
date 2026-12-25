import { createHash } from "node:crypto";

import { defineConfig, devices } from "@playwright/test";

// Every checkout has its own pair of ports (20000-29999, the same on each run), so a run never tests another worktree's app and
// worktrees can run browser tests side by side. PLAYWRIGHT_PORT overrides
// the first; the second is the next one up.
const checkout = createHash("sha256")
  .update(import.meta.dirname)
  .digest()
  .readUInt32BE(0);
const port = Number(process.env.PLAYWRIGHT_PORT ?? 20_000 + (checkout % 5_000) * 2);
const baseURL = `http://localhost:${port}`;
export const pwaURL = `http://localhost:${port + 1}`;

export default defineConfig({
  testDir: "./e2e",
  fullyParallel: false,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  // Stop repeated matrix failures early on PRs; main/manual runs retain full diagnostics.
  maxFailures: process.env.CI && process.env.GITHUB_EVENT_NAME === "pull_request" ? 3 : undefined,
  workers: process.env.CI ? 4 : undefined,
  reporter: process.env.CI ? [["github"], ["html", { open: "never" }]] : "list",
  use: {
    baseURL,
    trace: "on-first-retry",
  },
  projects: [
    {
      name: "setup",
      testMatch: /auth\.setup\.ts/,
    },
    {
      name: "chromium",
      use: { ...devices["Desktop Chrome"] },
      testIgnore: /\.(authenticated|pwa)\.spec\.ts/,
    },
    // Specs matching *.authenticated.spec.ts run pre-logged-in and past
    // onboarding (see e2e/auth.setup.ts) instead of hitting the real Keycloak
    // login flow and the first-run wizard.
    {
      name: "chromium-authenticated",
      use: { ...devices["Desktop Chrome"], storageState: "e2e/.auth/user.json" },
      testMatch: /\.authenticated\.spec\.ts/,
      dependencies: ["setup"],
    },
    // Specs matching *.pwa.spec.ts need the real service worker, which the mock build
    // leaves out, so they run against the production build.
    {
      name: "chromium-pwa",
      use: { ...devices["Desktop Chrome"], baseURL: pwaURL },
      testMatch: /\.pwa\.spec\.ts/,
    },
  ],
  // Both variants are built one after the other and then served by one process.
  webServer: {
    command: "node e2e/serve.mjs",
    env: { E2E_MOCK_PORT: String(port), E2E_PWA_PORT: String(port + 1) },
    url: pwaURL,
    timeout: 240_000,
  },
});
