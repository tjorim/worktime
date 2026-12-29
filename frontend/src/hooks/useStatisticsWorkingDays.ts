import { useMemo } from "react";
import { useSettings } from "@/app/providers/SettingsContext";
import { usePublicHolidays } from "@/hooks/usePublicHolidays";
import { getEffectiveTeam } from "@/lib/schedule/scheduleUtils";

export type HolidayStatus = "loading" | "error" | "ready";

/** Include adjacent years for ISO weeks, recent weeks and overnight holiday shifts. */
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
      holidays: new Map([
        ...previous.publicHolidayMap,
        ...current.publicHolidayMap,
        ...next.publicHolidayMap,
      ]),
      holidayStatus: (hasError ? "error" : isLoading ? "loading" : "ready") as HolidayStatus,
    }),
    [
      myTeam,
      scheduleType,
      previous.publicHolidayMap,
      current.publicHolidayMap,
      next.publicHolidayMap,
      hasError,
      isLoading,
    ],
  );
}
