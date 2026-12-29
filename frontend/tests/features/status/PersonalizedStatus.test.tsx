import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PersonalizedStatusContent } from "@/features/status/PersonalizedStatus";
import { useLiveShiftStatus } from "@/features/status/useLiveShiftStatus";
import { useTodayActualStart } from "@/features/status/useTodayActualStart";
import { useFlexStartOverride } from "@/features/status/useFlexStartOverride";
import { dayjs } from "@/lib/dates/dateTimeUtils";
import type { DayOff } from "@/lib/schedule/dayOff";

vi.mock("@/app/providers/SettingsContext", () => ({
  useSettings: () => ({
    settings: { timeFormat: "24h", enableTimeTracking: false, officeCountry: "BE" },
  }),
}));
vi.mock("@/features/status/useLiveShiftStatus");
vi.mock("@/features/status/useTodayActualStart");
vi.mock("@/features/status/useFlexStartOverride");
vi.mock("@/features/status/FlexStartEditor", () => ({
  FlexStartEditor: () => <button type="button">Set start time</button>,
}));

const shift = {
  code: "M" as const,
  displayCode: "M",
  name: "Morning",
  emoji: "🌅",
  start: 7,
  end: 15,
  isWorking: true,
  className: "shift-morning",
};

function show(now: string, start = 7, end: number | null = 15, flex = false) {
  vi.setSystemTime(dayjs(now).toDate());
  vi.mocked(useLiveShiftStatus).mockReturnValue({
    today: dayjs(now),
    shiftDay: dayjs("2026-10-29"),
    currentShift: {
      date: dayjs("2026-10-29"),
      code: "M" as const,
      teamNumber: 1,
      shift: {
        ...shift,
        start,
        end,
        ...(flex ? { flexStartEarliest: 7, flexStartLatest: 9, presenceHours: 8.5 } : {}),
      },
    },
    dayOff: null,
    nextShift: null,
    offDayProgress: null,
  });
  return render(<PersonalizedStatusContent myTeam={1} scheduleType="5-shift" />);
}

describe("personalised shift completion", () => {
  beforeEach(() => {
    vi.useFakeTimers();
    vi.mocked(useTodayActualStart).mockReturnValue(null);
    vi.mocked(useFlexStartOverride).mockReturnValue({
      startTime: null,
      setStartTime: vi.fn(),
      clear: vi.fn(),
    });
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
  });

  it.each([
    ["day before start", "2026-10-29T06:59", 7, 15, false, false],
    ["day during", "2026-10-29T12:00", 7, 15, true, false],
    ["day at end", "2026-10-29T15:00", 7, 15, false, true],
    ["day after end", "2026-10-29T22:17", 7, 15, false, true],
    ["night before start", "2026-10-29T22:59", 23, 7, false, false],
    ["night before midnight", "2026-10-29T23:30", 23, 7, true, false],
    ["night after midnight", "2026-10-30T03:00", 23, 7, true, false],
    ["night at end", "2026-10-30T07:00", 23, 7, false, true],
    ["night after end", "2026-10-30T08:00", 23, 7, false, true],
  ])("handles %s", (_name, now, start, end, progress, ended) => {
    show(now, start, end);
    expect(screen.queryByRole("progressbar") !== null).toBe(progress);
    expect(screen.queryByText(`Shift ended at ${String(end).padStart(2, "0")}:00`) !== null).toBe(
      ended,
    );
    expect(screen.queryByText(/Starts in/) !== null).toBe(!progress && !ended);
    expect(screen.queryByText(/Ends in/) !== null).toBe(progress);
    if (progress) {
      const elapsed = dayjs(now).diff(dayjs("2026-10-29").hour(start), "hour");
      expect(screen.getByRole("progressbar")).toHaveAccessibleName(
        `Shift progress: ${elapsed} of 8 hours`,
      );
    }
  });

  it.each([
    ["day", "2026-10-29T14:59:59", 7, 15, "15:00"],
    ["night", "2026-10-30T06:59:59", 23, 7, "07:00"],
  ])(
    "switches at the %s shift end before the minute clock updates",
    (_name, now, start, end, time) => {
      show(now, start, end);
      expect(screen.getByText(/Ends in/)).toBeInTheDocument();
      expect(screen.getByRole("progressbar")).toBeInTheDocument();
      act(() => vi.advanceTimersByTime(1000));
      expect(screen.queryByText(/Ends in/)).not.toBeInTheDocument();
      expect(screen.queryByRole("progressbar")).not.toBeInTheDocument();
      expect(screen.getByText(`Shift ended at ${time}`)).toBeInTheDocument();
    },
  );

  it("does not treat a missing end time as a completed shift", () => {
    show("2026-10-29T12:00", 7, null);
    expect(screen.queryByText(/Shift ended at/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Ends in/)).not.toBeInTheDocument();
    expect(screen.queryByRole("progressbar")).not.toBeInTheDocument();
  });

  it.each(["actual", "manual"])("uses the %s flex start to determine completion", (source) => {
    const startTime = dayjs("2026-10-29T07:00");
    if (source === "actual") vi.mocked(useTodayActualStart).mockReturnValue(startTime);
    else
      vi.mocked(useFlexStartOverride).mockReturnValue({
        startTime,
        setStartTime: vi.fn(),
        clear: vi.fn(),
      });
    const view = show("2026-10-29T15:29", 9, 17.5, true);
    expect(screen.getByRole("progressbar")).toHaveAccessibleName(
      "Shift progress: 8.5 of 8.5 hours",
    );
    view.unmount();
    show("2026-10-29T15:30", 9, 17.5, true);
    expect(screen.queryByRole("progressbar")).not.toBeInTheDocument();
    expect(screen.getByText("Shift ended at 15:30")).toBeInTheDocument();
  });
});

describe("days off", () => {
  const holiday = { reason: "public_holiday", name: "Dag van de arbeid" } as const;
  const dayShift = {
    ...shift,
    code: "D" as const,
    name: "Day",
    start: 9,
    end: 17,
    flexStartEarliest: 7,
    flexStartLatest: 9,
    presenceHours: 8.5,
  };

  function showDayOff(dayOff: DayOff | null, { compact = false } = {}) {
    vi.setSystemTime(dayjs("2026-05-01T10:00").toDate());
    vi.mocked(useLiveShiftStatus).mockReturnValue({
      today: dayjs("2026-05-01T10:00"),
      shiftDay: dayjs("2026-05-01"),
      currentShift: {
        date: dayjs("2026-05-01"),
        code: "2618.5D",
        teamNumber: 1,
        shift: dayShift,
      },
      dayOff,
      nextShift: { date: dayjs("2026-05-04"), code: "2619.1D", shift: dayShift },
      offDayProgress: null,
    });
    return render(<PersonalizedStatusContent myTeam={1} scheduleType="9-5" compact={compact} />);
  }

  beforeEach(() => {
    vi.useFakeTimers();
    vi.mocked(useTodayActualStart).mockReturnValue(null);
    vi.mocked(useFlexStartOverride).mockReturnValue({
      startTime: null,
      setStartTime: vi.fn(),
      clear: vi.fn(),
    });
  });

  afterEach(() => {
    cleanup();
    vi.useRealTimers();
  });

  it("names the public holiday and its country instead of the shift's hours", () => {
    showDayOff(holiday);
    expect(screen.getByText("Public Holiday")).toBeInTheDocument();
    expect(screen.getByText("Dag van de arbeid (Belgium)")).toBeInTheDocument();
    expect(screen.queryByText(/You can leave between/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Flexible start/)).not.toBeInTheDocument();
    // The next shift says when work starts again, also for a schedule with one team.
    expect(screen.getByText("Up Next")).toBeInTheDocument();
    expect(screen.getByText(/Starts in/)).toBeInTheDocument();
  });

  it("does the same in the compact strip", () => {
    showDayOff(holiday, { compact: true });
    expect(screen.getByText("Public Holiday")).toBeInTheDocument();
    expect(screen.getByText("Dag van de arbeid (Belgium)")).toBeInTheDocument();
    expect(screen.getByText(/Next in/)).toBeInTheDocument();
    expect(screen.queryByText(/09:00/)).not.toBeInTheDocument();
  });

  it.each([
    ["vacation", "Vacation"],
    ["ill", "Sick leave"],
    ["other", "Time Off"],
  ] as const)("names %s as time off", (entryType, label) => {
    showDayOff({ reason: "time_off", entryType });
    expect(screen.getByText(label)).toBeInTheDocument();
    expect(screen.queryByText(/You can leave between/)).not.toBeInTheDocument();
  });

  it("keeps the hours of someone who started anyway, and still names the holiday", () => {
    vi.mocked(useTodayActualStart).mockReturnValue(dayjs("2026-05-01T08:00"));
    showDayOff(holiday);
    expect(screen.getByText("Day")).toBeInTheDocument();
    expect(screen.getByText(/leave at 16:30/)).toBeInTheDocument();
    expect(screen.getByText("Dag van de arbeid (Belgium)")).toBeInTheDocument();
  });

  it("stays a day off until a task planned for later today starts", () => {
    vi.mocked(useTodayActualStart).mockReturnValue(dayjs("2026-05-01T14:00"));
    showDayOff(holiday);
    expect(screen.getByText("Public Holiday")).toBeInTheDocument();
    expect(screen.queryByText(/leave at/)).not.toBeInTheDocument();
  });

  it("lets someone without time tracking say that they started", () => {
    showDayOff(holiday);
    expect(screen.getByRole("button", { name: "Set start time" })).toBeInTheDocument();
    cleanup();
    vi.mocked(useFlexStartOverride).mockReturnValue({
      startTime: dayjs("2026-05-01T08:00"),
      setStartTime: vi.fn(),
      clear: vi.fn(),
    });
    showDayOff(holiday);
    expect(screen.getByText(/leave at 16:30/)).toBeInTheDocument();
  });

  it("shows a working day as before", () => {
    showDayOff(null);
    expect(screen.getByText(/You can leave between/)).toBeInTheDocument();
    expect(screen.queryByText("Up Next")).not.toBeInTheDocument();
  });
});
