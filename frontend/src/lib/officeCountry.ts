import { DEFAULT_COUNTRY } from "@/config/holidayDefaults";
import { type CountryCode, getCountryName } from "@/types/countries";
import * as m from "@/paraglide/messages.js";

/** Explains what the office country does, and whose holidays apply while none is chosen. */
export function getOfficeCountryDescription(officeCountry: CountryCode | null): string {
  return officeCountry
    ? m.office_country_description()
    : m.office_country_description_unset({ country: getCountryName(DEFAULT_COUNTRY) });
}
