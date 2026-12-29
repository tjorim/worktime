import { describe, it, expect, beforeEach, afterEach, vi } from "vitest";
import { render, screen, fireEvent } from "@testing-library/react";
import "@testing-library/jest-dom";
import { TimeTrackingView } from "@/features/time-tracking/TimeTrackingView";
import type { StoredTimeTrackingTask } from "@/lib/time-tracking/types";
import { dayjs } from "@/lib/dates/dateTimeUtils";
import { TestProviders } from "@tests/utils/testProviders";

const TEST_LABELS = [
  { id: "Development", name: "Development", color: "#198754" },
  { id: "Support", name: "Support", color: "#c82333" },
];

let mockTasks: StoredTimeTrackingTask[] = [];

vi.mock("@/hooks/useTimeTrackingStorage", () => ({
  useTimeTrackingStorage: vi.fn(() => ({
    tasks: mockTasks,
    templates: [],
    labels: TEST_LABELS,
    addTask: vi.fn().mockResolvedValue(true),
    updateTaskTimes: vi.fn(),
    removeTask: vi.fn(),
    addTemplate: vi.fn(),
    updateTemplate: vi.fn(),
    deleteTemplate: vi.fn(),
    updateTemplates: vi.fn(),
    updateLabels: vi.fn(),
  })),
}));

// Its link needs a router; the note has its own test.
vi.mock("@/components/HolidayCountryNote", () => ({
  HolidayCountryNote: () => <p>Holiday country note</p>,
}));

function renderWithSettings() {
  return render(
    <TestProviders>
      <TimeTrackingView />
    </TestProviders>,
  );
}

describe("TimeTrackingView Integration Tests", () => {
  beforeEach(() => {
    localStorage.clear();
    mockTasks = [];
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  describe("Timer Workflow", () => {
    it("shows running task with elapsed time when task is active", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));

      // Set up a running task
      mockTasks = [
        {
          id: "running-task",
          text: "Active Task",
          label: "Development",
          startTime: "2025-01-06T08:30:00Z",
          stopTime: undefined,
        },
      ];

      renderWithSettings();

      expect(screen.getByRole("button", { name: /Stop Timer · 00:30:00/i })).toBeInTheDocument();
      expect(screen.getAllByText(/Active Task/i)).toHaveLength(2);
      // Format expected start time in local timezone (same as component does)
      const expectedStart = dayjs("2025-01-06T08:30:00Z").format("HH:mm");
      expect(
        screen.queryByText(new RegExp(`Started .* ${expectedStart}`, "i")),
      ).not.toBeInTheDocument();
      const startTimeElements = screen.getAllByText(new RegExp(expectedStart));
      expect(startTimeElements.length).toBeGreaterThan(0);
    });

    it("prevents starting a second timer when one is already running", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));

      // Set up a running task
      mockTasks = [
        {
          id: "running-task",
          text: "Already Running",
          label: "Support",
          startTime: "2025-01-06T08:30:00Z",
          stopTime: undefined,
        },
      ];

      renderWithSettings();

      expect(screen.queryByRole("button", { name: /Start Now/i })).not.toBeInTheDocument();
      expect(screen.getByRole("button", { name: /Stop Timer · 00:30:00/i })).toBeEnabled();
    });

    it("shows completed tasks in daily log with duration", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T14:00:00Z"));

      // Set up completed tasks
      mockTasks = [
        {
          id: "task-1",
          text: "Morning work",
          label: "Development",
          startTime: "2025-01-06T09:00:00Z",
          stopTime: "2025-01-06T11:00:00Z", // 2 hours
        },
        {
          id: "task-2",
          text: "Afternoon support",
          label: "Support",
          startTime: "2025-01-06T13:00:00Z",
          stopTime: "2025-01-06T14:00:00Z", // 1 hour
        },
      ];

      renderWithSettings();

      // Verify both tasks are shown (tasks appear twice: in timeline and task list)
      expect(screen.getAllByText(/Morning work/i).length).toBeGreaterThan(0);
      expect(screen.getAllByText(/Afternoon support/i).length).toBeGreaterThan(0);

      // Verify total hours (3h displayed in progress bar)
      expect(screen.getByText(/3h/i)).toBeInTheDocument();
    });
  });

  describe("Weekly Summary Updates", () => {
    it("displays correct weekly totals for multiple tasks across the week", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-10T18:00:00Z")); // Friday, after all tasks

      // Set up tasks across the week
      mockTasks = [
        {
          id: "mon-dev",
          text: "Monday Dev",
          label: "Development",
          startTime: "2025-01-06T09:00:00Z",
          stopTime: "2025-01-06T11:00:00Z", // 2 hours
        },
        {
          id: "tue-dev",
          text: "Tuesday Dev",
          label: "Development",
          startTime: "2025-01-07T09:00:00Z",
          stopTime: "2025-01-07T13:00:00Z", // 4 hours
        },
        {
          id: "wed-support",
          text: "Wednesday Support",
          label: "Support",
          startTime: "2025-01-08T10:00:00Z",
          stopTime: "2025-01-08T13:00:00Z", // 3 hours
        },
      ];

      // Set view to weekly
      localStorage.setItem(
        "worktime_user_state",
        JSON.stringify({
          version: 2,
          hasCompletedOnboarding: true,
          myTeam: null,
          scheduleType: "9-5",
          settings: {
            timeFormat: "24h",
            theme: "auto",
            vacationAllowance: { yearlyAmounts: {}, unit: "days", hoursPerDay: 8 },
            enableTimeOff: false,
            enableTimeTracking: true,
          },
          lastUsed: {
            activeTab: "timetracking",
            scheduleView: "today",
            otherSchedule: null,
            timeOffView: "table",
            timeTrackingView: "weekly",
            otherTeam: null,
          },
        }),
      );

      renderWithSettings();

      // Category totals are always visible, once each.
      expect(screen.getByText(/^6h$/i)).toBeInTheDocument(); // Development total
      expect(screen.getAllByText(/^3h$/i).length).toBeGreaterThan(0); // Support total

      // The per-day table and its totals row open on demand.
      fireEvent.click(screen.getByRole("button", { name: "Detailed Breakdown" }));
      const totals = Array.from(document.querySelectorAll("tfoot tr > *"), (cell) =>
        cell.textContent?.trim(),
      );
      expect(totals).toEqual(expect.arrayContaining(["6.00", "3.00", "9.00"]));
      expect(screen.getByText(/Monday/i)).toBeInTheDocument();
      expect(screen.getByText(/Tuesday/i)).toBeInTheDocument();
      expect(screen.getByText(/Wednesday/i)).toBeInTheDocument();
    });

    it("shows empty state when no tasks exist for the week", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));

      // No tasks
      mockTasks = [];

      // Set view to weekly
      localStorage.setItem(
        "worktime_user_state",
        JSON.stringify({
          version: 2,
          hasCompletedOnboarding: true,
          myTeam: null,
          scheduleType: "9-5",
          settings: {
            timeFormat: "24h",
            theme: "auto",
            vacationAllowance: { yearlyAmounts: {}, unit: "days", hoursPerDay: 8 },
            enableTimeOff: false,
            enableTimeTracking: true,
          },
          lastUsed: {
            activeTab: "timetracking",
            scheduleView: "today",
            otherSchedule: null,
            timeOffView: "table",
            timeTrackingView: "weekly",
            otherTeam: null,
          },
        }),
      );

      renderWithSettings();

      // Verify empty state (new message)
      expect(screen.getByText(/No Time Tracking Data Yet/i)).toBeInTheDocument();
    });
  });

  describe("View Navigation & Persistence", () => {
    it("switches between daily and weekly views", async () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));

      renderWithSettings();

      // Should start in daily view (default)
      expect(screen.getByText(/Daily Time Tracking/i)).toBeInTheDocument();

      // Switch to weekly view
      fireEvent.click(screen.getByRole("button", { name: /Weekly Summary/i }));

      // Verify view changed
      expect(screen.getByText(/Weekly Overview/i)).toBeInTheDocument();

      // Switch back to daily (exact match to avoid the weekly empty state's
      // "Go to Daily Log" CTA button, which also matches /Daily Log/i)
      fireEvent.click(screen.getByRole("button", { name: "Daily Log" }));

      // Verify view changed back
      expect(screen.getByText(/Daily Time Tracking/i)).toBeInTheDocument();
    });

    it("restores last used view mode from localStorage on mount", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));

      // Set localStorage to weekly view
      localStorage.setItem(
        "worktime_user_state",
        JSON.stringify({
          version: 2,
          hasCompletedOnboarding: true,
          myTeam: null,
          scheduleType: "9-5",
          settings: {
            timeFormat: "24h",
            theme: "auto",
            vacationAllowance: { yearlyAmounts: {}, unit: "days", hoursPerDay: 8 },
            enableTimeOff: false,
            enableTimeTracking: true,
          },
          lastUsed: {
            activeTab: "timetracking",
            scheduleView: "today",
            otherSchedule: null,
            timeOffView: "table",
            timeTrackingView: "weekly",
            otherTeam: null,
          },
        }),
      );

      renderWithSettings();

      // Should start in weekly view (from localStorage)
      expect(screen.getByText(/Weekly Overview/i)).toBeInTheDocument();
    });

    it("falls back to the default view for a stale/removed view key in localStorage", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));

      // "config" was a valid timeTrackingView value before the Config tab was removed;
      // stored state from an older app version may still contain it.
      localStorage.setItem(
        "worktime_user_state",
        JSON.stringify({
          version: 2,
          hasCompletedOnboarding: true,
          myTeam: null,
          scheduleType: "9-5",
          settings: {
            timeFormat: "24h",
            theme: "auto",
            vacationAllowance: { yearlyAmounts: {}, unit: "days", hoursPerDay: 8 },
            enableTimeOff: false,
            enableTimeTracking: true,
          },
          lastUsed: {
            activeTab: "timetracking",
            scheduleView: "today",
            otherSchedule: null,
            timeOffView: "table",
            timeTrackingView: "config",
            otherTeam: null,
          },
        }),
      );

      renderWithSettings();

      // Should fall back to the default daily view
      expect(screen.getByText(/Daily Time Tracking/i)).toBeInTheDocument();
    });
  });

  describe("Day Navigation", () => {
    it("updates Daily Log content when header day navigation changes date", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-06T09:00:00Z"));
      mockTasks = [
        {
          id: "today-task",
          text: "Today Task",
          label: "Support",
          startTime: "2025-01-06T09:00:00Z",
          stopTime: "2025-01-06T10:00:00Z",
        },
        {
          id: "yesterday-task",
          text: "Yesterday Task",
          label: "Support",
          startTime: "2025-01-05T09:00:00Z",
          stopTime: "2025-01-05T10:00:00Z",
        },
      ];

      renderWithSettings();

      // Tasks appear twice: in timeline and task list
      expect(screen.getAllByText("Today Task").length).toBeGreaterThan(0);
      expect(screen.queryByText("Yesterday Task")).not.toBeInTheDocument();

      fireEvent.click(screen.getByRole("button", { name: /Go to previous day/i }));

      expect(screen.queryByText("Today Task")).not.toBeInTheDocument();
      // Tasks appear twice: in timeline and task list
      expect(screen.getAllByText("Yesterday Task").length).toBeGreaterThan(0);
    });

    it("updates Weekly Summary content when header week navigation changes week", () => {
      vi.useFakeTimers();
      vi.setSystemTime(new Date("2025-01-13T12:00:00Z"));
      mockTasks = [
        {
          id: "current-week-task",
          text: "Current Week",
          label: "Support",
          startTime: "2025-01-13T09:00:00Z",
          stopTime: "2025-01-13T11:00:00Z",
        },
        {
          id: "previous-week-task",
          text: "Previous Week",
          label: "Development",
          startTime: "2025-01-06T10:00:00Z",
          stopTime: "2025-01-06T12:00:00Z",
        },
      ];

      window.localStorage.setItem(
        "worktime_user_state",
        JSON.stringify({
          version: 2,
          hasCompletedOnboarding: true,
          myTeam: null,
          scheduleType: "9-5",
          settings: {
            timeFormat: "24h",
            theme: "auto",
            vacationAllowance: { yearlyAmounts: {}, unit: "days", hoursPerDay: 8 },
            enableTimeOff: false,
            enableTimeTracking: true,
          },
          lastUsed: {
            activeTab: "timetracking",
            scheduleView: "today",
            otherSchedule: null,
            timeOffView: "table",
            timeTrackingView: "weekly",
            otherTeam: null,
          },
        }),
      );

      renderWithSettings();

      // Verify weekly summary shows Support in the initial week (new format)
      const hoursElements = screen.getAllByText(/^2h$/i);
      expect(hoursElements.length).toBeGreaterThan(0);
      // Week 3 has Support task (appears in multiple places)
      const supportElements = screen.getAllByText(/Support/i);
      expect(supportElements.length).toBeGreaterThan(0);

      fireEvent.click(screen.getByRole("button", { name: /Go to previous week/i }));

      // After navigating to week 2, we should see Development task
      const hoursElements2 = screen.getAllByText(/^2h$/i);
      expect(hoursElements2.length).toBeGreaterThan(0);
      const devElements = screen.getAllByText(/Development/i);
      expect(devElements.length).toBeGreaterThan(0);
    });
  });
});
