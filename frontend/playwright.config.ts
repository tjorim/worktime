import { defineConfig, devices } from "@playwright/test";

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
    baseURL: "http://localhost:8000",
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
      use: { ...devices["Desktop Chrome"], baseURL: "http://localhost:4174" },
      testMatch: /\.pwa\.spec\.ts/,
    },
  ],
  // Both variants are built one after the other and then served by one process.
  webServer: {
    command: "node e2e/serve.mjs",
    url: "http://localhost:4174",
    reuseExistingServer: !process.env.CI,
    timeout: 240_000,
  },
});
