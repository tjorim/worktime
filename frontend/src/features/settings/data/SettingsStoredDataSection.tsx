import { useMemo } from "react";
import { useLiveQuery } from "@tanstack/react-db";
import {
  BookmarkIcon,
  CalendarDaysIcon,
  ClockIcon,
  DatabaseIcon,
  GanttChartIcon,
  MapPinIcon,
  TagIcon,
  type LucideIcon,
} from "lucide-react";
import { useOngoingSyncContext } from "@/app/providers/OngoingSyncContext";
import { Icon } from "@/components/Icon";
import { Alert } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { SettingsHint, SettingsLoading, SettingsSection } from "@/features/settings/SettingsParts";
import {
  ganttTasksCollection,
  labelsCollection,
  tasksCollection,
  templatesCollection,
  timeOffCollection,
  workLocationsCollection,
} from "@/lib/db/collections";
import type { TimeOffEntry } from "@/lib/time-off/types";
import type { StoredTimeTrackingTask } from "@/lib/time-tracking/types";
import type { GanttTask } from "@/types/gantt";
import type { WorkLocationEntry } from "@/types/workLocation";
import * as m from "@/paraglide/messages.js";
import { getLocale } from "@/paraglide/runtime.js";

function computeDateRange(dates: Iterable<string>): { start: string; end: string } | null {
  let min: string | null = null;
  let max: string | null = null;
  for (const date of dates) {
    if (!date) continue;
    if (min === null || date < min) min = date;
    if (max === null || date > max) max = date;
  }
  return min !== null && max !== null ? { start: min, end: max } : null;
}

function formatDateRange(range: { start: string; end: string } | null): string | null {
  if (!range) return null;
  return range.start === range.end
    ? range.start
    : m.settings_stored_data_date_range({ start: range.start, end: range.end });
}

interface StoredDataStat {
  key: string;
  icon: LucideIcon;
  label: string;
  count: number;
  range: string | null;
}

interface SettingsStoredDataSectionProps {
  isAuthenticated: boolean;
}

export function SettingsStoredDataSection({ isAuthenticated }: SettingsStoredDataSectionProps) {
  const { isSyncing, lastSyncedAt, hasSyncError } = useOngoingSyncContext();
  const tasksQuery = useLiveQuery(tasksCollection);
  const labelsQuery = useLiveQuery(labelsCollection);
  const templatesQuery = useLiveQuery(templatesCollection);
  const timeOffQuery = useLiveQuery(timeOffCollection);
  const workLocationsQuery = useLiveQuery(workLocationsCollection);
  const ganttTasksQuery = useLiveQuery(ganttTasksCollection);

  const rawTasks = tasksQuery.data;
  const rawLabels = labelsQuery.data;
  const rawTemplates = templatesQuery.data;
  const rawTimeOff = timeOffQuery.data;
  const rawWorkLocations = workLocationsQuery.data;
  const rawGanttTasks = ganttTasksQuery.data;

  const locale = getLocale();
  const numberFormat = useMemo(() => new Intl.NumberFormat(locale), [locale]);

  const stats = useMemo<StoredDataStat[]>(() => {
    const tasks = (rawTasks ?? []) as StoredTimeTrackingTask[];
    const labels = rawLabels ?? [];
    const templates = rawTemplates ?? [];
    const timeOff = (rawTimeOff ?? []) as TimeOffEntry[];
    const workLocations = (rawWorkLocations ?? []) as WorkLocationEntry[];
    const ganttTasks = (rawGanttTasks ?? []) as GanttTask[];

    const taskRange = computeDateRange(
      tasks
        .map((task) => task.startTime?.slice(0, 10))
        .filter((value): value is string => Boolean(value)),
    );

    const timeOffDates: string[] = [];
    for (const entry of timeOff) {
      if (entry.entryKind === "date") {
        timeOffDates.push(entry.date);
      } else if (entry.entryKind === "range") {
        timeOffDates.push(entry.start, entry.end);
      }
    }
    const timeOffRange = computeDateRange(timeOffDates);

    const workLocationRange = computeDateRange(workLocations.map((entry) => entry.date));

    const ganttDates: string[] = [];
    for (const task of ganttTasks) {
      if (task.start) ganttDates.push(task.start);
      if (task.end) ganttDates.push(task.end);
    }
    const ganttRange = computeDateRange(ganttDates);

    return [
      {
        key: "tasks",
        icon: ClockIcon,
        label: m.settings_stored_data_tasks(),
        count: tasks.length,
        range: formatDateRange(taskRange),
      },
      {
        key: "timeOff",
        icon: CalendarDaysIcon,
        label: m.settings_stored_data_time_off(),
        count: timeOff.length,
        range: formatDateRange(timeOffRange),
      },
      {
        key: "workLocations",
        icon: MapPinIcon,
        label: m.settings_stored_data_work_locations(),
        count: workLocations.length,
        range: formatDateRange(workLocationRange),
      },
      {
        key: "labels",
        icon: TagIcon,
        label: m.settings_stored_data_labels(),
        count: labels.length,
        range: null,
      },
      {
        key: "templates",
        icon: BookmarkIcon,
        label: m.settings_stored_data_templates(),
        count: templates.length,
        range: null,
      },
      {
        key: "ganttTasks",
        icon: GanttChartIcon,
        label: m.settings_stored_data_gantt(),
        count: ganttTasks.length,
        range: formatDateRange(ganttRange),
      },
    ];
  }, [rawTasks, rawLabels, rawTemplates, rawTimeOff, rawWorkLocations, rawGanttTasks]);

  const totalCount = useMemo(() => stats.reduce((sum, item) => sum + item.count, 0), [stats]);

  const queries = [
    tasksQuery,
    labelsQuery,
    templatesQuery,
    timeOffQuery,
    workLocationsQuery,
    ganttTasksQuery,
  ];
  const hasQueryError = queries.some((query) => query.isLoadingError || query.isCrashed);
  const isQueryLoading = queries.some((query) => query.isLoading);
  const hasInitialSyncError =
    isAuthenticated && hasSyncError && lastSyncedAt === null && totalCount === 0;
  const isInitialSyncLoading =
    isAuthenticated && isSyncing && lastSyncedAt === null && totalCount === 0;
  const hasLoadError = hasQueryError || hasInitialSyncError;
  const isLoading = !hasLoadError && (isQueryLoading || isInitialSyncLoading);

  return (
    <SettingsSection
      icon={DatabaseIcon}
      title={m.settings_stored_data_title()}
      aside={
        !hasLoadError && !isLoading ? (
          <Badge variant="secondary" className="tabular-nums">
            {m.settings_stored_data_total({ count: numberFormat.format(totalCount) })}
          </Badge>
        ) : undefined
      }
    >
      <SettingsHint className="mb-3">
        {isAuthenticated
          ? m.settings_stored_data_synced_description()
          : m.settings_stored_data_local_description()}
      </SettingsHint>
      {hasLoadError ? (
        <Alert role="alert" variant="warning">
          {m.settings_stored_data_load_failed()}
        </Alert>
      ) : isLoading ? (
        <SettingsLoading>{m.loading()}</SettingsLoading>
      ) : (
        <dl
          data-testid="stored-data-summary"
          className="m-0 grid grid-cols-2 gap-2.5 sm:grid-cols-3"
        >
          {stats.map((stat) => (
            <div
              key={stat.key}
              data-testid={`stored-data-stat-${stat.key}`}
              className="rounded-lg border border-border bg-muted px-3 py-2.5"
            >
              <dt className="flex items-center gap-1.5 text-xs font-medium text-muted-foreground">
                <Icon icon={stat.icon} className="size-3.5 shrink-0" />
                <span className="truncate">{stat.label}</span>
              </dt>
              <dd className="mt-1 mb-0 text-xl font-semibold text-foreground tabular-nums">
                {numberFormat.format(stat.count)}
              </dd>
              {stat.range ? (
                <dd className="mt-0.5 mb-0 truncate text-xs text-muted-foreground tabular-nums">
                  {stat.range}
                </dd>
              ) : null}
            </div>
          ))}
        </dl>
      )}
    </SettingsSection>
  );
}
