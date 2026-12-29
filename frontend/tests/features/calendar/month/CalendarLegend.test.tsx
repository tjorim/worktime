import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { CalendarLegend } from "@/features/calendar/month/CalendarLegend";

const settings = vi.hoisted(() => ({ officeCountry: null as string | null }));
vi.mock("@/app/providers/SettingsContext", () => ({ useSettings: () => ({ settings }) }));

it("names the country of the public holidays", async () => {
  settings.officeCountry = null;
  render(<CalendarLegend />);
  await userEvent.click(screen.getByRole("button", { name: /Legend/ }));
  expect(screen.getByText("Public Holiday (Netherlands)")).toBeInTheDocument();
  expect(screen.getByText("School Holiday")).toBeInTheDocument();
});

it("says school holidays and paydays stay Dutch for an office elsewhere", async () => {
  settings.officeCountry = "BE";
  render(<CalendarLegend />);
  await userEvent.click(screen.getByRole("button", { name: /Legend/ }));
  expect(screen.getByText("Public Holiday (Belgium)")).toBeInTheDocument();
  expect(screen.getByText("School Holiday (Netherlands)")).toBeInTheDocument();
  expect(screen.getByText("Payday (Netherlands)")).toBeInTheDocument();
});
