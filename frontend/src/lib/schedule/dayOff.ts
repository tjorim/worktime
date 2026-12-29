import type { Dayjs } from "dayjs";
import type { TimeOffEntry, TimeOffEntryType } from "@/lib/time-off/types";
import { formatHdayDate } from "@/lib/dates/dateTimeUtils";
import { calculateShift } from "@/lib/schedule/shiftCalculations";
import {
  isLeaveEntry,
  timeOffHalves,
  type WorkingDayOptions,
} from "@/lib/schedule/statisticsWorkingDays";
import { isPublicHolidayForShift } from "@/lib/schedule/workingDayUtils";

/** Why the user does not work the shift their roster gives them. */
export type DayOff =
  | { reason: "public_holiday"; name: string }
  | { reason: "time_off"; entryType: TimeOffEntryType };

/**
 * Why the shift starting on `date` is not worked, or `null` when it is worked or the roster is off.
 * Only leave for the whole day counts, not half a day, a business trip or a course.
 * The backend's `_DaysOff` and Android's `DaysOff` follow the same rule (#2280).
 */
export function getDayOff(
  date: Dayjs,
  { team, schedule, holidays }: WorkingDayOptions,
  entries: TimeOffEntry[],
): DayOff | null {
  if (team == null) return null;
  const shift = calculateShift(date, team, schedule);
  if (!shift.isWorking) return null;

  const [morning, afternoon] = timeOffHalves(date, entries.filter(isLeaveEntry));
  if (morning && afternoon) return { reason: "time_off", entryType: morning.entryType };

  if (!isPublicHolidayForShift(date, team, schedule, holidays)) return null;
  const holiday = holidays.get(formatHdayDate(shift.code === "N" ? date.add(1, "day") : date));
  return holiday ? { reason: "public_holiday", name: holiday.localName } : null;
}
