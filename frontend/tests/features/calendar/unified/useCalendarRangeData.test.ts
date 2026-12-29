import { act, renderHook, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { tasksCollection, timeOffCollection } from "@/lib/db/collections";
import type { PublicHolidayInfo } from "@/types/publicHolidays";
import { useCalendarRangeData } from "@/features/calendar/unified/useCalendarRangeData";

const settings = vi.hoisted(() => ({
  myTeam: null as number | null,
  scheduleType: "9-5",
  settings: { officeCountry: "BE" },
}));
vi.mock("@/app/providers/SettingsContext", () => ({ useSettings: () => settings }));
// New Year's Day of every year and Labour Day; maps keep their identity like the real hook's.
const holidayMaps = vi.hoisted(() => new Map<number, Map<string, PublicHolidayInfo>>());
vi.mock("@/hooks/usePublicHolidays", () => ({
  usePublicHolidays: (year: number) => {
    if (!holidayMaps.has(year)) {
      holidayMaps.set(
        year,
        new Map([
          [`${year}/01/01`, { name: "New Year's Day", localName: "Nieuwjaar" }],
          [`${year}/05/01`, { name: "Labour Day", localName: "Dag van de arbeid" }],
        ]),
      );
    }
    return { publicHolidayMap: holidayMaps.get(year), loading: false, error: null };
  },
}));

describe("useCalendarRangeData", () => {
  beforeEach(() => {
    settings.myTeam = null;
    settings.scheduleType = "9-5";
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime("2026-05-31T12:00:00Z");
  });

  afterEach(() => {
    // Collections are reset by the global afterEach in tests/setup.ts after the hook
    // unmounts; deleting rows here would update a still-mounted hook outside act().
    vi.useRealTimers();
  });

  it("merges range-filtered shifts, time-off entries, and tasks", async () => {
    act(() => {
      timeOffCollection.insert({
        id: "leave-in-range",
        entryKind: "date",
        entryType: "vacation",
        entryFlag: "full_day",
        note: "Memorial Day",
        date: "2026-05-25",
      });
      timeOffCollection.insert({
        id: "leave-outside-range",
        entryKind: "date",
        entryType: "vacation",
        entryFlag: "full_day",
        note: null,
        date: "2026-05-27",
      });
      tasksCollection.insert({
        id: "task-in-range",
        text: "Review calendar",
        label: "Development",
        startTime: "2026-05-25T09:00",
        stopTime: "2026-05-25T10:00",
      });
      tasksCollection.insert({
        id: "task-outside-range",
        text: "Later task",
        label: "Development",
        startTime: "2026-05-27T09:00",
        stopTime: "2026-05-27T10:00",
      });
    });

    const { result } = renderHook(() =>
      useCalendarRangeData({ start: "2026-05-25", end: "2026-05-26" }),
    );

    await waitFor(() => {
      expect(result.current.map((event) => event.id)).toEqual([
        "shift:1:2026-05-25",
        "shift:1:2026-05-26",
        "time-off:leave-in-range",
        "task-task-in-range",
      ]);
    });
  });

  it("shows a public holiday with its country and mutes the shift on that day", () => {
    const { result } = renderHook(() =>
      useCalendarRangeData({ start: "2026-04-30", end: "2026-05-01" }),
    );

    expect(result.current.map(({ id, title, calendarId }) => [id, title, calendarId])).toEqual([
      ["shift:1:2026-04-30", "Day", "shift-D"],
      ["public-holiday:2026-05-01", "Dag van de arbeid (Belgium)", "public-holiday"],
      ["shift:1:2026-05-01", "Day · Public Holiday", "shift-O"],
    ]);
    expect(result.current[1]).toMatchObject({
      _options: { disableDND: true, disableResize: true },
    });
  });

  it("covers both years of a week across New Year", () => {
    const { result } = renderHook(() =>
      useCalendarRangeData({ start: "2026-12-28", end: "2027-01-03" }),
    );
    expect(result.current.map((event) => event.id)).toContain("public-holiday:2027-01-01");
  });

  it("mutes the night shift into a holiday, also when the view ends the day before", () => {
    settings.scheduleType = "5-shift";
    // Find the team whose night shift starts on New Year's Eve.
    const nightShift = [1, 2, 3, 4, 5]
      .map((team) => {
        settings.myTeam = team;
        const { result } = renderHook(() =>
          useCalendarRangeData({ start: "2026-12-31", end: "2026-12-31" }),
        );
        return result.current[0];
      })
      .find((event) => event?.shiftCode === "N");
    expect(nightShift).toMatchObject({
      title: "Night · Public Holiday",
      calendarId: "shift-O",
    });
  });
});
