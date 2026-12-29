import { ChartColumnIcon, CirclePlusIcon, TableIcon, TrashIcon } from "lucide-react";
import { Icon } from "@/components/Icon";
import { useCallback, useMemo, useState } from "react";
import { Button } from "@/components/ui/button";
import { dayjs } from "@/lib/dates/dateTimeUtils";
import { useGanttTasks } from "@/hooks/useGanttTasks";
import { useHolidayCountry } from "@/hooks/useHolidayCountry";
import { usePublicHolidays } from "@/hooks/usePublicHolidays";
import type { GanttTask } from "@/types/gantt";
import { useSettings } from "@/app/providers/SettingsContext";
import { useLastUsed } from "@/app/providers/LastUsedContext";
import { useEventStore } from "@/app/providers/EventStoreContext";
import { getGanttTimeOffDates } from "@/features/gantt/ganttTimeOff";
import { getGanttDeleteConfirmMessage } from "@/features/gantt/ganttDeleteConfirm";
import { getLoggedMinutesByTaskId } from "@/features/gantt/ganttLoggedTime";
import { useTimeTrackingStorage } from "@/hooks/useTimeTrackingStorage";
import { buildLabelColorMap } from "@/lib/time-tracking/constants";
import { ConfirmationDialog } from "@/components/ConfirmationDialog";
import { GanttChart } from "@/features/gantt/GanttChart";
import { GanttTableView } from "@/features/gantt/GanttTableView";
import { GanttTaskModal, type GanttTaskFormInput } from "@/features/gantt/GanttTaskModal";
import { ChoiceToggleGroup } from "@/components/ChoiceToggleGroup";
import * as m from "@/paraglide/messages.js";

const EMPTY_ARRAY: string[] = [];

interface GanttViewProps {
  /** Navigate to Time Tracking with the given logged entry pre-selected for editing. */
  onNavigateToEntry?: (entryId: string) => void;
}

export function GanttView({ onNavigateToEntry }: GanttViewProps = {}) {
  const { tasks, addTask, updateTask, removeTask } = useGanttTasks();
  const currentYear = dayjs().year();
  const { publicHolidayMap } = usePublicHolidays(currentYear);
  const { countryName } = useHolidayCountry();
  const holidayDates = useMemo(() => [...publicHolidayMap.keys()], [publicHolidayMap]);
  const { entries: timeOffEntries } = useEventStore();
  const { tasks: timeTrackingTasks, labels: timeTrackingLabels } = useTimeTrackingStorage();
  const labelColorById = useMemo(
    () => buildLabelColorMap(timeTrackingLabels),
    [timeTrackingLabels],
  );
  const [showModal, setShowModal] = useState(false);
  const [editingTask, setEditingTask] = useState<GanttTask | null>(null);
  const [showDeleteConfirm, setShowDeleteConfirm] = useState(false);
  const { settings } = useSettings();
  const { lastUsed, updateLastGanttView, updateLastGanttViewMode } = useLastUsed();
  const timeOffDates = useMemo(
    () =>
      settings.enableTimeOff ? getGanttTimeOffDates(timeOffEntries, currentYear) : EMPTY_ARRAY,
    [currentYear, settings.enableTimeOff, timeOffEntries],
  );
  const view = lastUsed.ganttView;
  const loggedMinutesByTaskId = useMemo(
    () => getLoggedMinutesByTaskId(timeTrackingTasks),
    [timeTrackingTasks],
  );
  const linkedEntryCount = useMemo(
    () =>
      editingTask
        ? timeTrackingTasks.filter((entry) => entry.ganttTaskId === editingTask.id).length
        : 0,
    [editingTask, timeTrackingTasks],
  );

  const handleAddTask = () => {
    setEditingTask(null);
    setShowModal(true);
  };

  const handleTaskClick = useCallback(
    (taskId: string) => {
      const task = tasks.find((item) => item.id === taskId);
      if (!task) {
        return;
      }

      setEditingTask(task);
      setShowModal(true);
    },
    [tasks],
  );

  const handleSaveTask = (payload: GanttTaskFormInput) => {
    if (editingTask) {
      updateTask(editingTask.id, payload);
    } else {
      addTask(payload);
    }

    setShowModal(false);
    setEditingTask(null);
  };

  const handleHideModal = () => {
    setShowModal(false);
    setEditingTask(null);
  };

  const handleDateChange = useCallback(
    (taskId: string, start: string, end: string) => {
      updateTask(taskId, { start, end });
    },
    [updateTask],
  );

  const handleProgressChange = useCallback(
    (taskId: string, progress: number) => {
      updateTask(taskId, { progress });
    },
    [updateTask],
  );

  const handleRemoveTask = useCallback(
    (taskId: string) => {
      removeTask(taskId);
    },
    [removeTask],
  );

  const handleDeleteTask = () => {
    if (!editingTask) {
      return;
    }

    handleRemoveTask(editingTask.id);
    setShowDeleteConfirm(false);
    setShowModal(false);
    setEditingTask(null);
  };

  return (
    <div className="flex flex-col gap-3 py-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <ChoiceToggleGroup
          fill
          label={m.gantt_toggle_view_aria()}
          value={view}
          onChange={updateLastGanttView}
          options={[
            { value: "chart", label: m.gantt_chart_view(), icon: ChartColumnIcon },
            { value: "table", label: m.gantt_table_view(), icon: TableIcon },
          ]}
        />
        <Button size="sm" onClick={handleAddTask}>
          <Icon icon={CirclePlusIcon} className="mr-1" />
          {m.gantt_task_modal_add()}
        </Button>
      </div>

      {view === "chart" ? (
        <GanttChart
          tasks={tasks}
          viewMode={lastUsed.ganttViewMode}
          holidays={holidayDates}
          holidayCountryName={countryName}
          timeOffDates={timeOffDates}
          loggedMinutesByTaskId={loggedMinutesByTaskId}
          labelColorById={labelColorById}
          onTaskClick={handleTaskClick}
          onDateChange={handleDateChange}
          onProgressChange={handleProgressChange}
          onViewModeChange={updateLastGanttViewMode}
        />
      ) : (
        <GanttTableView
          tasks={tasks}
          onTaskClick={handleTaskClick}
          onDeleteTask={handleRemoveTask}
        />
      )}

      <GanttTaskModal
        show={showModal}
        onHide={handleHideModal}
        onSave={handleSaveTask}
        task={editingTask ?? undefined}
        existingTasks={tasks}
        onDelete={editingTask ? () => setShowDeleteConfirm(true) : undefined}
        onNavigateToEntry={onNavigateToEntry}
      />

      <ConfirmationDialog
        isOpen={showDeleteConfirm}
        title={m.gantt_delete_task_title()}
        message={getGanttDeleteConfirmMessage(editingTask?.name, linkedEntryCount)}
        confirmLabel={m.gantt_delete_label()}
        variant="danger"
        icon={TrashIcon}
        onConfirm={handleDeleteTask}
        onCancel={() => setShowDeleteConfirm(false)}
      />
    </div>
  );
}
