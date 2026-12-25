import { redact } from "@tanstack/redact/vite";
import { paraglideVitePlugin } from "@inlang/paraglide-js";
import tailwindcss from "@tailwindcss/vite";
import reactPlugin from "@vitejs/plugin-react";
import { msw } from "msw/vite";
import { readdirSync } from "node:fs";
import { resolve } from "node:path";
import { defineConfig } from "vite";
import { VitePWA } from "vite-plugin-pwa";

import { changelogPlugin } from "./vite-plugin-changelog.ts";

// Read version from package.json for injection
import packageJson from "./package.json" with { type: "json" };

// Builds with the mock API inside: what the browser tests run against (see e2e/serve.mjs).
const isMockBuild = process.env.VITE_MSW === "true";
const fixtures = resolve(import.meta.dirname, "e2e/fixtures");

export default defineConfig(({ command }) => ({
  resolve: {
    alias: {
      "@": resolve(import.meta.dirname, "src"),
    },
  },
  define: {
    __APP_VERSION__: JSON.stringify(packageJson.version),
  },
  plugins: [
    changelogPlugin(),
    paraglideVitePlugin({
      project: "./project.inlang",
      outdir: "./src/paraglide",
      // Dev and build share outdir, so both write real files: Paraglide's virtual modules
      // only resolve in the process that wrote them. Dev groups messages because one module
      // per message makes page loads several times slower.
      outputStructure: "message-modules",
      messageModuleSize: command === "serve" ? 100 : 1,
      strategy: ["localStorage", "preferredLanguage", "baseLocale"],
    }),
    redact({
      preset: "full",
      environments: ["client"],
      // Client-only mount; no Activity boundaries or Fragment DOM refs are used.
      features: { hydration: false, activity: false, fragmentRefs: false },
    }),
    reactPlugin(),
    // Serves /mockServiceWorker.js from the msw package in dev. Nothing imports `virtual:msw`,
    // so the worker script is never emitted into dist, except in a mock build.
    msw({ mode: isMockBuild ? "worker-only" : "auto" }),
    tailwindcss(),
    VitePWA({
      // MSW registers its own worker at the same "/" scope, so a mock build has no app worker.
      disable: command === "build" && isMockBuild,
      // "prompt" (not "autoUpdate") so the app controls when the new SW activates,
      // via the "new version available" toast (see src/app/pwa/PwaUpdateToast.tsx).
      registerType: "prompt",
      // We call registerSW ourselves from PwaUpdateToast instead of the
      // plugin's auto-injected <script>, so it can drive the toast UI.
      injectRegister: false,
      manifest: {
        name: "Worktime - Schedule & Time Off",
        short_name: "Worktime",
        description:
          "Work schedule tracker and time-off manager supporting multiple roster patterns",
        start_url: "/",
        scope: "/",
        display: "standalone",
        theme_color: "#0d6efd",
        background_color: "#ffffff",
        icons: [
          { src: "/assets/icons/icon-192.png", sizes: "192x192", type: "image/png" },
          { src: "/assets/icons/icon-512.png", sizes: "512x512", type: "image/png" },
          {
            src: "/assets/icons/icon-192-maskable.png",
            sizes: "192x192",
            type: "image/png",
            purpose: "maskable",
          },
          {
            src: "/assets/icons/icon-512-maskable.png",
            sizes: "512x512",
            type: "image/png",
            purpose: "maskable",
          },
        ],
      },
      workbox: {
        // App-shell precache: build output plus static assets copied from public/.
        globPatterns: ["**/*.{js,css,html,ico,png,svg,woff,woff2}"],
        // push-sw.js is imported as code below, not precached content.
        // The manifest.icons entries below are already added to the precache (with their
        // own `?__WB_REVISION__=` query) by vite-plugin-pwa's manifest-icon injection, so
        // also matching them via globPatterns registers the same URL twice with two
        // different revisioning schemes — workbox rejects that as a conflicting entry and
        // the SW fails to install. Excluding them here leaves the manifest-icon injection
        // as the only source, which still guarantees they're precached.
        globIgnores: [
          "push-sw.js",
          "assets/icons/icon-192.png",
          "assets/icons/icon-512.png",
          "assets/icons/icon-192-maskable.png",
          "assets/icons/icon-512-maskable.png",
        ],
        // Adds the push/notificationclick handlers (public/push-sw.js) to the generated
        // service worker via importScripts, rather than switching to injectManifest —
        // keeps the existing precaching/update-toast behavior completely untouched.
        importScripts: ["push-sw.js"],
        navigateFallbackDenylist: [/^\/api\//],
        runtimeCaching: [
          {
            urlPattern: ({ url }) => url.pathname.startsWith("/api/"),
            handler: "NetworkFirst",
            options: {
              cacheName: "api-cache",
              networkTimeoutSeconds: 10,
              cacheableResponse: { statuses: [0, 200] },
            },
          },
        ],
      },
      // Keep the SW inactive in dev so it never fights with the MSW mock worker
      // (which registers its own worker at the same "/" scope under VITE_MSW=true).
      devOptions: {
        enabled: false,
      },
    }),
  ],
  css: {
    transformer: "lightningcss",
  },
  build: {
    outDir: "dist",
    assetsDir: "assets",
    // Workbox precaches every JS chunk and its SW intercepts all fetches for them, so
    // Vite's <link rel="modulepreload"> tags are redundant once the SW is active — and
    // Chromium then discards them with a "cross-world service worker resource mismatch"
    // console warning, since the preload and the actual module fetch are resolved through
    // different paths (network vs. SW-served cache).
    modulePreload: false,
    sourcemap: false,
    minify: isMockBuild ? false : "terser",
    cssMinify: "lightningcss",
    terserOptions: {
      compress: {
        drop_console: true,
        drop_debugger: true,
        pure_funcs: ["console.log", "console.info", "console.debug"],
      },
      mangle: {
        toplevel: true,
      },
    },
    rollupOptions: {
      // A mock build also holds the component fixtures, at the path they have in the repository.
      input: [
        resolve(import.meta.dirname, "index.html"),
        ...(isMockBuild
          ? readdirSync(fixtures)
              .filter((name) => name.endsWith(".html"))
              .map((name) => resolve(fixtures, name))
          : []),
      ],
      output: {
        chunkFileNames: "assets/js/[name]-[hash].js",
        entryFileNames: "assets/js/[name]-[hash].js",
        assetFileNames: "assets/[ext]/[name]-[hash].[ext]",
        manualChunks(id) {
          const normalizedId = id.replaceAll("\\", "/");
          if (normalizedId.includes("/node_modules/")) {
            if (
              /\/node_modules\/(react|react-dom|scheduler|@tanstack[/\\]redact)\//.test(
                normalizedId,
              )
            ) {
              return "vendor-react";
            }
            if (
              normalizedId.includes("/node_modules/@tanstack/react-table/") ||
              normalizedId.includes("/node_modules/@tanstack/table-core/")
            ) {
              return "vendor-table";
            }
            if (
              normalizedId.includes("/node_modules/@tanstack/react-db/") ||
              normalizedId.includes("/node_modules/@tanstack/db/") ||
              normalizedId.includes("/node_modules/@tanstack/query-db-collection/")
            ) {
              return "vendor-db";
            }
            if (
              normalizedId.includes("/node_modules/@tanstack/react-query/") ||
              normalizedId.includes("/node_modules/@tanstack/query-core/")
            ) {
              return "vendor-query";
            }
            if (normalizedId.includes("/node_modules/@schedule-x/")) {
              return "vendor-calendar";
            }
            if (
              normalizedId.includes("/node_modules/temporal-polyfill/") ||
              normalizedId.includes("/node_modules/temporal-spec/") ||
              normalizedId.includes("/node_modules/temporal-utils/")
            ) {
              return "vendor-temporal";
            }
            // Chart and form libraries are only reachable from lazy tabs/modals. Left in the
            // catch-all group they would ride along in the chunk the entry statically imports.
            if (
              normalizedId.includes("/node_modules/@tanstack/charts/") ||
              normalizedId.includes("/node_modules/preact/")
            ) {
              return "vendor-charts";
            }
            if (
              normalizedId.includes("/node_modules/@tanstack/form-core/") ||
              normalizedId.includes("/node_modules/@tanstack/react-form/")
            ) {
              return "vendor-form";
            }
            if (normalizedId.includes("/dayjs/")) {
              return "vendor-utils";
            }
            if (normalizedId.includes("/frappe-gantt/")) {
              return "vendor-gantt";
            }
            // Base UI parts only lazy views use (pickers, menus, disclosures; the
            // welcome wizard and schedule tab load on demand, apps#247). The shared
            // internals, dialog, tabs and tooltip stay in the catch-all group.
            if (
              /\/node_modules\/@base-ui\/react\/(accordion|alert-dialog|checkbox|checkbox-group|collapsible|combobox|context-menu|menu|menubar|popover|radio|radio-group|select|separator|switch)\//.test(
                normalizedId,
              )
            ) {
              return "vendor-base-ui-lazy";
            }
            return "vendor";
          }
        },
      },
    },
  },
  server: {
    port: 5173,
    strictPort: true,
    proxy: {
      "/api": { target: "http://127.0.0.1:8000", changeOrigin: true },
    },
    open: true,
    cors: true,
  },
}));
