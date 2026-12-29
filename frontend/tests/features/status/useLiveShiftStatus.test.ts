import { act, renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Dayjs } from "dayjs";
import { useDaysOff } from "@/features/status/useDaysOff";
import { useLiveShiftStatus } from "@/features/status/useLiveShiftStatus";
import { formatYYWWD } from "@/lib/dates/dateTimeUtils";
import {
  calculateShift,
  getCurrentShiftDay,
  getNextShift,
  getShiftCode,
} from "@/lib/schedule/shiftCalculations";

vi.mock("@/features/status/useDaysOff");

/** Off on these dates, whatever the roster says. */
function mockDaysOff(...dates: string[]) {
  const dayOffOn = (date: Dayjs) =>
    dates.includes(date.format("YYYY-MM-DD"))
      ? ({ reason: "public_holiday", name: "Holiday" } as const)
      : null;
  vi.mocked(useDaysOff).mockReturnValue(dayOffOn);
}

describe("useLiveShiftStatus", () => {
  beforeEach(() => {
    mockDaysOff();
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("anchors currentShift to shiftDay during night-shift extension", () => {
    vi.setSystemTime(new Date("2025-07-17T06:22:00"));

    const { result } = renderHook(() => useLiveShiftStatus(4, "5-shift"));

    expect(result.current.shiftDay.format("YYYY-MM-DD")).toBe("2025-07-16");
    expect(result.current.currentShift.date.format("YYYY-MM-DD")).toBe("2025-07-16");
    expect(result.current.currentShift.shift.code).toBe("N");
    expect(result.current.currentShift.code).toBe(`${formatYYWWD(result.current.shiftDay)}N`);
  });

  it("uses calendar date for currentShift when not currently working", () => {
    vi.setSystemTime(new Date("2025-07-17T06:22:00"));

    const { result } = renderHook(() => useLiveShiftStatus(5, "5-shift"));

    expect(result.current.shiftDay.format("YYYY-MM-DD")).toBe("2025-07-16");
    expect(result.current.currentShift.date.format("YYYY-MM-DD")).toBe("2025-07-17");
    expect(result.current.currentShift.code).toBe(getShiftCode(result.current.today, 5, "5-shift"));
  });

  it("anchors nextShift search from shiftDay", () => {
    vi.setSystemTime(new Date("2025-07-17T06:22:00"));

    const { result } = renderHook(() => useLiveShiftStatus(5, "5-shift"));

    const expectedShiftDay = getCurrentShiftDay(result.current.today, "5-shift");
    const expectedNextShift = getNextShift(expectedShiftDay, 5, "5-shift");

    expect(result.current.nextShift?.date.toISOString()).toBe(
      expectedNextShift?.date.toISOString(),
    );
    expect(result.current.nextShift?.shift.code).toBe(expectedNextShift?.shift.code);
  });

  it("updates today on minute boundaries", () => {
    vi.setSystemTime(new Date("2025-07-17T10:00:00"));

    const { result } = renderHook(() => useLiveShiftStatus(1, "9-5"));
    const initialTime = result.current.today;

    act(() => {
      vi.advanceTimersByTime(60_000);
    });

    expect(result.current.today.isAfter(initialTime)).toBe(true);
    expect(result.current.currentShift.shift.code).toBe(
      calculateShift(result.current.today, 1, "9-5").code,
    );
  });

  it("skips days off when looking for the next shift", () => {
    vi.setSystemTime(new Date("2026-04-30T10:00:00"));
    mockDaysOff("2026-05-01", "2026-05-04", "2026-05-05");

    const { result } = renderHook(() => useLiveShiftStatus(1, "9-5"));

    expect(result.current.dayOff).toBeNull();
    expect(result.current.nextShift?.date.format("YYYY-MM-DD")).toBe("2026-05-06");
  });

  it("tells why today is off and keeps the roster's shift", () => {
    vi.setSystemTime(new Date("2026-05-01T10:00:00"));
    mockDaysOff("2026-05-01");

    const { result } = renderHook(() => useLiveShiftStatus(1, "9-5"));

    expect(result.current.dayOff).toEqual({ reason: "public_holiday", name: "Holiday" });
    expect(result.current.currentShift.shift.code).toBe("D");
  });

  it("takes the day a running night shift started on", () => {
    vi.setSystemTime(new Date("2025-07-17T06:22:00"));
    mockDaysOff("2025-07-16");

    const { result } = renderHook(() => useLiveShiftStatus(4, "5-shift"));

    expect(result.current.dayOff).not.toBeNull();
  });

  it("finds no next shift when every day ahead is off", () => {
    vi.setSystemTime(new Date("2026-05-01T10:00:00"));
    vi.mocked(useDaysOff).mockReturnValue(() => ({ reason: "time_off", entryType: "other" }));

    const { result } = renderHook(() => useLiveShiftStatus(1, "9-5"));

    expect(result.current.nextShift).toBeNull();
  });
});
