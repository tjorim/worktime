import type { Dayjs } from "dayjs";
import { useCallback, useMemo } from "react";
import { useLiveQuery } from "@tanstack/react-db";
import { useSettings } from "@/app/providers/SettingsContext";
import { usePublicHolidays } from "@/hooks/usePublicHolidays";
import { timeOffCollection } from "@/lib/db/collections";
import { type DayOff, getDayOff } from "@/lib/schedule/dayOff";
import type { ScheduleOption } from "@/lib/schedule/rosters";
import type { TimeOffEntry } from "@/lib/time-off/types";

/**
 * Tells why a day around `today` is not worked, from the public holidays and the user's own time off.
 * While the holidays are loading or cannot be read, the roster counts.
 */
export function useDaysOff(
  today: Dayjs,
  team: number | null,
  schedule: ScheduleOption | null,
): (date: Dayjs) => DayOff | null {
  const { settings } = useSettings();
  const { data } = useLiveQuery(timeOffCollection);
  // The first shift after a long leave, or a night shift on 31 December, can be next year's.
  const { publicHolidayMap: thisYear } = usePublicHolidays(today.year());
  const { publicHolidayMap: nextYear } = usePublicHolidays(today.year() + 1);

  const holidays = useMemo(() => new Map([...thisYear, ...nextYear]), [thisYear, nextYear]);
  const entries = useMemo(
    () => (settings.enableTimeOff ? ((data ?? []) as TimeOffEntry[]) : []),
    [data, settings.enableTimeOff],
  );

  return useCallback(
    (date) => getDayOff(date, { team, schedule, holidays }, entries),
    [team, schedule, holidays, entries],
  );
}
