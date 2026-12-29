import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { HolidayCountryNote } from "@/components/HolidayCountryNote";

const settings = vi.hoisted(() => ({ officeCountry: null as string | null }));
vi.mock("@/app/providers/SettingsContext", () => ({ useSettings: () => ({ settings }) }));
vi.mock("@tanstack/react-router", () => ({
  Link: ({
    to,
    search,
    children,
    "aria-label": ariaLabel,
  }: {
    to: string;
    search: { section: string };
    children: React.ReactNode;
    "aria-label": string;
  }) => (
    <a href={`${to}?section=${search.section}`} aria-label={ariaLabel}>
      {children}
    </a>
  ),
}));

it.each([
  [null, "Netherlands"],
  ["BE", "Belgium"],
])("names the country of the holidays for office country %s and links to it", (office, name) => {
  settings.officeCountry = office;
  render(<HolidayCountryNote />);
  expect(screen.getByText(new RegExp(`Public holidays: .*${name}`))).toBeInTheDocument();
  expect(screen.getByRole("link", { name: /country for public holidays/ })).toHaveAttribute(
    "href",
    "/settings?section=features",
  );
});
