import { expect, test } from "@playwright/test";
import { mockHolidays } from "./mockHolidays";
import { reviewing } from "./review";

// Verify the real cascade and keyboard behavior without an account or helper process.
test.use({ serviceWorkers: "block" });

test.beforeEach(async ({ context }) => {
  await mockHolidays(context);
});
const events = [
  { type: "range", start: "2026/09/14", end: "2026/09/15", flags: [], title: "Annual leave" },
  { type: "range", start: "2026/09/16", end: "2026/09/16", flags: ["half_pm"], title: "Dentist" },
  { type: "range", start: "2026/09/17", end: "2026/09/17", flags: [], title: "Holiday" },
  {
    type: "range",
    start: "2026/09/17",
    end: "2026/09/17",
    flags: ["business"],
    title: "Client visit",
  },
];
const member = {
  username: "alice",
  display_name: "Alice Van den Berg",
  raw: "",
  events,
  etag: "demo",
};

for (const theme of ["light", "dark"] as const) {
  for (const width of [1280, 390]) {
    test(`Team grid layout and hover/focus details (${theme}, ${width}px)`, async ({
      page,
    }, testInfo) => {
      await page.setViewportSize({ width, height: 900 });
      await page.clock.install({ time: new Date("2026-09-15T12:00:00Z") });
      await page.addInitScript((theme) => {
        localStorage.setItem(
          "worktime_user_state",
          JSON.stringify({
            hasCompletedOnboarding: true,
            settings: { enableTimeOff: true, theme },
            lastUsed: { activeTab: "timeoff", timeOffView: "team" },
            accountSyncAnnouncementSeen: false,
            ganttAnnouncementSeen: false,
            crossBorderAnnouncementSeen: false,
          }),
        );
        localStorage.setItem(
          "worktime_device_preferences",
          JSON.stringify({
            hdayHelper: { url: "http://helper.test" },
            lastHdayTeamId: "demo",
          }),
        );
      }, theme);
      await page.route("http://helper.test/**", (route) =>
        route.fulfill(
          /* fixture-contract: hday-helper (separate service) */ {
            contentType: "application/json",
            headers: { "Access-Control-Allow-Origin": "*" },
            body: JSON.stringify(
              route.request().url().includes("/team/")
                ? {
                    team_id: "demo",
                    name: "Demo team",
                    sections: [
                      {
                        title: "Engineering",
                        members: [
                          member,
                          {
                            ...member,
                            username: "ben",
                            display_name: "Benjamin De Smet",
                            events: [],
                          },
                        ],
                      },
                      {
                        title: "Operations",
                        members: [
                          {
                            ...member,
                            username: "charlotte",
                            display_name: "Charlotte Janssens",
                            events: [],
                          },
                        ],
                      },
                    ],
                    members: [
                      member,
                      { ...member, username: "ben", display_name: "Benjamin De Smet", events: [] },
                      {
                        ...member,
                        username: "charlotte",
                        display_name: "Charlotte Janssens",
                        events: [],
                      },
                    ],
                  }
                : { status: "ok" },
            ),
          },
        ),
      );
      await page.goto("/");
      const grid = page.locator("[data-team-grid]");
      await expect(grid).toBeVisible();
      const name = grid.locator("[data-team-name]").first();
      await expect(name).toHaveCSS("width", width === 390 ? "120px" : "180px");
      await expect(name).toHaveCSS("position", "sticky");
      const row = grid.locator("[data-team-member]").first();
      const today = row.locator('[data-date="2026-09-15"]');
      await expect(today).toHaveCSS(
        "background-color",
        theme === "light" ? "rgb(236, 0, 0)" : "rgb(198, 40, 40)",
      );
      await expect(today).toHaveCSS("filter", "brightness(1.2)");
      const ringColor = await today.evaluate((cell) => {
        const probe = document.createElement("span");
        probe.style.color = "var(--wt-team-cal-today-ring)";
        cell.append(probe);
        const color = getComputedStyle(probe).color;
        probe.remove();
        return color;
      });
      await expect
        .poll(() => today.evaluate((cell) => getComputedStyle(cell).boxShadow))
        .toContain(`${ringColor} 0px 0px 0px 2px inset`);
      const todayHeader = grid.locator('th[aria-current="date"]');
      await expect(todayHeader).toHaveCount(1);
      await expect(todayHeader).toHaveText("15");
      await expect(todayHeader).toHaveCSS("background-color", "rgb(255, 193, 7)");
      await expect(todayHeader).toHaveCSS("color", "rgb(0, 0, 0)");
      await expect(todayHeader).toHaveCSS("font-weight", "700");
      const half = row.locator('[data-date="2026-09-16"]');
      await expect(half).toHaveCSS("font-size", "10px");
      await expect(half).toHaveCSS("text-align", "right");
      await expect(half).toHaveCSS("background-image", /linear-gradient\(to left/);
      await expect(grid.locator('[data-date="2026-09-17"] [data-team-event-segment]')).toHaveCount(
        2,
      );
      const stickyLeft = await name.evaluate((cell) => cell.getBoundingClientRect().left);
      const scrollLeft = await grid.locator("..").evaluate((element) => element.scrollLeft);
      await grid.locator("..").evaluate((element) => {
        element.scrollLeft += 100;
      });
      expect(await name.evaluate((cell) => cell.getBoundingClientRect().left)).toBeCloseTo(
        stickyLeft,
        0,
      );
      await grid.locator("..").evaluate((element, scrollLeft) => {
        element.scrollLeft = scrollLeft;
      }, scrollLeft);
      await grid.scrollIntoViewIfNeeded();
      if (reviewing) {
        const gridScreenshot = testInfo.outputPath("grid.png");
        await page.screenshot({ path: gridScreenshot });
        await testInfo.attach("grid", { path: gridScreenshot, contentType: "image/png" });
      }
      await today.hover();
      await expect(page.locator('[role="tooltip"][data-open]')).toContainText("Annual leave");
      await page.keyboard.press("Escape");
      await expect(page.locator('[role="tooltip"][data-open]')).toHaveCount(0);
      await page.mouse.move(0, 0);
      await today.focus();
      await expect(page.locator('[role="tooltip"][data-open]')).toContainText("Annual leave");
      await expect(today).toBeFocused();
      if (reviewing) {
        const detailsScreenshot = testInfo.outputPath("details.png");
        await page.screenshot({ path: detailsScreenshot });
        await testInfo.attach("details", { path: detailsScreenshot, contentType: "image/png" });
      }
      await page.keyboard.press("Tab");
      await expect(half).toBeFocused();
      await expect(page.locator('[role="tooltip"][data-open]')).toContainText("Dentist");
      await page.keyboard.press("Escape");
      await half.click();
      await expect(page.locator('[role="tooltip"][data-open]')).toContainText("Dentist");
    });
  }
}
