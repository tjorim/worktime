import { describe, expect, it } from "vitest";
import { SCHEDULE_OPTIONS } from "@/lib/schedule/rosters";

describe("Schedule pattern validation", () => {
  it("should pass validation for all existing schedules", () => {
    // This test verifies the validation function works with current configs
    // The validation runs at module load, so if we got here, it passed
    expect(SCHEDULE_OPTIONS.length).toBeGreaterThan(0);
    expect(SCHEDULE_OPTIONS).toHaveLength(4);
  });

  it("should have valid shift config for each schedule", () => {
    SCHEDULE_OPTIONS.forEach((schedule) => {
      const config = schedule.shiftConfig;
      expect(config.teamCount).toBeGreaterThan(0);
      expect(config.cycleLengthDays).toBeGreaterThan(0);
      expect(config.shiftsPerDay).toBeGreaterThan(0);
      expect(config.referenceDate).toMatch(/^\d{4}-\d{2}-\d{2}$/);
      expect(config.schedulePattern).toBeDefined();
      expect(config.schedulePattern.length).toBe(config.cycleLengthDays);
    });
  });

  it("should define shiftTimes for every shift used in schedulePattern", () => {
    SCHEDULE_OPTIONS.forEach((schedule) => {
      const { schedulePattern, shiftTimes } = schedule.shiftConfig;

      schedulePattern.forEach((shift) => {
        const definition = shiftTimes[shift];
        expect(definition).toBeDefined();
        if (!definition) return;

        expect(definition.name.length).toBeGreaterThan(0);
        expect(definition.displayCode.length).toBeGreaterThan(0);

        if (shift === "O") {
          expect(definition.start).toBeNull();
          expect(definition.end).toBeNull();
        } else {
          expect(typeof definition.start).toBe("number");
          expect(typeof definition.end).toBe("number");
        }
      });
    });
  });

  it("should have valid shift time ranges", () => {
    SCHEDULE_OPTIONS.forEach((schedule) => {
      Object.entries(schedule.shiftConfig.shiftTimes).forEach(([shift, definition]) => {
        if (!definition) return;

        if (shift === "O") {
          expect(definition.start).toBeNull();
          expect(definition.end).toBeNull();
          return;
        }

        const start = definition.start;
        const end = definition.end;
        expect(start).not.toBeNull();
        expect(end).not.toBeNull();
        if (start == null || end == null) return;

        expect(start).toBeGreaterThanOrEqual(0);
        expect(start).toBeLessThanOrEqual(24);
        expect(end).toBeGreaterThanOrEqual(0);
        expect(end).toBeLessThanOrEqual(24);

        if (shift === "N") {
          expect(start).toBeGreaterThan(end);
        } else {
          expect(start).toBeLessThan(end);
        }
      });
    });
  });

  it("should have 9-5 schedule available", () => {
    const schedule = SCHEDULE_OPTIONS.find((s) => s.value === "9-5");
    expect(schedule).toBeDefined();
    expect(schedule?.isAvailable).toBe(true);
    expect(schedule?.shiftConfig.teamCount).toBe(1);
  });

  it("should have 5-shift schedule available", () => {
    const schedule = SCHEDULE_OPTIONS.find((s) => s.value === "5-shift");
    expect(schedule).toBeDefined();
    expect(schedule?.isAvailable).toBe(true);
    expect(schedule?.shiftConfig.teamCount).toBe(5);
  });

  it("should have 2-shift schedule available", () => {
    const schedule = SCHEDULE_OPTIONS.find((s) => s.value === "2-shift");
    expect(schedule).toBeDefined();
    expect(schedule?.isAvailable).toBe(true);
    expect(schedule?.shiftConfig.teamCount).toBe(4);
  });

  it("should have weekend-shift schedule available", () => {
    const schedule = SCHEDULE_OPTIONS.find((s) => s.value === "weekend-shift");
    expect(schedule).toBeDefined();
    expect(schedule?.isAvailable).toBe(true);
  });

  it("should have 5-shift schedule with correct 10-day cycle pattern", () => {
    const schedule = SCHEDULE_OPTIONS.find((s) => s.value === "5-shift");
    expect(schedule?.shiftConfig.cycleLengthDays).toBe(10);
    expect(schedule?.shiftConfig.schedulePattern).toHaveLength(10);

    // Verify the expected pattern: M, M, L, L, N, N, O, O, O, O
    const pattern = schedule?.shiftConfig.schedulePattern;
    expect(pattern).toEqual(["M", "M", "L", "L", "N", "N", "O", "O", "O", "O"]);
  });

  it("should have 9-5 schedule with correct 7-day cycle pattern", () => {
    const schedule = SCHEDULE_OPTIONS.find((s) => s.value === "9-5");
    expect(schedule?.shiftConfig.cycleLengthDays).toBe(7);
    expect(schedule?.shiftConfig.schedulePattern).toHaveLength(7);

    // Verify the expected pattern: D, D, D, D, D, O, O (Mon-Fri work, weekend off)
    const pattern = schedule?.shiftConfig.schedulePattern;
    expect(pattern).toEqual(["D", "D", "D", "D", "D", "O", "O"]);
  });

  it("should have valid reference dates", () => {
    SCHEDULE_OPTIONS.forEach((schedule) => {
      const refDate = schedule.shiftConfig.referenceDate;
      const date = new Date(refDate);
      expect(date.toString()).not.toBe("Invalid Date");
    });
  });
});
