import { render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import * as ongoingSyncContext from "@/app/providers/OngoingSyncContext";
import { SettingsStoredDataSection } from "@/features/settings/data/SettingsStoredDataSection";
import {
  ganttTasksCollection,
  labelsCollection,
  tasksCollection,
  templatesCollection,
  timeOffCollection,
  workLocationsCollection,
} from "@/lib/db/collections";
import type { IsoAlpha2 } from "@/types/countries";
import * as m from "@/paraglide/messages.js";

describe("SettingsStoredDataSection", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("shows zero counts and local storage description when signed out and empty", async () => {
    render(<SettingsStoredDataSection isAuthenticated={false} />);

    expect(screen.getByText(m.settings_stored_data_title())).toBeInTheDocument();
    expect(screen.getByText(m.settings_stored_data_local_description())).toBeInTheDocument();
    expect(
      await screen.findByText(m.settings_stored_data_total({ count: "0" })),
    ).toBeInTheDocument();

    for (const key of ["tasks", "timeOff", "workLocations", "labels", "templates", "ganttTasks"]) {
      const card = screen.getByTestId(`stored-data-stat-${key}`);
      expect(within(card).getByText("0")).toBeInTheDocument();
    }
  });

  it("shows synced description, live record counts, and date spans across all domains", async () => {
    labelsCollection.insert({ id: "l1", name: "Support", color: "#955251" });
    templatesCollection.insert({
      id: "tp1",
      text: "Daily",
      label: "l1",
      start: "09:00",
      stop: "09:15",
    });
    tasksCollection.insert({
      id: "t1",
      text: "First task",
      label: "l1",
      startTime: "2026-02-02T09:00",
      stopTime: "2026-02-02T10:00",
    });
    tasksCollection.insert({
      id: "t2",
      text: "Second task",
      label: "l1",
      startTime: "2026-11-16T09:00",
      stopTime: "2026-11-16T10:00",
    });
    timeOffCollection.insert({
      id: "to1",
      entryKind: "date",
      date: "2026-03-03",
      entryType: "vacation",
      entryFlag: "full_day",
      note: null,
    });
    timeOffCollection.insert({
      id: "to2",
      entryKind: "range",
      start: "2026-08-11",
      end: "2026-08-14",
      entryType: "vacation",
      entryFlag: "full_day",
      note: "Camp",
    });
    workLocationsCollection.insert({
      date: "2026-06-15",
      countryCode: "NL" as IsoAlpha2,
    });
    ganttTasksCollection.insert({
      id: "g1",
      name: "Milestone",
      start: "2026-02-01",
      end: "2026-04-30",
      progress: 50,
    });

    render(<SettingsStoredDataSection isAuthenticated />);

    expect(screen.getByText(m.settings_stored_data_synced_description())).toBeInTheDocument();
    expect(
      await screen.findByText(m.settings_stored_data_total({ count: "8" })),
    ).toBeInTheDocument();

    const tasksCard = screen.getByTestId("stored-data-stat-tasks");
    expect(within(tasksCard).getByText("2")).toBeInTheDocument();
    expect(
      within(tasksCard).getByText(
        m.settings_stored_data_date_range({ start: "2026-02-02", end: "2026-11-16" }),
      ),
    ).toBeInTheDocument();

    const timeOffCard = screen.getByTestId("stored-data-stat-timeOff");
    expect(within(timeOffCard).getByText("2")).toBeInTheDocument();
    expect(
      within(timeOffCard).getByText(
        m.settings_stored_data_date_range({ start: "2026-03-03", end: "2026-08-14" }),
      ),
    ).toBeInTheDocument();

    const wlCard = screen.getByTestId("stored-data-stat-workLocations");
    expect(within(wlCard).getByText("1")).toBeInTheDocument();
    expect(within(wlCard).getByText("2026-06-15")).toBeInTheDocument();

    const ganttCard = screen.getByTestId("stored-data-stat-ganttTasks");
    expect(within(ganttCard).getByText("1")).toBeInTheDocument();
    expect(
      within(ganttCard).getByText(
        m.settings_stored_data_date_range({ start: "2026-02-01", end: "2026-04-30" }),
      ),
    ).toBeInTheDocument();
  });

  it("shows a loading state instead of zeroes during an initial authenticated sync", () => {
    vi.spyOn(ongoingSyncContext, "useOngoingSyncContext").mockReturnValue({
      isSyncing: true,
      lastSyncedAt: null,
      outboxCount: 0,
      quarantineCount: 0,
      hasSyncError: false,
      conflictCount: 0,
      conflictedPayload: null,
      retryAfter: null,
      enqueueChange: vi.fn(),
      triggerPull: vi.fn(),
      resolveOngoingConflicts: vi.fn(),
    });

    render(<SettingsStoredDataSection isAuthenticated />);

    expect(screen.getByText(m.loading())).toBeInTheDocument();
    expect(screen.queryByTestId("stored-data-summary")).not.toBeInTheDocument();
  });

  it("shows a warning alert instead of zeroes when initial authenticated sync fails", () => {
    vi.spyOn(ongoingSyncContext, "useOngoingSyncContext").mockReturnValue({
      isSyncing: false,
      lastSyncedAt: null,
      outboxCount: 0,
      quarantineCount: 0,
      hasSyncError: true,
      conflictCount: 0,
      conflictedPayload: null,
      retryAfter: null,
      enqueueChange: vi.fn(),
      triggerPull: vi.fn(),
      resolveOngoingConflicts: vi.fn(),
    });

    render(<SettingsStoredDataSection isAuthenticated />);

    expect(screen.getByRole("alert")).toHaveTextContent(m.settings_stored_data_load_failed());
    expect(screen.queryByTestId("stored-data-summary")).not.toBeInTheDocument();
  });
});
