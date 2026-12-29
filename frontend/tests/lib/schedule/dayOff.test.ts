import { describe, expect, it } from "vitest";
import { dayjs } from "@/lib/dates/dateTimeUtils";
import { getDayOff } from "@/lib/schedule/dayOff";
import type { TimeOffEntry } from "@/lib/time-off/types";

const labourDay = { name: "Labour Day", localName: "Dag van de arbeid" };
const nineToFive = {
  team: 1,
  schedule: "9-5" as const,
  holidays: new Map([["2026/05/01", labourDay]]),
};

const entry = (
  entryType: TimeOffEntry["entryType"] = "vacation",
  entryFlag: TimeOffEntry["entryFlag"] = "full_day",
): TimeOffEntry => ({
  id: `${entryType}-${entryFlag}`,
  entryKind: "date",
  date: "2026-04-29",
  entryType,
  entryFlag,
  note: null,
});

const onLeaveDay = (...entries: TimeOffEntry[]) =>
  getDayOff(dayjs("2026-04-29"), nineToFive, entries);

describe("getDayOff", () => {
  it("names a public holiday, and nothing on a working day", () => {
    expect(getDayOff(dayjs("2026-05-01"), nineToFive, [])).toEqual({
      reason: "public_holiday",
      name: "Dag van de arbeid",
    });
    expect(getDayOff(dayjs("2026-04-27"), nineToFive, [])).toBeNull();
  });

  it("gives a night shift the holiday it runs into", () => {
    const fiveShift = {
      team: 1,
      schedule: "5-shift" as const,
      holidays: new Map([["2025/07/21", labourDay]]),
    };
    expect(getDayOff(dayjs("2025-07-20"), fiveShift, [])).not.toBeNull();
    expect(getDayOff(dayjs("2025-07-21"), fiveShift, [])).toBeNull();
  });

  it("has no reason for a day the roster is off, or without a team", () => {
    const saturday = { ...nineToFive, holidays: new Map([["2026/05/02", labourDay]]) };
    expect(getDayOff(dayjs("2026-05-02"), saturday, [])).toBeNull();
    expect(getDayOff(dayjs("2026-05-01"), { ...nineToFive, team: null }, [])).toBeNull();
  });

  it("counts leave only when it takes the whole day", () => {
    expect(onLeaveDay(entry())).toEqual({ reason: "time_off", entryType: "vacation" });
    expect(onLeaveDay(entry("ill", "half_am"), entry("vacation", "half_pm"))).toEqual({
      reason: "time_off",
      entryType: "ill",
    });
    expect(onLeaveDay(entry("vacation", "half_am"))).toBeNull();
    expect(onLeaveDay(entry("business"))).toBeNull();
    expect(onLeaveDay(entry("in"))).toBeNull();
    expect(onLeaveDay(entry("vacation", "onsite"))).toBeNull();
  });
});
