"""Builders for reusable authenticated read models."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, timedelta
from datetime import date as dt_date
from datetime import datetime as dt_datetime
from math import floor
from zoneinfo import ZoneInfo

from sqlalchemy.ext.asyncio import AsyncSession

from app.core.datetime import as_utc
from app.models import TimeOffEntry
from app.routers.auth import AuthenticatedPrincipal
from app.routers.holidays import fetch_public_holidays, is_nationwide, public_holiday_country
from app.schemas.preferences import AccountPreferences
from app.schemas.read_models import (
    CurrentStatusReadModel,
    DashboardReadModel,
    DayOffReadModel,
    NextShiftItemReadModel,
    NextShiftsReadModel,
    OffDayProgressReadModel,
    ReadModelFeatureFlags,
    ReadModelIdentity,
    ReadModelShift,
    ReadModelState,
    ReadModelWorkContext,
    ScheduleType,
    ShiftCalendarReadModel,
    ShiftDayReadModel,
    TeamShiftStatusReadModel,
    TeamStatusReadModel,
    TimeOffSummaryItemReadModel,
    TimeOffSummaryReadModel,
)
from app.services.db_service import (
    get_user,
    get_user_preferences,
    list_time_off_entries,
)


@dataclass(frozen=True)
class _ShiftDefinition:
    """Backend copy of the frontend's ShiftTimeDefinition (rosters.ts), minus
    the flex-time fields (flexStartEarliest/flexStartLatest/presenceHours).

    Those are a UI affordance for the Current Status card's finish-time
    countdown, not something Pebble/MCP read-only clients act on — so
    ReadModelShift only ever carries the flat start/end window. If a
    consumer needs the flex window, add the fields here and to
    ReadModelShift/_to_shift_model rather than approximating it from start/end.
    """

    name: str
    start: float | None
    end: float | None
    display_code: str


@dataclass(frozen=True)
class _ScheduleConfig:
    team_count: int
    cycle_length_days: int
    reference_date: dt_date
    schedule_pattern: tuple[str, ...]
    shift_times: dict[str, _ShiftDefinition]


@dataclass(frozen=True)
class _ResolvedShift:
    code: str
    display_code: str
    name: str
    start_hour: float | None
    end_hour: float | None
    is_working: bool


_OFF_SHIFT = _ShiftDefinition(name="Off", start=None, end=None, display_code="O")

# Hand-copied from frontend/src/lib/schedule/rosters.ts (the source of truth per
# AGENTS.md) because the frontend and backend build/deploy independently and
# neither serves its roster config to the other at runtime (see #1107 for why
# that tradeoff was made). tests/services/test_roster_golden_fixture.py cross-checks
# this dict, and the algorithms below it, against a fixture generated from
# rosters.ts/shiftCalculations.ts — after editing a schedule here, also edit
# rosters.ts and run "pnpm run fixtures:generate" in frontend/.
_SCHEDULES: dict[ScheduleType, _ScheduleConfig] = {
    "9-5": _ScheduleConfig(
        team_count=1,
        cycle_length_days=7,
        reference_date=dt_date(2025, 1, 6),
        schedule_pattern=("D", "D", "D", "D", "D", "O", "O"),
        shift_times={
            "D": _ShiftDefinition(name="Day", start=9.0, end=17.0, display_code="D"),
            "O": _OFF_SHIFT,
        },
    ),
    "2-shift": _ScheduleConfig(
        team_count=4,
        cycle_length_days=28,
        reference_date=dt_date(2025, 7, 14),
        schedule_pattern=(
            "M",
            "M",
            "M",
            "M",
            "M",
            "D",
            "D",
            "L",
            "L",
            "L",
            "L",
            "L",
            "O",
            "O",
            "M",
            "M",
            "M",
            "M",
            "M",
            "O",
            "O",
            "L",
            "L",
            "L",
            "L",
            "L",
            "O",
            "O",
        ),
        shift_times={
            "M": _ShiftDefinition(name="Morning", start=6.5, end=15.5, display_code="M"),
            "L": _ShiftDefinition(name="Evening", start=15.0, end=24.0, display_code="E"),
            "D": _ShiftDefinition(name="Day", start=7.0, end=16.0, display_code="D"),
            "O": _OFF_SHIFT,
        },
    ),
    "weekend-shift": _ScheduleConfig(
        team_count=2,
        cycle_length_days=14,
        reference_date=dt_date(2025, 1, 6),
        schedule_pattern=("O", "O", "O", "O", "D", "M", "M", "O", "O", "O", "O", "D", "L", "L"),
        shift_times={
            "M": _ShiftDefinition(name="Early", start=6.0, end=14.5, display_code="E"),
            "L": _ShiftDefinition(name="Late", start=13.5, end=22.0, display_code="L"),
            "D": _ShiftDefinition(name="Day", start=8.0, end=16.5, display_code="D"),
            "O": _OFF_SHIFT,
        },
    ),
    "5-shift": _ScheduleConfig(
        team_count=5,
        cycle_length_days=10,
        reference_date=dt_date(2025, 7, 16),
        schedule_pattern=("M", "M", "L", "L", "N", "N", "O", "O", "O", "O"),
        shift_times={
            "M": _ShiftDefinition(name="Morning", start=7.0, end=15.0, display_code="M"),
            "L": _ShiftDefinition(name="Evening", start=15.0, end=23.0, display_code="E"),
            "N": _ShiftDefinition(name="Night", start=23.0, end=7.0, display_code="N"),
            "O": _OFF_SHIFT,
        },
    ),
}


# Leave types with the names the apps show; "other" says no more than that the user is off.
_LEAVE_LABELS = {"vacation": "Vacation", "ill": "Sick leave", "other": "Time off"}

# How far ahead to look for a shift that is worked, for someone on long leave.
_MAX_DAYS_OFF_LOOKAHEAD = 366


def _decimal_hour(value: dt_datetime) -> float:
    return value.hour + value.minute / 60 + value.second / 3600


def _format_yywwd(value: dt_date) -> str:
    iso = value.isocalendar()
    return f"{iso.year % 100:02d}{iso.week:02d}.{iso.weekday}"


def _get_current_shift_day(as_of: dt_datetime, schedule_type: ScheduleType) -> dt_date:
    config = _SCHEDULES[schedule_type]
    night = config.shift_times.get("N")
    if night is None or night.end is None:
        return as_of.date()
    if _decimal_hour(as_of) < night.end:
        return as_of.date() - timedelta(days=1)
    return as_of.date()


def _team_offset_days(schedule_type: ScheduleType, team_number: int) -> int:
    config = _SCHEDULES[schedule_type]
    if config.team_count <= 1 or team_number <= 1:
        return 0
    offset_step = 7 if config.cycle_length_days % 7 == 0 else floor(config.cycle_length_days / config.team_count)
    return (team_number - 1) * offset_step


def _resolve_shift(schedule_type: ScheduleType, team_number: int, target_date: dt_date) -> _ResolvedShift:
    config = _SCHEDULES[schedule_type]
    if team_number < 1 or team_number > config.team_count:
        raise ValueError(f"Invalid team number {team_number} for schedule {schedule_type}")
    days_since_reference = (target_date - config.reference_date).days
    cycle_position = (days_since_reference - _team_offset_days(schedule_type, team_number)) % config.cycle_length_days
    shift_code = config.schedule_pattern[cycle_position]
    shift = config.shift_times.get(shift_code, _OFF_SHIFT)
    return _ResolvedShift(
        code=shift_code,
        display_code=shift.display_code,
        name=shift.name,
        start_hour=shift.start,
        end_hour=shift.end,
        is_working=shift_code != "O",
    )


def _to_shift_model(shift: _ResolvedShift) -> ReadModelShift:
    return ReadModelShift(
        code=shift.code,
        display_code=shift.display_code,
        name=shift.name,
        start_hour=shift.start_hour,
        end_hour=shift.end_hour,
        is_working=shift.is_working,
    )


def _shift_code_for(schedule_type: ScheduleType, team_number: int, target_date: dt_date) -> str:
    shift = _resolve_shift(schedule_type, team_number, target_date)
    code_date = target_date - timedelta(days=1) if shift.code == "N" else target_date
    return f"{_format_yywwd(code_date)}{shift.code}"


def _is_currently_working(
    schedule_type: ScheduleType,
    shift_day: dt_date,
    shift: _ResolvedShift,
    as_of: dt_datetime,
) -> bool:
    if shift.start_hour is None or shift.end_hour is None or not shift.is_working:
        return False
    if _get_current_shift_day(as_of, schedule_type) != shift_day:
        return False
    hour = _decimal_hour(as_of)
    if shift.start_hour > shift.end_hour:
        return hour >= shift.start_hour or hour < shift.end_hour
    return shift.start_hour <= hour < shift.end_hour


def _build_team_status_item(
    schedule_type: ScheduleType,
    team_number: int,
    target_date: dt_date,
    shift_day: dt_date,
    as_of: dt_datetime,
) -> TeamShiftStatusReadModel:
    shift = _resolve_shift(schedule_type, team_number, target_date)
    return TeamShiftStatusReadModel(
        team_number=team_number,
        date=target_date,
        shift_day=shift_day,
        shift_code=_shift_code_for(schedule_type, team_number, target_date),
        shift=_to_shift_model(shift),
        is_currently_working=_is_currently_working(schedule_type, shift_day, shift, as_of),
    )


def _get_current_working_team(
    schedule_type: ScheduleType,
    as_of: dt_datetime,
) -> TeamShiftStatusReadModel | None:
    today = as_of.date()
    for candidate_date in (today, today - timedelta(days=1)):
        for team_number in range(1, _SCHEDULES[schedule_type].team_count + 1):
            item = _build_team_status_item(
                schedule_type=schedule_type,
                team_number=team_number,
                target_date=candidate_date,
                shift_day=candidate_date,
                as_of=as_of,
            )
            if item.is_currently_working:
                return item
    return None


def compute_next_shifts_for_team(
    schedule_type: ScheduleType,
    team_number: int,
    *,
    as_of: dt_datetime,
    limit: int,
) -> list[NextShiftItemReadModel]:
    """Return upcoming working shifts for any team in the given schedule."""
    return _get_next_shifts(schedule_type, team_number, as_of=as_of, limit=limit)


def _get_next_shifts(
    schedule_type: ScheduleType,
    team_number: int,
    *,
    as_of: dt_datetime,
    limit: int,
    is_off: Callable[[_ResolvedShift, dt_date], bool] | None = None,
) -> list[NextShiftItemReadModel]:
    items: list[NextShiftItemReadModel] = []
    check_date = _get_current_shift_day(as_of, schedule_type)
    max_lookahead = _SCHEDULES[schedule_type].cycle_length_days * max(limit, 1)
    if is_off is not None:
        max_lookahead = max(max_lookahead, _MAX_DAYS_OFF_LOOKAHEAD)

    for _ in range(max_lookahead):
        check_date += timedelta(days=1)
        shift = _resolve_shift(schedule_type, team_number, check_date)
        if not shift.is_working or (is_off is not None and is_off(shift, check_date)):
            continue
        items.append(
            NextShiftItemReadModel(
                team_number=team_number,
                date=check_date,
                shift_code=_shift_code_for(schedule_type, team_number, check_date),
                shift=_to_shift_model(shift),
            )
        )
        if len(items) >= limit:
            break

    return items


def _get_off_day_progress(
    schedule_type: ScheduleType,
    team_number: int,
    *,
    as_of: dt_datetime,
) -> OffDayProgressReadModel | None:
    config = _SCHEDULES[schedule_type]
    current_day = _get_current_shift_day(as_of, schedule_type)
    current_shift = _resolve_shift(schedule_type, team_number, current_day)
    if current_shift.is_working:
        return None

    period_start: dt_date | None = None
    for index in range(config.cycle_length_days):
        candidate = current_day - timedelta(days=index)
        if _resolve_shift(schedule_type, team_number, candidate).is_working:
            period_start = candidate + timedelta(days=1)
            break
    if period_start is None:
        period_start = current_day

    period_length = 0
    for index in range(config.cycle_length_days):
        candidate = period_start + timedelta(days=index)
        if _resolve_shift(schedule_type, team_number, candidate).is_working:
            break
        period_length += 1

    if period_length <= 0:
        return None

    return OffDayProgressReadModel(
        current=(current_day - period_start).days + 1,
        total=period_length,
    )


def _resolve_time_off_window(entry: TimeOffEntry, on_or_after: dt_date) -> tuple[dt_date, dt_date] | None:
    if entry.entry_kind == "date" and entry.date is not None:
        if entry.date < on_or_after:
            return None
        return entry.date, entry.date
    if entry.entry_kind == "range" and entry.start_date is not None and entry.end_date is not None:
        if entry.end_date < on_or_after:
            return None
        return entry.start_date, entry.end_date
    if entry.entry_kind == "weekly" and entry.weekday is not None:
        delta = (entry.weekday - on_or_after.isoweekday()) % 7
        occurrence = on_or_after + timedelta(days=delta)
        return occurrence, occurrence
    return None


def _is_active_time_off(entry: TimeOffEntry, on_date: dt_date) -> bool:
    if entry.entry_kind == "date" and entry.date is not None:
        return entry.date == on_date
    if entry.entry_kind == "range" and entry.start_date is not None and entry.end_date is not None:
        return entry.start_date <= on_date <= entry.end_date
    if entry.entry_kind == "weekly" and entry.weekday is not None:
        return entry.weekday == on_date.isoweekday()
    return False


def _is_leave(entry: TimeOffEntry) -> bool:
    """Whether an entry excuses scheduled work, as in the web statistics (``isLeaveEntry``)."""
    return entry.entry_type in _LEAVE_LABELS and entry.entry_flag in {"full_day", "half_am", "half_pm"}


@dataclass(frozen=True)
class _DaysOff:
    """The public holidays and the user's own leave, which take precedence over the roster.

    Mirrors the web's ``getDayOff`` and Android's ``DaysOff`` (#2280).
    """

    country: str
    holidays: dict[dt_date, str]
    entries: list[TimeOffEntry] = field(default_factory=list)

    def reason(self, shift: _ResolvedShift, day: dt_date) -> DayOffReadModel | None:
        """Return why the shift starting on ``day`` is not worked, or None when it is."""
        if not shift.is_working:
            return None
        leave = [entry for entry in self.entries if _is_leave(entry) and _is_active_time_off(entry, day)]
        morning = next((entry for entry in leave if entry.entry_flag != "half_pm"), None)
        afternoon = any(entry.entry_flag != "half_am" for entry in leave)
        if morning is not None and afternoon:
            return DayOffReadModel(reason="time_off", name=_LEAVE_LABELS[morning.entry_type], country=None)
        # Most of a night shift falls on the day after, so that is the day whose holiday counts.
        holiday = self.holidays.get(day + timedelta(days=1) if shift.code == "N" else day)
        if holiday is not None:
            return DayOffReadModel(reason="public_holiday", name=holiday, country=self.country)
        return None


async def _load_public_holidays(session: AsyncSession, country: str, first_year: int) -> dict[dt_date, str]:
    """Return the nationwide holidays of two years by date; a year that cannot be read is left out."""
    holidays: dict[dt_date, str] = {}
    for year in (first_year, first_year + 1):
        if not 1900 <= year <= 2100:  # what the holiday endpoints accept
            continue
        for holiday in await fetch_public_holidays(country, year, session) or []:
            if is_nationwide(holiday):
                holidays[dt_date.fromisoformat(holiday["date"])] = holiday["localName"]
    return holidays


def _to_time_off_item(
    entry: TimeOffEntry,
    *,
    starts_on: dt_date,
    ends_on: dt_date,
    is_active: bool,
) -> TimeOffSummaryItemReadModel:
    return TimeOffSummaryItemReadModel(
        entry_id=entry.entry_id,
        entry_kind=entry.entry_kind,
        entry_type=entry.entry_type,
        entry_flag=entry.entry_flag,
        note=entry.note,
        starts_on=starts_on,
        ends_on=ends_on,
        is_recurring_weekly=entry.entry_kind == "weekly",
        is_active=is_active,
    )


def _build_time_off_summary(
    *,
    as_of: dt_datetime,
    entries: list[TimeOffEntry],
    limit: int = 5,
) -> TimeOffSummaryReadModel:
    today = as_of.date()
    active_items: list[TimeOffSummaryItemReadModel] = []
    upcoming_items: list[TimeOffSummaryItemReadModel] = []

    for entry in entries:
        if _is_active_time_off(entry, today):
            if entry.entry_kind == "range" and entry.start_date is not None and entry.end_date is not None:
                starts_on, ends_on = entry.start_date, entry.end_date
            else:
                starts_on, ends_on = today, today
            active_items.append(_to_time_off_item(entry, starts_on=starts_on, ends_on=ends_on, is_active=True))
            continue

        window = _resolve_time_off_window(entry, today)
        if window is None:
            continue
        upcoming_items.append(_to_time_off_item(entry, starts_on=window[0], ends_on=window[1], is_active=False))

    active_items.sort(key=lambda item: (item.starts_on, item.ends_on, item.entry_id))
    upcoming_items.sort(key=lambda item: (item.starts_on, item.ends_on, item.entry_id))

    return TimeOffSummaryReadModel(
        as_of=as_of,
        active_items=active_items,
        upcoming_items=upcoming_items[:limit],
        total_upcoming=len(upcoming_items),
    )


def _build_work_context(preferences: AccountPreferences) -> ReadModelWorkContext:
    schedule_type = preferences.scheduleType
    team_number = preferences.myTeam

    effective_team_number: int | None = None
    state: ReadModelState = "missing_work_context"

    if schedule_type is not None:
        config = _SCHEDULES[schedule_type]
        if config.team_count == 1:
            effective_team_number = 1
            state = "ready"
        elif team_number is not None and 1 <= team_number <= config.team_count:
            effective_team_number = team_number
            state = "ready"

    return ReadModelWorkContext(
        schedule_type=schedule_type,
        team_number=team_number,
        effective_team_number=effective_team_number,
        state=state,
        feature_flags=ReadModelFeatureFlags(
            time_off_enabled=preferences.settings.enableTimeOff,
        ),
    )


async def get_schedule_type_for_user(session: AsyncSession, user_id: int) -> ScheduleType | None:
    """Return just the user's configured schedule type, or None if unset.

    A lightweight alternative to build_dashboard_read_model() for callers
    that only need the schedule type: it issues a single preferences query
    instead of also fetching the user row, computing time-off entries, and
    building a full team_status list for every team in the schedule.
    """
    preferences = await get_user_preferences(session, user_id)
    preferences_data = preferences.data if preferences is not None else {}
    return _build_work_context(AccountPreferences.from_stored(preferences_data)).schedule_type


async def get_work_context_for_user(session: AsyncSession, user_id: int) -> ReadModelWorkContext:
    """Return the user's full work context (schedule type + effective team number).

    Like get_schedule_type_for_user, but also resolves the effective team number
    (defaulting to 1 for single-team schedules) — for callers such as the push
    reminder scheduler that need to compute an actual next shift, not just know
    which schedule is configured.
    """
    preferences = await get_user_preferences(session, user_id)
    preferences_data = preferences.data if preferences is not None else {}
    return _build_work_context(AccountPreferences.from_stored(preferences_data))


def compute_current_shift_day(as_of: dt_datetime, schedule_type: ScheduleType) -> dt_date:
    """Return the calendar date a night shift still in progress at `as_of` belongs to.

    Public wrapper for callers outside this module (e.g. the push reminder
    scheduler) that need the same day-boundary handling `_build_work_context`'s
    callers get internally: a night shift running past midnight still counts
    as the previous day's shift until it ends.
    """
    return _get_current_shift_day(as_of, schedule_type)


def compute_shift_for_team(
    schedule_type: ScheduleType,
    team_number: int,
    target_date: dt_date,
) -> ReadModelShift:
    """Return the shift (working or off) for one team on one calendar date.

    Public wrapper for callers that need a single date's shift directly rather
    than searching forward for the next working one (compute_next_shifts_for_team
    always searches strictly after its as_of date, so it can't answer "is the
    team already working today, and if so when does that shift start").
    """
    return _to_shift_model(_resolve_shift(schedule_type, team_number, target_date))


async def build_shift_calendar_read_model(
    session: AsyncSession,
    user_id: int,
    *,
    start_date: dt_date,
    end_date: dt_date,
) -> ShiftCalendarReadModel:
    """Resolve the user's own shift for every day from ``start_date`` to ``end_date`` inclusive."""
    work_context = await get_work_context_for_user(session, user_id)
    schedule_type = work_context.schedule_type
    team_number = work_context.effective_team_number
    items: list[ShiftDayReadModel] = []
    if schedule_type is not None and team_number is not None:
        for offset in range((end_date - start_date).days + 1):
            day = start_date + timedelta(days=offset)
            items.append(
                ShiftDayReadModel(
                    date=day,
                    shift_code=_shift_code_for(schedule_type, team_number, day),
                    shift=_to_shift_model(_resolve_shift(schedule_type, team_number, day)),
                )
            )
    return ShiftCalendarReadModel(start_date=start_date, end_date=end_date, team_number=team_number, items=items)


async def build_dashboard_read_model(
    session: AsyncSession,
    principal: AuthenticatedPrincipal,
    *,
    as_of: dt_datetime | None = None,
    timezone: str = "UTC",
    next_shift_limit: int = 3,
) -> DashboardReadModel:
    resolved_as_of = as_utc(as_of or dt_datetime.now(UTC))
    local_as_of = resolved_as_of.astimezone(ZoneInfo(timezone))
    preferences = await get_user_preferences(session, principal.user_id)
    account = AccountPreferences.from_stored(preferences.data if preferences is not None else {})
    work_context = _build_work_context(account)

    # Before any row that is used below is loaded: caching the holidays may commit or roll back the session.
    country = public_holiday_country(account.settings.officeCountry)
    holidays: dict[dt_date, str] = {}
    if work_context.state == "ready" and work_context.schedule_type is not None:
        first_day = _get_current_shift_day(local_as_of, work_context.schedule_type)
        holidays = await _load_public_holidays(session, country, first_day.year)

    user = await get_user(session, principal.user_id)
    time_off_entries = await list_time_off_entries(
        session,
        user_id=principal.user_id,
        # A night shift that is still running belongs to yesterday's time off.
        start_date=local_as_of.date() - timedelta(days=1),
    )
    days_off = _DaysOff(country, holidays, time_off_entries if account.settings.enableTimeOff else [])

    current_status = CurrentStatusReadModel(
        as_of=resolved_as_of,
        current_shift=None,
        currently_working_team=None,
        off_day_progress=None,
        day_off=None,
    )
    next_shifts = NextShiftsReadModel(as_of=resolved_as_of, items=[])
    team_status = TeamStatusReadModel(as_of=resolved_as_of, items=[])

    if work_context.state == "ready" and work_context.schedule_type is not None:
        schedule_type = work_context.schedule_type
        effective_team_number = work_context.effective_team_number
        if effective_team_number is not None:
            shift_day = _get_current_shift_day(local_as_of, schedule_type)
            day_off = days_off.reason(_resolve_shift(schedule_type, effective_team_number, shift_day), shift_day)
            current_shift = _build_team_status_item(
                schedule_type=schedule_type,
                team_number=effective_team_number,
                target_date=shift_day,
                shift_day=shift_day,
                as_of=local_as_of,
            )
            if day_off is not None:
                current_shift.is_currently_working = False
            current_status = CurrentStatusReadModel(
                as_of=resolved_as_of,
                current_shift=current_shift,
                currently_working_team=_get_current_working_team(schedule_type, local_as_of),
                off_day_progress=_get_off_day_progress(
                    schedule_type=schedule_type,
                    team_number=effective_team_number,
                    as_of=local_as_of,
                ),
                day_off=day_off,
            )
            next_shifts = NextShiftsReadModel(
                as_of=resolved_as_of,
                items=_get_next_shifts(
                    schedule_type=schedule_type,
                    team_number=effective_team_number,
                    as_of=local_as_of,
                    limit=next_shift_limit,
                    is_off=lambda shift, day: days_off.reason(shift, day) is not None,
                ),
            )
            shift_day = _get_current_shift_day(local_as_of, schedule_type)
            team_status = TeamStatusReadModel(
                as_of=resolved_as_of,
                items=[
                    _build_team_status_item(
                        schedule_type=schedule_type,
                        team_number=team_number,
                        target_date=shift_day,
                        shift_day=shift_day,
                        as_of=local_as_of,
                    )
                    for team_number in range(1, _SCHEDULES[schedule_type].team_count + 1)
                ],
            )

    return DashboardReadModel(
        as_of=resolved_as_of,
        identity=ReadModelIdentity(
            id=user.id,
            username=user.username,
            display_name=user.display_name,
            is_admin=principal.is_admin,
        ),
        work_context=work_context,
        current_status=current_status,
        next_shifts=next_shifts,
        team_status=team_status,
        time_off_summary=_build_time_off_summary(as_of=local_as_of, entries=time_off_entries),
    )
