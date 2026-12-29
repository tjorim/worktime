import { beforeEach, expect, it, vi } from "vitest";
import { renderHook } from "@testing-library/react";
import type { PublicHoliday } from "@/api-types";
import { useOpenHolidays } from "@/hooks/useOpenHolidays";
import { usePublicHolidays } from "@/hooks/usePublicHolidays";
import { useStatisticsWorkingDays } from "@/hooks/useStatisticsWorkingDays";

const settings = vi.hoisted(() => ({ homeCountry: null as string | null }));
vi.mock("@/app/providers/SettingsContext", () => ({
  useSettings: () => ({ myTeam: null, scheduleType: "9-5", settings }),
}));
vi.mock("@/hooks/useOpenHolidays", () => ({ useOpenHolidays: vi.fn() }));

const mockedHolidays = vi.mocked(useOpenHolidays);

/** King's Day in the Netherlands, Labour Day elsewhere. */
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
];

beforeEach(() => {
  settings.homeCountry = null;
  mockedHolidays.mockImplementation(({ params }) => ({
    holidays: holidaysFor(params.country, params.year) as never[],
    loading: false,
    error: null,
  }));
});

it.each([null, "NL", "BE", "DE"])(
  "counts the calendar's Dutch holidays with home country %s, including adjacent years",
  (homeCountry) => {
    settings.homeCountry = homeCountry;
    const { result } = renderHook(() => useStatisticsWorkingDays(2026));
    const { result: calendar } = renderHook(() => usePublicHolidays(2026));

    expect(result.current.team).toBe(1);
    expect(result.current.holidayStatus).toBe("ready");
    expect([...result.current.holidays.keys()]).toEqual(["2025/04/27", "2026/04/27", "2027/04/27"]);
    expect([...calendar.current.publicHolidayMap.keys()]).toEqual(["2026/04/27"]);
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
