import { fileURLToPath } from "node:url";
import { paraglideVitePlugin } from "@inlang/paraglide-js";
import reactPlugin from "@vitejs/plugin-react";
import { resolve } from "node:path";
import { defineConfig } from "vitest/config";

import { changelogPlugin } from "./vite-plugin-changelog.ts";

// Read version from package.json for injection in tests
import packageJson from "./package.json" with { type: "json" };

// Tests in a `.test.ts` file run in plain Node: no simulated browser, no mock server, and files share a worker. These
// need one of the three, because they touch the DOM, call the mocked API or change global state.
const browserTests = [
  "tests/app/hooks/usePlannedTaskNotifications.test.ts",
  "tests/app/hooks/useShiftCalculation.test.ts",
  "tests/app/providers/useOngoingSync.test.ts",
  "tests/app/providers/useSyncSignal.test.ts",
  "tests/config/oidc.test.ts",
  "tests/features/calendar/unified/useCalendarRangeData.test.ts",
  "tests/features/schedule/useTransferCalculations.test.ts",
  "tests/features/settings/appBackup.test.ts",
  "tests/features/settings/hooks/useSettingsResetFlow.test.ts",
  "tests/features/settings/time-tracking/useJsonDraft.test.ts",
  "tests/features/status/useCountdown.test.ts",
  "tests/features/status/useDaysOff.test.ts",
  "tests/features/status/useLiveShiftStatus.test.ts",
  "tests/features/sync/useFirstSyncFlow.test.ts",
  "tests/features/time-off/useHdayHelperChangeSignal.test.ts",
  "tests/features/time-tracking/hooks/useWeeklyTimeTrackingSummary.test.ts",
  "tests/hooks/useApiClient.test.ts",
  "tests/hooks/useEventForm.test.ts",
  "tests/hooks/useFormattedShiftTime.test.ts",
  "tests/hooks/useGanttTasks.test.ts",
  "tests/hooks/useKeyboardShortcuts.test.ts",
  "tests/hooks/useLiveTime.test.ts",
  "tests/hooks/useLocalStorage.test.ts",
  "tests/hooks/usePushSubscription.test.ts",
  "tests/hooks/useStatisticsWorkingDays.test.ts",
  "tests/hooks/useSyncedState.test.ts",
  "tests/hooks/useTimeOffExport.test.ts",
  "tests/hooks/useTimeTrackingStorage.test.ts",
  "tests/lib/api/apiClient.test.ts",
  "tests/lib/dates/displayConsistency.test.ts",
  "tests/lib/db/collectionsMutationCommit.test.ts",
  "tests/lib/db/collectionsReplace.test.ts",
  "tests/lib/db/collectionsTriggerPull.test.ts",
  "tests/lib/db/reassignLabel.test.ts",
  "tests/lib/db/settingsReplacement.test.ts",
  "tests/lib/db/timeOffImport.test.ts",
  "tests/lib/hday-helper/hdayHelper.test.ts",
  "tests/lib/hday/hday.test.ts",
  "tests/lib/push/pushNotifications.test.ts",
  "tests/lib/storage/preferenceStorage.test.ts",
  "tests/lib/sync/syncClient.test.ts",
  "tests/lib/sync/syncDatasetsMatch.test.ts",
  "tests/mocks/scenarioHandlers.test.ts",
];

// Vitest gets a copy of its own: it empties the directory it compiles to, which broke a type check, build or browser test
// that used `src/paraglide` at the same time or after it.
const paraglideTestDir = resolve(import.meta.dirname, ".vitest/paraglide");

export default defineConfig({
  define: {
    __APP_VERSION__: JSON.stringify(packageJson.version),
  },
  plugins: [
    changelogPlugin(),
    // oxlint-disable-next-line @typescript-eslint/no-explicit-any -- paraglide plugin types don't match vitest's plugin type
    paraglideVitePlugin({
      project: "./project.inlang",
      outdir: paraglideTestDir,
      strategy: ["localStorage", "preferredLanguage", "baseLocale"],
    }) as any,
    reactPlugin() as ReturnType<typeof reactPlugin>,
  ],
  resolve: {
    alias: [
      { find: /^@\/paraglide(\/|$)/, replacement: `${paraglideTestDir}$1` },
      { find: "@tests", replacement: resolve(import.meta.dirname, "tests") },
      { find: "@", replacement: resolve(import.meta.dirname, "src") },
      {
        find: "frappe-gantt",
        replacement: fileURLToPath(new URL("tests/__mocks__/frappe-gantt.ts", import.meta.url)),
      },
      {
        find: "virtual:pwa-register/react",
        replacement: fileURLToPath(
          new URL("tests/__mocks__/virtual-pwa-register-react.ts", import.meta.url),
        ),
      },
    ],
  },
  test: {
    globals: true,
    // A worker per CPU in CI, where nothing else runs. Vitest's default leaves one idle.
    maxWorkers: process.env.CI ? "100%" : undefined,
    projects: [
      {
        extends: true,
        test: {
          name: "logic",
          include: ["tests/**/*.test.ts", "scripts/**/*.test.{ts,mjs}"],
          exclude: browserTests,
          environment: "node",
          isolate: false,
        },
      },
      {
        extends: true,
        test: {
          name: "browser",
          include: ["tests/**/*.test.tsx", ...browserTests],
          environment: "happy-dom",
          setupFiles: ["./tests/setup.ts"],
        },
      },
    ],
    typecheck: {
      tsconfig: "./tsconfig.app.json",
    },
    coverage: {
      provider: "v8",
      include: ["src/**"],
      exclude: ["src/paraglide/**", "src/main.tsx", "src/assets/**"],
      reporter: ["text", "lcov"],
      // Floors just below the measured totals (statements 84.28, branches 79.54, functions 84.54, lines 86.19), so
      // coverage cannot regress unnoticed. Raise them as tests are added; never lower them to land a change.
      thresholds: { statements: 84, branches: 79, functions: 84, lines: 86 },
    },
  },
});
