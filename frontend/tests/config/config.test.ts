import { describe, expect, it } from "vitest";
import { CONFIG } from "@/config/app";

describe("config", () => {
  describe("CONFIG constants", () => {
    it("numeric constants are positive integers", () => {
      expect(CONFIG.MAX_TRANSFERS_DISPLAY).toBeGreaterThan(0);
      expect(Number.isInteger(CONFIG.MAX_TRANSFERS_DISPLAY)).toBe(true);
    });
  });

  // Note: TEAMS_COUNT, SHIFT_CYCLE_DAYS, REFERENCE_DATE, and REFERENCE_TEAM have been
  // moved to roster-specific configurations in src/lib/schedule/rosters.ts. Each schedule now
  // defines its own reference values, making the system more flexible and self-contained.
});
