import type { Page } from "@playwright/test";

/**
 * `E2E_REVIEW=1` turns the suite into a screenshot run for a pull request: every
 * capture is written and the behaviour specs also run in dark mode.
 */
export const reviewing = Boolean(process.env.E2E_REVIEW);

/**
 * Themes for specs whose assertions do not depend on colour. Specs that scan with
 * axe or read computed colours loop over both themes themselves.
 */
export const behaviourThemes = (reviewing ? ["light", "dark"] : ["light"]) as readonly (
  | "light"
  | "dark"
)[];

/** Captures a page for review; does nothing in a normal test run. */
export async function reviewScreenshot(
  page: Page,
  options: Parameters<Page["screenshot"]>[0],
): Promise<void> {
  if (reviewing) await page.screenshot(options);
}
