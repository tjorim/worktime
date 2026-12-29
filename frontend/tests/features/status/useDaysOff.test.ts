import { act, renderHook } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { useDaysOff } from "@/features/status/useDaysOff";
import { dayjs } from "@/lib/dates/dateTimeUtils";
import { timeOffCollection } from "@/lib/db/collections";
import type { PublicHolidayInfo } from "@/types/publicHolidays";

const settings = vi.hoisted(() => ({ settings: { enableTimeOff: true } }));
vi.mock("@/app/providers/SettingsContext", () => ({ useSettings: () => settings }));
const holidays = vi.hoisted(() => new Map<number, Map<string, PublicHolidayInfo>>());
vi.mock("@/hooks/usePublicHolidays", () => ({
  usePublicHolidays: (year: number) => ({
    publicHolidayMap: holidays.get(year) ?? new Map(),
    loading: false,
    error: null,
  }),
}));

const today = dayjs("2026-12-30T10:00");
const reasonOn = (date: string) => {
  const { result } = renderHook(() => useDaysOff(today, 1, "9-5"));
  return result.current(dayjs(date));
};

describe("useDaysOff", () => {
  beforeEach(() => {
    settings.settings.enableTimeOff = true;
    holidays.clear();
  });

  it("knows the holidays of this year and the next", () => {
    holidays.set(2026, new Map([["2026/12/31", { name: "Eve", localName: "Oudejaarsdag" }]]));
    holidays.set(2027, new Map([["2027/01/01", { name: "New Year", localName: "Nieuwjaar" }]]));

    expect(reasonOn("2026-12-31")).toEqual({ reason: "public_holiday", name: "Oudejaarsdag" });
    expect(reasonOn("2027-01-01")).toEqual({ reason: "public_holiday", name: "Nieuwjaar" });
  });

  it("counts the roster while there are no holidays to read", () => {
    expect(reasonOn("2027-01-01")).toBeNull();
  });

  it("reads the user's time off, unless that feature is off", () => {
    act(() => {
      timeOffCollection.insert({
        id: "leave",
        entryKind: "date",
        entryType: "vacation",
        entryFlag: "full_day",
        note: null,
        date: "2026-12-30",
      });
    });

    expect(reasonOn("2026-12-30")).toEqual({ reason: "time_off", entryType: "vacation" });
    settings.settings.enableTimeOff = false;
    expect(reasonOn("2026-12-30")).toBeNull();
  });
});
