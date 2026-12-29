import { useSettings } from "@/app/providers/SettingsContext";
import { DEFAULT_COUNTRY } from "@/config/holidayDefaults";
import { type CountryCode, getCountryName } from "@/types/countries";

/**
 * Whose public holidays apply: those of the office country, or the Dutch ones when it is not set.
 * The backend's `public_holiday_country` and Android's `holidayCountry` follow the same rule (#2277).
 */
export function useHolidayCountry() {
  const { settings } = useSettings();
  const country: CountryCode = settings.officeCountry ?? DEFAULT_COUNTRY;
  return { country, countryName: getCountryName(country) };
}
