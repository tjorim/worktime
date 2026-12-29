import { useMemo } from "react";
import { useSettings } from "@/app/providers/SettingsContext";
import { usePublicHolidays } from "@/hooks/usePublicHolidays";
import { getEffectiveTeam } from "@/lib/schedule/scheduleUtils";

export type HolidayStatus = "loading" | "error" | "ready";

/**
 * Include adjacent years for ISO weeks, recent weeks and overnight holiday shifts.
 * Uses the same Dutch holidays as the calendar, iCal feed and Android, whatever the home country (#2274).
 */
export function useStatisticsWorkingDays(year: number) {
  const { myTeam, scheduleType } = useSettings();
  const previous = usePublicHolidays(year - 1);
  const current = usePublicHolidays(year);
  const next = usePublicHolidays(year + 1);
  const hasError = Boolean(previous.error || current.error || next.error);
  const isLoading = previous.loading || current.loading || next.loading;
  return useMemo(
    () => ({
      team: getEffectiveTeam(myTeam, scheduleType),
      schedule: scheduleType,
      // Only nationwide holidays: no region setting exists, so regional ones
      // would wrongly reduce everybody's target in that country.
      holidays: new Map([
        ...previous.nationwideHolidayMap,
        ...current.nationwideHolidayMap,
        ...next.nationwideHolidayMap,
      ]),
      holidayStatus: (hasError ? "error" : isLoading ? "loading" : "ready") as HolidayStatus,
    }),
    [
      myTeam,
      scheduleType,
      previous.nationwideHolidayMap,
      current.nationwideHolidayMap,
      next.nationwideHolidayMap,
      hasError,
      isLoading,
    ],
  );
}
