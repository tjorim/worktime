import { Link } from "@tanstack/react-router";
import { useHolidayCountry } from "@/hooks/useHolidayCountry";
import * as m from "@/paraglide/messages.js";

/** Says whose public holidays the numbers next to it use, with a link to the office country setting. */
export function HolidayCountryNote() {
  const { countryName } = useHolidayCountry();
  return (
    <p className="m-0 text-sm text-muted-foreground" data-slot="holiday-country-note">
      {m.holiday_country_note({ country: countryName })}{" "}
      <Link
        to="/settings"
        search={{ section: "features" }}
        className="text-inherit underline underline-offset-3"
        aria-label={m.holiday_country_change_aria()}
      >
        {m.holiday_country_change()}
      </Link>
    </p>
  );
}
