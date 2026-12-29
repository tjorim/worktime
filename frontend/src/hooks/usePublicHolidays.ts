import { useMemo } from "react";
import { dayjs, formatHdayDate } from "@/lib/dates/dateTimeUtils";
import { useHolidayCountry } from "./useHolidayCountry";
import { useOpenHolidays } from "./useOpenHolidays";

import type { PublicHoliday } from "@/api-types";
import type { PublicHolidayInfo } from "@/types/publicHolidays";
import * as m from "@/paraglide/messages.js";

/** Regional holidays (`global: false` or limited to counties) only apply to part of a country. */
export const isNationwideHoliday = (holiday: PublicHoliday) =>
  holiday.global !== false && !holiday.counties?.length;

const toHolidayMap = (holidays: PublicHoliday[]) => {
  const map = new Map<string, PublicHolidayInfo>();

  holidays.forEach((holiday) => {
    if (!isNationwideHoliday(holiday)) return;
    map.set(formatHdayDate(dayjs(holiday.date)), {
      name: holiday.name,
      localName: holiday.localName,
    });
  });

  return map;
};

/** Nationwide public holidays of the office country. There is no region setting, so regional ones never count. */
export function usePublicHolidays(year: number, enabled: boolean = true) {
  const { country } = useHolidayCountry();
  const isValidYear = Number.isInteger(year) && year >= 1000 && year <= 9999;
  const isEnabled = enabled && isValidYear;
  const params = useMemo(
    () => ({
      country,
      year: String(year),
    }),
    [year, country],
  );

  const { holidays, loading, error } = useOpenHolidays<PublicHoliday>({
    endpoint: "public",
    params,
    enabled: isEnabled,
    responseErrorPrefix: m.holidays_fetch_failed(),
    timeoutError: m.holidays_timeout(),
    networkError: m.holidays_network(),
    unknownError: m.holidays_fetch_failed(),
  });

  const publicHolidayMap = useMemo(
    () => (isEnabled ? toHolidayMap(holidays) : new Map<string, PublicHolidayInfo>()),
    [holidays, isEnabled],
  );

  return { publicHolidayMap, loading, error };
}
