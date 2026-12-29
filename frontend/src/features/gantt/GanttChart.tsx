import { dayjs, formatDisplayDate } from "@/lib/dates/dateTimeUtils";
import { ganttDependencyError } from "@/features/gantt/ganttDependencies";
import { NetworkIcon } from "lucide-react";
import "@/features/gantt/gantt.css";
import { useEffect, useMemo, useRef } from "react";
import type { GanttTask, GanttViewMode } from "@/types/gantt";
import { EmptyState } from "@/components/EmptyState";
import { formatLoggedDuration } from "@/features/gantt/ganttLoggedTime";
import { getLocale } from "@/paraglide/runtime.js";
import * as m from "@/paraglide/messages.js";

const EMPTY_ARRAY: string[] = [];
const EMPTY_MAP: Map<string, number> = new Map();

const htmlEscapeMap: Record<string, string> = {
  "&": "&amp;",
  "<": "&lt;",
  ">": "&gt;",
  '"': "&quot;",
  "'": "&#39;",
};

function escapeHtml(value: string): string {
  return value.replace(/[&<>"']/g, (char) => htmlEscapeMap[char] ?? char);
}

function toVendorTask<T extends GanttTask>(task: T): T {
  // Frappe mutates the task and inserts its name as SVG markup.
  return { ...task, name: escapeHtml(task.name) };
}

interface GanttChartProps {
  tasks: GanttTask[];
  viewMode?: GanttViewMode;
  holidays?: string[];
  /** Country whose public holidays are shaded, named in the legend. */
  holidayCountryName?: string;
  timeOffDates?: string[];
  /** Total logged time per task, in minutes. Shown as an extra detail in the hover popup. */
  loggedMinutesByTaskId?: Map<string, number>;
  /** Label id -> color, used to tint each task's bar with its label's color. */
  labelColorById?: Record<string, string>;
  onTaskClick: (taskId: string) => void;
  onDateChange: (taskId: string, start: string, end: string) => void;
  onProgressChange: (taskId: string, progress: number) => void;
  onViewModeChange?: (mode: GanttViewMode) => void;
}

const EMPTY_LABEL_COLOR_MAP: Record<string, string> = {};

function getTaskId(task: unknown): string | null {
  if (typeof task !== "object" || task === null) {
    return null;
  }

  const id = (task as { id?: unknown }).id;
  if (typeof id !== "string") {
    return null;
  }

  const trimmedId = id.trim();
  return trimmedId ? trimmedId : null;
}

export function GanttChart({
  tasks,
  viewMode = "Day",
  holidays = EMPTY_ARRAY,
  holidayCountryName,
  timeOffDates = EMPTY_ARRAY,
  loggedMinutesByTaskId = EMPTY_MAP,
  labelColorById = EMPTY_LABEL_COLOR_MAP,
  onTaskClick,
  onDateChange,
  onProgressChange,
  onViewModeChange,
}: GanttChartProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const ganttRef = useRef<import("frappe-gantt").Gantt | null>(null);
  const coloredTasks = useMemo(
    () =>
      tasks.map((task) => ({
        ...task,
        dependencies: ganttDependencyError(tasks, task.id, task.dependencies)
          ? ""
          : task.dependencies,
        color: task.label ? labelColorById[task.label] : undefined,
      })),
    [tasks, labelColorById],
  );
  type ColoredGanttTask = (typeof coloredTasks)[number];
  const tasksRef = useRef(coloredTasks);
  const prevTasksRef = useRef<ColoredGanttTask[]>([]);
  const viewModeRef = useRef(viewMode);
  const renderedViewModeRef = useRef(viewMode);
  const loggedMinutesByTaskIdRef = useRef(loggedMinutesByTaskId);
  const onTaskClickRef = useRef(onTaskClick);
  const onDateChangeRef = useRef(onDateChange);
  const onProgressChangeRef = useRef(onProgressChange);
  const onViewModeChangeRef = useRef(onViewModeChange);

  useEffect(() => {
    tasksRef.current = coloredTasks;
    viewModeRef.current = viewMode;
    loggedMinutesByTaskIdRef.current = loggedMinutesByTaskId;
    onTaskClickRef.current = onTaskClick;
    onDateChangeRef.current = onDateChange;
    onProgressChangeRef.current = onProgressChange;
    onViewModeChangeRef.current = onViewModeChange;
  });

  const hasAnyTasks = tasks.length > 0;
  const holidaysKey = useMemo(
    () => [holidays, timeOffDates].map((dates) => [...dates].sort().join(",")).join("|"),
    [holidays, timeOffDates],
  );

  // Effect 1 — lifecycle only (init/teardown), deps: [hasAnyTasks, holidaysKey]
  useEffect(() => {
    if (!hasAnyTasks) {
      if (containerRef.current) {
        containerRef.current.innerHTML = "";
      }
      ganttRef.current = null;
      return;
    }

    if (!containerRef.current) {
      return;
    }

    const container = containerRef.current;
    let didCancel = false;

    const initGantt = async () => {
      const { default: Gantt } = await import("frappe-gantt");
      if (didCancel) {
        return;
      }

      const holidaysObj: Record<string, string | string[]> = {
        "url(#diagonalHatch)": "weekend",
      };
      if (holidays.length > 0) {
        holidaysObj["var(--wt-theme-warning-bg)"] = holidays;
      }
      if (timeOffDates.length > 0) {
        holidaysObj["var(--wt-gantt-time-off-bg)"] = timeOffDates;
      }

      const firstUnfinishedStart = tasksRef.current.reduce<string | undefined>(
        (first, task) =>
          task.progress < 100 && (!first || task.start < first) ? task.start : first,
        undefined,
      );
      const initialMode = viewModeRef.current;
      ganttRef.current = new Gantt(container, tasksRef.current.map(toVendorTask), {
        view_mode: initialMode,
        scroll_to: firstUnfinishedStart
          ? dayjs(firstUnfinishedStart).subtract(1, "day").format("YYYY-MM-DD")
          : "today",
        view_mode_select: true,
        today_button: true,
        // Frappe counts an ignored date as one whole column when sizing and dragging bars.
        // On other zoom levels use its day-sized holiday shading for weekends.
        ignore: (date) =>
          (ganttRef.current?.options.view_mode ?? initialMode) === "Day" &&
          (date.getDay() === 0 || date.getDay() === 6),
        holidays: holidaysObj,
        language: getLocale(),
        popup_on: "hover",
        popup: (ctx) => {
          const taskId = getTaskId(ctx.task);
          const task = tasksRef.current.find((candidate) => candidate.id === taskId);
          ctx.set_title(escapeHtml(task?.name ?? ""));
          ctx.set_subtitle(escapeHtml(ctx.task.notes ?? ""));
          const start = ctx.task._start ? formatDisplayDate(ctx.task._start) : "";
          const end = ctx.task._end ? formatDisplayDate(ctx.task._end) : "";
          const dateRange = start && end ? `${start} – ${end}` : start || end;
          const duration =
            ctx.task.actual_duration != null
              ? m.gantt_duration_days({ count: ctx.task.actual_duration })
              : "";
          const progress =
            typeof ctx.task.progress === "number" ? `${Math.floor(ctx.task.progress)}%` : "";
          const loggedMinutes = taskId ? loggedMinutesByTaskIdRef.current.get(taskId) : undefined;
          const logged =
            loggedMinutes != null && loggedMinutes > 0
              ? m.gantt_logged_total({ duration: formatLoggedDuration(loggedMinutes) })
              : "";
          const details = [dateRange, duration, progress, logged].filter(Boolean).join(" · ");

          ctx.set_details(details);
        },
        on_click: (task) => {
          const taskId = getTaskId(task);
          if (!taskId) {
            return;
          }

          onTaskClickRef.current(taskId);
        },
        on_date_change: (task, start, end) => {
          const taskId = getTaskId(task);
          if (!taskId) {
            return;
          }

          onDateChangeRef.current(
            taskId,
            dayjs(start).format("YYYY-MM-DD"),
            dayjs(end).format("YYYY-MM-DD"),
          );
        },
        on_progress_change: (task, progress) => {
          const taskId = getTaskId(task);
          if (!taskId) {
            return;
          }

          onProgressChangeRef.current(taskId, progress);
        },
        on_view_change: (mode) => {
          // Frappe recreates this unlabeled select on each render and refresh.
          container.querySelector(".viewmode-select")?.setAttribute("aria-label", m.gantt_zoom());
          renderedViewModeRef.current = mode.name;
          if (mode.name !== viewModeRef.current) {
            onViewModeChangeRef.current?.(mode.name);
          }
        },
      });
    };

    void initGantt();

    return () => {
      didCancel = true;
      container.innerHTML = "";
      ganttRef.current = null;
    };
  }, [hasAnyTasks, holidaysKey]); // oxlint-disable-line react-hooks/exhaustive-deps -- date arrays are intentionally omitted; holidaysKey is their stable, content-derived key and is sufficient to trigger re-initialization

  useEffect(() => {
    if (ganttRef.current && renderedViewModeRef.current !== viewMode) {
      ganttRef.current.change_view_mode(viewMode);
    }
  }, [viewMode]);

  // Effect 2 — refresh on task changes, deps: [coloredTasks]
  useEffect(() => {
    const prev = prevTasksRef.current;
    prevTasksRef.current = coloredTasks;

    if (!ganttRef.current || coloredTasks.length === 0) {
      return;
    }

    // Full refresh if task count changed (add/remove)
    if (coloredTasks.length !== prev.length) {
      ganttRef.current.refresh(coloredTasks.map(toVendorTask));
      return;
    }

    // Build a lookup of previous tasks by id
    const prevById = new Map(prev.map((t) => [t.id, t]));
    const idsReordered = coloredTasks.some((task, index) => {
      const previousTask = prev[index];
      return !previousTask || previousTask.id !== task.id;
    });

    if (idsReordered) {
      ganttRef.current.refresh(coloredTasks.map(toVendorTask));
      return;
    }

    if (
      coloredTasks.some((task) => {
        const previous = prevById.get(task.id);
        return task.name !== previous?.name || task.dependencies !== previous?.dependencies;
      })
    ) {
      ganttRef.current.refresh(coloredTasks.map(toVendorTask));
      return;
    }

    // Find tasks whose start, end, progress, or bar color changed
    const changed = coloredTasks.filter((task) => {
      const p = prevById.get(task.id);
      return (
        !p ||
        task.start !== p.start ||
        task.end !== p.end ||
        task.progress !== p.progress ||
        task.color !== p.color
      );
    });

    // Single-task mutation — use update_task for a lightweight in-place update
    if (changed.length === 1) {
      const task = changed[0]!;
      ganttRef.current.update_task(task.id, {
        start: task.start,
        end: task.end,
        progress: task.progress,
        color: task.color,
      });
      return;
    }

    if (changed.length > 0) {
      ganttRef.current.refresh(coloredTasks.map(toVendorTask));
    }
  }, [coloredTasks]);

  if (tasks.length === 0) {
    return (
      <EmptyState
        icon={NetworkIcon}
        title={m.gantt_empty_title()}
        description={m.gantt_empty_description()}
      />
    );
  }

  return (
    <div className="flex flex-col gap-2">
      <div
        data-slot="gantt-scroll"
        className="overflow-x-auto overflow-y-hidden rounded-lg border border-border bg-background"
        data-testid="gantt-scroll-container"
      >
        <div ref={containerRef} />
      </div>
      <ul className="m-0 flex list-none flex-wrap gap-x-4 gap-y-1 p-0 text-sm text-muted-foreground">
        <li className="flex items-center gap-2">
          <span
            aria-hidden="true"
            data-slot="gantt-weekend-swatch"
            className="size-4 rounded-sm border border-border"
          />
          {m.event_type_weekend()}
        </li>
        {holidays.length > 0 && (
          <li className="flex items-center gap-2">
            <span
              aria-hidden="true"
              className="size-4 rounded-sm border border-border bg-wt-warning-bg"
            />
            {holidayCountryName
              ? m.label_with_country({
                  label: m.calendar_public_holiday(),
                  country: holidayCountryName,
                })
              : m.calendar_public_holiday()}
          </li>
        )}
        {timeOffDates.length > 0 && (
          <li className="flex items-center gap-2">
            <span
              aria-hidden="true"
              className="size-4 rounded-sm border border-border bg-wt-gantt-time-off-bg"
            />
            {m.calendar_time_off()}
          </li>
        )}
      </ul>
    </div>
  );
}
