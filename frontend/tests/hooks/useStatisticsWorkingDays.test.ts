import { beforeEach, expect, it, vi } from "vitest";
import { renderHook } from "@testing-library/react";
import type { PublicHoliday } from "@/api-types";
import { useOpenHolidays } from "@/hooks/useOpenHolidays";
import { usePublicHolidays } from "@/hooks/usePublicHolidays";
import { useStatisticsWorkingDays } from "@/hooks/useStatisticsWorkingDays";

const settings = vi.hoisted(() => ({
  homeCountry: null as string | null,
  officeCountry: null as string | null,
}));
vi.mock("@/app/providers/SettingsContext", () => ({
  useSettings: () => ({ myTeam: null, scheduleType: "9-5", settings }),
}));
vi.mock("@/hooks/useOpenHolidays", () => ({ useOpenHolidays: vi.fn() }));

const mockedHolidays = vi.mocked(useOpenHolidays);

/** King's Day in the Netherlands, Labour Day elsewhere, and a regional holiday that never counts. */
const holidaysFor = (country = "", year = ""): PublicHoliday[] => [
  {
    date: country === "NL" ? `${year}-04-27` : `${year}-05-01`,
    name: "Holiday",
    localName: "Holiday",
    countryCode: country,
    global: true,
    counties: null,
    types: ["Public"],
  },
  {
    date: `${year}-01-06`,
    name: "Regional",
    localName: "Regional",
    countryCode: country,
    global: false,
    counties: ["XX-YY"],
    types: ["Public"],
  },
];

beforeEach(() => {
  settings.homeCountry = null;
  settings.officeCountry = null;
  mockedHolidays.mockImplementation(({ params }) => ({
    holidays: holidaysFor(params.country, params.year) as never[],
    loading: false,
    error: null,
  }));
});

it.each([
  { office: null, home: null, day: "04/27" },
  { office: null, home: "BE", day: "04/27" },
  { office: "NL", home: "BE", day: "04/27" },
  { office: "BE", home: "NL", day: "05/01" },
])(
  "counts the calendar's holidays of office country $office with home country $home",
  ({ office, home, day }) => {
    settings.officeCountry = office;
    settings.homeCountry = home;
    const { result } = renderHook(() => useStatisticsWorkingDays(2026));
    const { result: calendar } = renderHook(() => usePublicHolidays(2026));

    expect(result.current.team).toBe(1);
    expect(result.current.holidayStatus).toBe("ready");
    // Adjacent years cover overnight shifts and recent weeks.
    expect([...result.current.holidays.keys()]).toEqual(
      [2025, 2026, 2027].map((year) => `${year}/${day}`),
    );
    expect([...calendar.current.publicHolidayMap.keys()]).toEqual([`2026/${day}`]);
  },
);

it("reports loading and error states so views do not present partial totals as final", () => {
  mockedHolidays.mockReturnValueOnce({ holidays: [], loading: true, error: null });
  expect(renderHook(() => useStatisticsWorkingDays(2026)).result.current.holidayStatus).toBe(
    "loading",
  );
  mockedHolidays.mockReturnValue({ holidays: [], loading: false, error: "boom" });
  expect(renderHook(() => useStatisticsWorkingDays(2026)).result.current.holidayStatus).toBe(
    "error",
  );
});
