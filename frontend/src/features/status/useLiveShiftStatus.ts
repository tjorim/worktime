import type { Dayjs } from "dayjs";
import { useMemo } from "react";
import type { ScheduleOption } from "@/lib/schedule/rosters";
import { formatYYWWD } from "@/lib/dates/dateTimeUtils";
import { useDaysOff } from "@/features/status/useDaysOff";
import { useLiveTime } from "@/hooks/useLiveTime";
import type { DayOff } from "@/lib/schedule/dayOff";
import type {
  OffDayProgress,
  ShiftResult,
  UpcomingShiftResult,
} from "@/lib/schedule/shiftCalculations";
import {
  calculateShift,
  getCurrentShiftDay,
  getNextShift,
  getOffDayProgress,
  getShiftCode,
  isCurrentlyWorking,
} from "@/lib/schedule/shiftCalculations";

export interface LiveShiftStatus {
  today: Dayjs;
  shiftDay: Dayjs;
  /** The roster's shift, also when `dayOff` says it is not worked. */
  currentShift: ShiftResult;
  dayOff: DayOff | null;
  /** The next shift that is worked: those on a public holiday or time off are skipped. */
  nextShift: UpcomingShiftResult | null;
  offDayProgress: OffDayProgress | null;
}

// How far ahead to look for a shift that is worked, for someone on long leave.
const MAX_DAYS_AHEAD = 366;

export function useLiveShiftStatus(myTeam: number, scheduleType: ScheduleOption): LiveShiftStatus {
  const today = useLiveTime({ precision: "minute" });

  const dayOffOn = useDaysOff(today, myTeam, scheduleType);

  const shiftDay = useMemo(() => getCurrentShiftDay(today, scheduleType), [today, scheduleType]);

  const currentShift = useMemo((): ShiftResult => {
    const shiftDayShift = calculateShift(shiftDay, myTeam, scheduleType);
    const isInNightShiftExtension =
      shiftDayShift.isWorking && isCurrentlyWorking(shiftDayShift, shiftDay, today, scheduleType);

    if (isInNightShiftExtension) {
      const shiftDayCode =
        shiftDayShift.code === "N"
          ? `${formatYYWWD(shiftDay)}${shiftDayShift.code}`
          : getShiftCode(shiftDay, myTeam, scheduleType);

      return {
        date: shiftDay,
        shift: shiftDayShift,
        code: shiftDayCode,
        teamNumber: myTeam,
      };
    }

    const shift = calculateShift(today, myTeam, scheduleType);
    return {
      date: today,
      shift,
      code: getShiftCode(today, myTeam, scheduleType),
      teamNumber: myTeam,
    };
  }, [myTeam, scheduleType, shiftDay, today]);

  const nextShift = useMemo((): UpcomingShiftResult | null => {
    const lastDay = shiftDay.add(MAX_DAYS_AHEAD, "day");
    let next = getNextShift(shiftDay, myTeam, scheduleType);
    while (next && dayOffOn(next.date)) {
      next = next.date.isBefore(lastDay) ? getNextShift(next.date, myTeam, scheduleType) : null;
    }
    return next;
  }, [dayOffOn, myTeam, scheduleType, shiftDay]);

  const dayOff = useMemo(() => dayOffOn(currentShift.date), [dayOffOn, currentShift.date]);

  const offDayProgress = useMemo((): OffDayProgress | null => {
    return getOffDayProgress(today, myTeam, scheduleType);
  }, [myTeam, scheduleType, today]);

  return useMemo(
    () => ({
      today,
      shiftDay,
      currentShift,
      dayOff,
      nextShift,
      offDayProgress,
    }),
    [today, shiftDay, currentShift, dayOff, nextShift, offDayProgress],
  );
}
