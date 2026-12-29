"""Database service layer for CRUD operations on persistent entities."""

from __future__ import annotations

from datetime import UTC, date, datetime, timedelta
from typing import Any, overload
from uuid import uuid4

from sqlalchemy import func as sql_func
from sqlalchemy import or_, select, update
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.datetime import as_utc
from app.core.errors import ErrorCode
from app.models import (
    Base,
    GanttTask,
    Label,
    TimeOffEntry,
    TimeTrackingTask,
    TimeTrackingTemplate,
    User,
    UserPreferences,
    WorkLocation,
)
from app.models.gantt import parse_dependency_ids
from app.schemas import (
    GanttTaskCreate,
    GanttTaskUpdate,
    LabelCreate,
    LabelUpdate,
    TaskCreate,
    TaskUpdate,
    TemplateCreate,
    TemplateUpdate,
    TimeOffEntryCreate,
    TimeOffEntryUpdate,
    UserCreate,
    UserPreferencesWrite,
    UserUpdate,
    WorkLocationCreate,
    WorkLocationUpdate,
)
from app.schemas.preferences import AccountPreferences
from app.services.audit.db import AuditActor, write_audit_entry
from app.services.sse import notify_sync_changed


class NotFoundError(Exception):
    """Raised when requested entity cannot be found."""


class ConflictError(Exception):
    """Raised when operation violates a uniqueness/business constraint."""


class ValidationError(Exception):
    """Raised when foreign key or business validation fails."""


TIME_OFF_NOTE_MAX_LENGTH = 1000


def normalize_time_off_note(note: str | None) -> str | None:
    """Keep notes on one .hday line and bound storage without truncating content."""
    if note is None:
        return None
    if len(note) > TIME_OFF_NOTE_MAX_LENGTH:
        raise ValidationError("Time-off note must be at most 1000 characters")
    return "".join(
        " " if ord(char) < 32 or 127 <= ord(char) <= 159 or char in "\u2028\u2029" else char for char in note
    ).strip()


class TaskValidationError(ValidationError):
    """A task rejection with a stable client-facing code."""

    def __init__(self, code: ErrorCode, detail: str, conflicting_task_id: str | None = None):
        super().__init__(detail)
        self.code = code
        self.conflicting_task_id = conflicting_task_id


async def lock_task_writes(session: AsyncSession, user_id: int) -> None:
    """Serialize task reads and writes per user before resolving partial updates."""
    # NO KEY UPDATE serializes writers without conflicting with child-row FK KEY SHARE locks.
    await session.execute(select(User.id).where(User.id == user_id).with_for_update(key_share=True))


async def validate_task(
    session: AsyncSession,
    user_id: int,
    text: str | None,
    start: datetime | None,
    stop: datetime | None,
    *,
    exclude_id: str | None = None,
    validate_text: bool = True,
    validate_interval: bool = True,
) -> None:
    """Validate new task values. Text is limited to 1,000 characters; intervals to 24 hours.

    Intervals are half-open, so adjacent tasks are allowed. Running timers extend
    to now (or their start when future-dated), not indefinitely into planned work.
    Midnight crossing is deliberately allowed; no local timezone is stored.
    """
    if validate_text and (text is None or not text.strip() or len(text) > 1000):
        raise TaskValidationError(
            ErrorCode.TASK_TEXT_INVALID, "text must contain 1 to 1000 characters and not be blank"
        )
    if not validate_interval:
        return
    if start is None or any(
        value.tzinfo is None or value.utcoffset() is None for value in (start, stop) if value is not None
    ):
        raise TaskValidationError(ErrorCode.TASK_TIMEZONE_REQUIRED, "task timestamps must include a timezone")
    start = as_utc(start)
    end = as_utc(stop) if stop is not None else max(start, datetime.now(UTC))
    if stop is not None and end < start:
        raise TaskValidationError(ErrorCode.TASK_DURATION_INVALID, "stop_time cannot be earlier than start_time")
    if stop is not None and end - start > timedelta(hours=24):
        raise TaskValidationError(ErrorCode.TASK_DURATION_INVALID, "task duration must be between 0 and 24 hours")
    if start == end:
        return
    now = datetime.now(UTC)
    statement = select(TimeTrackingTask.id).where(
        TimeTrackingTask.user_id == user_id,
        TimeTrackingTask.deleted_at.is_(None),
        TimeTrackingTask.start_time < end,
        or_(
            (TimeTrackingTask.stop_time > start) & (TimeTrackingTask.stop_time > TimeTrackingTask.start_time),
            TimeTrackingTask.stop_time.is_(None) & (TimeTrackingTask.start_time < now) & (start < now),
        ),
    )
    if exclude_id is not None:
        statement = statement.where(TimeTrackingTask.id != exclude_id)
    conflict_id = (await session.execute(statement.limit(1))).scalar_one_or_none()
    if conflict_id is not None:
        raise TaskValidationError(ErrorCode.TASK_OVERLAP, "time range overlaps an existing task", conflict_id)


MAX_USER_LIST_LIMIT = 1000


async def _audit(
    session: AsyncSession,
    actor: AuditActor | None,
    *,
    action: str,
    resource_type: str,
    resource_id: str,
    details: dict[str, Any] | None = None,
) -> None:
    """Stage a transactional audit entry when *actor* is provided.

    ``actor`` defaults to ``None`` everywhere in this module so existing
    callers (including the large body of unit tests that call these
    functions directly) keep working unchanged. Production write paths —
    REST routers and MCP tools — always pass an actor; see
    app.services.audit.db.write_audit_entry for the transactional contract (staged
    here, committed by the caller as part of the same transaction).
    """
    if actor is None:
        return
    await write_audit_entry(
        session,
        actor=actor,
        action=action,
        resource_type=resource_type,
        resource_id=resource_id,
        details=details,
    )


def _get_non_nullable_model_fields(model: type[Base]) -> set[str]:
    return {column.name for column in model.__table__.columns if not column.nullable and not column.primary_key}


# User operations


async def create_user(session: AsyncSession, payload: UserCreate, *, oidc_subject: str | None = None) -> User:
    existing = await get_user_by_username(session, payload.username)
    if existing is not None:
        raise ConflictError("username already exists")

    data = payload.model_dump()
    if oidc_subject is not None:
        data["oidc_subject"] = oidc_subject
    user = User(**data)
    session.add(user)
    await session.commit()
    await session.refresh(user)
    return user


async def get_user(session: AsyncSession, user_id: int, *, for_update: bool = False) -> User:
    user = await session.get(User, user_id, with_for_update=for_update or None, populate_existing=for_update)
    if user is None:
        raise NotFoundError("user not found")
    return user


async def get_user_by_username(session: AsyncSession, username: str) -> User | None:
    result = await session.execute(select(User).where(User.username == username))
    return result.scalar_one_or_none()


async def get_user_export_data(
    session: AsyncSession, user_id: int
) -> tuple[
    User,
    list[Label],
    list[TimeTrackingTask],
    list[TimeTrackingTemplate],
    list[WorkLocation],
    list[GanttTask],
    list[TimeOffEntry],
    dict[str, Any],
]:
    user = await get_user(session, user_id)

    async def _list_rows(model: type[Base], *order_by: Any) -> list[Any]:
        typed_model: Any = model
        result = await session.execute(
            select(model).where(typed_model.user_id == user_id, typed_model.deleted_at.is_(None)).order_by(*order_by)
        )
        return list(result.scalars().all())

    labels = await _list_rows(Label, Label.created_at, Label.id)
    tasks = await _list_rows(TimeTrackingTask, TimeTrackingTask.created_at, TimeTrackingTask.id)
    templates = await _list_rows(
        TimeTrackingTemplate,
        TimeTrackingTemplate.created_at,
        TimeTrackingTemplate.id,
    )
    work_locations = await _list_rows(WorkLocation, WorkLocation.date, WorkLocation.id)
    gantt_tasks = await _list_rows(GanttTask, GanttTask.start_date, GanttTask.id)
    time_off_entries = await _list_rows(
        TimeOffEntry,
        sql_func.coalesce(TimeOffEntry.date, TimeOffEntry.start_date).nulls_last(),
        TimeOffEntry.weekday,
        TimeOffEntry.entry_id,
    )
    preferences = await get_user_preferences(session, user_id)

    return (
        user,
        labels,
        tasks,
        templates,
        work_locations,
        gantt_tasks,
        time_off_entries,
        preferences.data if preferences is not None else {},
    )


async def list_users(
    session: AsyncSession,
    *,
    offset: int = 0,
    limit: int = 100,
) -> tuple[list[User], int]:
    if offset < 0:
        raise ValidationError(f"offset must be >= 0, got: {offset}")
    if limit < 1:
        raise ValidationError(f"limit must be >= 1, got: {limit}")
    if limit > MAX_USER_LIST_LIMIT:
        raise ValidationError(f"limit must be <= {MAX_USER_LIST_LIMIT}, got: {limit}")

    total_result = await session.execute(select(sql_func.count()).select_from(User))
    total = int(total_result.scalar_one())
    users_result = await session.execute(select(User).order_by(User.id).offset(offset).limit(limit))
    users = list(users_result.scalars().all())
    return users, total


async def update_user(
    session: AsyncSession, user_id: int, payload: UserUpdate, *, actor: AuditActor | None = None
) -> User:
    user = await get_user(session, user_id)
    data = payload.model_dump(exclude_unset=True)
    non_nullable_fields = _get_non_nullable_model_fields(User)
    for field, value in data.items():
        if field in non_nullable_fields and value is None:
            raise ValidationError(f"{field} cannot be None")

    username = data.get("username")
    if username is not None and username != user.username:
        existing = await get_user_by_username(session, username)
        if existing is not None and existing.id != user_id:
            raise ConflictError("username already exists")

    if username is not None and username != user.username:
        await _audit(
            session,
            actor,
            action="rename_user",
            resource_type="user",
            resource_id=str(user_id),
            details={"old_username": user.username, "new_username": username},
        )

    for field, value in data.items():
        setattr(user, field, value)
    user.updated_at = datetime.now(UTC)
    session.add(user)
    await session.commit()
    await session.refresh(user)
    return user


async def delete_user(session: AsyncSession, user_id: int) -> None:
    await delete_user_uncommitted(session, user_id)
    await session.commit()


async def delete_user_uncommitted(session: AsyncSession, user_id: int) -> None:
    user = await get_user(session, user_id)

    await session.delete(user)


# Label operations


async def _ensure_user_exists(session: AsyncSession, user_id: int) -> User:
    return await get_user(session, user_id)


async def _ensure_label_for_user(session: AsyncSession, user_id: int, label_id: str) -> Label:
    label = await session.get(Label, label_id)
    if label is None or label.user_id != user_id or label.deleted_at is not None:
        raise NotFoundError("label not found")
    return label


async def create_label(
    session: AsyncSession, user_id: int, payload: LabelCreate, *, actor: AuditActor | None = None
) -> Label:
    await _ensure_user_exists(session, user_id)
    result = await session.execute(
        select(Label).where(
            Label.user_id == user_id,
            Label.name == payload.name,
            Label.deleted_at.is_(None),
        )
    )
    if result.scalar_one_or_none() is not None:
        raise ConflictError("label name must be unique per user")

    label = Label(user_id=user_id, **payload.model_dump())
    session.add(label)
    await session.flush()
    await _audit(session, actor, action="create_label", resource_type="label", resource_id=label.id)
    await session.commit()
    await session.refresh(label)
    await notify_sync_changed(user_id)
    return label


async def get_label(session: AsyncSession, user_id: int, label_id: str) -> Label:
    """Get a label scoped to a specific user to prevent cross-user access."""
    return await _ensure_label_for_user(session, user_id, label_id)


async def list_labels_for_user(session: AsyncSession, user_id: int) -> list[Label]:
    result = await session.execute(
        select(Label)
        .where(
            Label.user_id == user_id,
            Label.deleted_at.is_(None),
        )
        .order_by(Label.created_at.desc())
    )
    return list(result.scalars().all())


async def update_label(
    session: AsyncSession,
    user_id: int,
    label_id: str,
    payload: LabelUpdate,
    *,
    actor: AuditActor | None = None,
) -> Label:
    label = await _ensure_label_for_user(session, user_id, label_id)

    data = payload.model_dump(exclude_unset=True)
    if "name" in data:
        dup_result = await session.execute(
            select(Label).where(
                Label.user_id == user_id,
                Label.name == data["name"],
                Label.id != label_id,
                Label.deleted_at.is_(None),
            )
        )
        if dup_result.scalar_one_or_none() is not None:
            raise ConflictError("label name must be unique per user")

    for field, value in data.items():
        setattr(label, field, value)
    # Bump the LWW timestamp so a later sync push carrying stale data cannot
    # silently overwrite this edit (conflict detection compares client_updated_at).
    label.client_updated_at = datetime.now(UTC)
    session.add(label)
    await _audit(session, actor, action="update_label", resource_type="label", resource_id=label_id)
    await session.commit()
    await session.refresh(label)
    await notify_sync_changed(user_id)
    return label


async def delete_label(session: AsyncSession, user_id: int, label_id: str, *, actor: AuditActor | None = None) -> None:
    label = await _ensure_label_for_user(session, user_id, label_id)

    task_count = await session.scalar(
        select(sql_func.count())
        .select_from(TimeTrackingTask)
        .where(TimeTrackingTask.label_id == label_id, TimeTrackingTask.deleted_at.is_(None))
    )
    template_count = await session.scalar(
        select(sql_func.count())
        .select_from(TimeTrackingTemplate)
        .where(TimeTrackingTemplate.label_id == label_id, TimeTrackingTemplate.deleted_at.is_(None))
    )
    gantt_task_count = await session.scalar(
        select(sql_func.count())
        .select_from(GanttTask)
        .where(GanttTask.label_id == label_id, GanttTask.deleted_at.is_(None))
    )
    if task_count or template_count or gantt_task_count:
        raise ConflictError("label is in use by tasks, templates, or gantt tasks and cannot be deleted")

    now = datetime.now(UTC)
    label.deleted_at = now
    label.client_updated_at = now
    session.add(label)
    await _audit(session, actor, action="delete_label", resource_type="label", resource_id=label_id)
    await session.commit()
    await notify_sync_changed(user_id)


# Task operations


async def require_task_label(session: AsyncSession, user_id: int, label_id: str | None) -> str:
    if not label_id or not label_id.strip():
        raise TaskValidationError(ErrorCode.LABEL_REQUIRED, "A label is required")
    try:
        await _ensure_label_for_user(session, user_id, label_id)
    except NotFoundError:
        raise TaskValidationError(ErrorCode.LABEL_REQUIRED, "Choose an existing label") from None
    return label_id


async def _validate_task_label_reference(session: AsyncSession, user_id: int, label_id: str | None) -> None:
    if label_id is None:
        return
    await _ensure_label_for_user(session, user_id, label_id)


async def _validate_task_gantt_reference(session: AsyncSession, user_id: int, gantt_task_id: str | None) -> None:
    if gantt_task_id is None:
        return
    gantt_task = await session.get(GanttTask, gantt_task_id)
    if gantt_task is None or gantt_task.user_id != user_id or gantt_task.deleted_at is not None:
        raise NotFoundError("gantt task not found")


async def create_task(
    session: AsyncSession, user_id: int, payload: TaskCreate, *, actor: AuditActor | None = None
) -> TimeTrackingTask:
    await _ensure_user_exists(session, user_id)
    await lock_task_writes(session, user_id)
    await require_task_label(session, user_id, payload.label_id)
    await _validate_task_gantt_reference(session, user_id, payload.gantt_task_id)

    if payload.stop_time is None and await get_running_task(session, user_id) is not None:
        raise ConflictError("only one running task is allowed per user")
    await validate_task(session, user_id, payload.text, payload.start_time, payload.stop_time)

    task = TimeTrackingTask(user_id=user_id, **payload.model_dump())
    session.add(task)
    await session.flush()
    await _audit(session, actor, action="create_task", resource_type="time_tracking_task", resource_id=task.id)
    await session.commit()
    await session.refresh(task)
    await notify_sync_changed(user_id)
    if task.stop_time is not None and task.start_time > datetime.now(UTC):
        # Deferred import: app.services.fcm_wake_service -> fcm_device_token_service
        # imports NotFoundError from this module, so a top-level import here would cycle.
        from app.services.fcm_wake_service import send_fcm_wake_ping

        await send_fcm_wake_ping(session, user_id)
    return task


async def get_task(session: AsyncSession, user_id: int, task_id: str) -> TimeTrackingTask:
    """Get a task scoped to a specific user to prevent cross-user access."""
    task = await session.get(TimeTrackingTask, task_id)
    if task is None or task.user_id != user_id or task.deleted_at is not None:
        raise NotFoundError("task not found")
    return task


async def list_tasks(
    session: AsyncSession,
    *,
    user_id: int,
    start_date: datetime | None = None,
    end_date: datetime | None = None,
    label_id: str | None = None,
    gantt_task_id: str | None = None,
) -> list[TimeTrackingTask]:
    statement = select(TimeTrackingTask).where(
        TimeTrackingTask.user_id == user_id,
        TimeTrackingTask.deleted_at.is_(None),
    )
    if start_date is not None:
        statement = statement.where(TimeTrackingTask.start_time >= start_date)
    if end_date is not None:
        statement = statement.where(TimeTrackingTask.start_time <= end_date)
    if label_id is not None:
        statement = statement.where(TimeTrackingTask.label_id == label_id)
    if gantt_task_id is not None:
        statement = statement.where(TimeTrackingTask.gantt_task_id == gantt_task_id)

    result = await session.execute(statement.order_by(TimeTrackingTask.start_time.desc()))
    return list(result.scalars().all())


async def get_running_task(session: AsyncSession, user_id: int) -> TimeTrackingTask | None:
    """Return the user's running task.

    Only one running task per user is meant to exist, but the sync push path
    historically didn't enforce that, so some accounts already have more than
    one `stop_time IS NULL` row. Order by `start_time` and take the most
    recent instead of `scalar_one_or_none()` so a pre-existing inconsistency
    degrades to "shows the most recent one" rather than a hard 500.
    """
    result = await session.execute(
        select(TimeTrackingTask)
        .where(
            TimeTrackingTask.user_id == user_id,
            TimeTrackingTask.stop_time.is_(None),
            TimeTrackingTask.deleted_at.is_(None),
        )
        .order_by(TimeTrackingTask.start_time.desc())
    )
    return result.scalars().first()


async def get_next_planned_task(session: AsyncSession, user_id: int) -> TimeTrackingTask | None:
    """Return the soonest-starting "planned" task -- stop_time already set (not a running
    timer), start_time still ahead of now. Mirrors the frontend's `isPlanned` check in
    DailyTaskList.tsx and Android's `nextPlannedTask` (PlannedTaskReminderReconciler.kt).
    """
    now = datetime.now(UTC)
    result = await session.execute(
        select(TimeTrackingTask)
        .where(
            TimeTrackingTask.user_id == user_id,
            TimeTrackingTask.stop_time.is_not(None),
            TimeTrackingTask.deleted_at.is_(None),
            TimeTrackingTask.start_time > now,
        )
        .order_by(TimeTrackingTask.start_time.asc())
        .limit(1)
    )
    return result.scalars().first()


async def update_task(
    session: AsyncSession,
    user_id: int,
    task_id: str,
    payload: TaskUpdate,
    *,
    actor: AuditActor | None = None,
) -> TimeTrackingTask:
    await lock_task_writes(session, user_id)
    task = await get_task(session, user_id, task_id)
    was_planned_and_upcoming = task.stop_time is not None and task.start_time > datetime.now(UTC)

    data = payload.model_dump(exclude_unset=True)
    await require_task_label(session, user_id, data.get("label_id", task.label_id))
    if "gantt_task_id" in data:
        await _validate_task_gantt_reference(session, user_id, data["gantt_task_id"])

    candidate_start_time = data.get("start_time", task.start_time)
    candidate_stop_time = data.get("stop_time", task.stop_time)
    candidate_text = data.get("text", task.text)
    interval_changed = (candidate_start_time, candidate_stop_time) != (task.start_time, task.stop_time)
    if interval_changed and candidate_stop_time is None:
        running = await get_running_task(session, user_id)
        if running is not None and running.id != task_id:
            raise ConflictError("only one running task is allowed per user")
    await validate_task(
        session,
        user_id,
        candidate_text,
        candidate_start_time,
        candidate_stop_time,
        exclude_id=task_id,
        validate_text=candidate_text != task.text,
        validate_interval=interval_changed,
    )

    # Computed before the setattr loop below overwrites task.start_time with the new value.
    start_time_changed = "start_time" in data and as_utc(candidate_start_time) != as_utc(task.start_time)

    for field, value in data.items():
        setattr(task, field, value)
    if start_time_changed:
        # A genuine reschedule needs a fresh reminder window -- otherwise a task pushed
        # back out into the future would stay silently marked as already reminded. Only
        # reset on an actual change: a client resending the same start_time alongside an
        # unrelated edit must not requeue an already-sent reminder into a duplicate.
        # Both markers must be cleared together: leaving a stale reminder_completed_at
        # from the previous reminder would make _release_stale_claims think this new
        # claim is already confirmed, permanently hiding a crash during the new attempt.
        task.reminder_sent_at = None
        task.reminder_completed_at = None
    # Bump the LWW timestamp so a later sync push carrying stale data cannot
    # silently overwrite this edit (conflict detection compares client_updated_at).
    task.client_updated_at = datetime.now(UTC)
    session.add(task)
    await _audit(session, actor, action="update_task", resource_type="time_tracking_task", resource_id=task_id)
    await session.commit()
    await session.refresh(task)
    await notify_sync_changed(user_id)
    is_planned_and_upcoming = task.stop_time is not None and task.start_time > datetime.now(UTC)
    if ("start_time" in data or "stop_time" in data) and (was_planned_and_upcoming or is_planned_and_upcoming):
        # Wake on either direction of the transition: becoming planned-and-upcoming (a device
        # needs to arm a new alarm) or leaving it (a device needs to cancel a stale one it may
        # already have armed -- e.g. clearing stop_time or moving start_time into the past).
        from app.services.fcm_wake_service import send_fcm_wake_ping

        await send_fcm_wake_ping(session, user_id)
    return task


async def stop_task(
    session: AsyncSession,
    user_id: int,
    task_id: str,
    stop_time: datetime,
    *,
    actor: AuditActor | None = None,
) -> TimeTrackingTask:
    """Stop a running task; one that already has a stop time is returned unchanged.

    The check and the write share the task lock, so of two devices stopping the same timer the first one counts.
    """
    await lock_task_writes(session, user_id)
    task = await get_task(session, user_id, task_id)
    if task.stop_time is not None:
        return task
    return await update_task(session, user_id, task_id, TaskUpdate(stop_time=stop_time), actor=actor)


async def stop_running_task(
    session: AsyncSession,
    user_id: int,
    stop_time: datetime,
    *,
    actor: AuditActor | None = None,
) -> TimeTrackingTask | None:
    """Stop the user's running task, or return None when there is none.

    The lookup happens under the task lock: a task found before it could be stopped by another device
    in the meantime, and stopping it again would overwrite that stop time.
    """
    await lock_task_writes(session, user_id)
    running = await get_running_task(session, user_id)
    if running is None:
        return None
    return await update_task(session, user_id, running.id, TaskUpdate(stop_time=stop_time), actor=actor)


async def delete_task(session: AsyncSession, user_id: int, task_id: str, *, actor: AuditActor | None = None) -> None:
    task = await get_task(session, user_id, task_id)
    was_planned_and_upcoming = task.stop_time is not None and task.start_time > datetime.now(UTC)
    now = datetime.now(UTC)
    task.deleted_at = now
    task.client_updated_at = now
    session.add(task)
    await _audit(session, actor, action="delete_task", resource_type="time_tracking_task", resource_id=task_id)
    await session.commit()
    await notify_sync_changed(user_id)
    if was_planned_and_upcoming:
        # Deleting a task Android may have already scheduled a local reminder alarm for needs the
        # same wake-ping as creating/rescheduling one -- otherwise a device that's closed keeps a
        # stale alarm armed for a task that no longer exists until it's next opened.
        from app.services.fcm_wake_service import send_fcm_wake_ping

        await send_fcm_wake_ping(session, user_id)


# Template operations


async def create_template(session: AsyncSession, user_id: int, payload: TemplateCreate) -> TimeTrackingTemplate:
    await _ensure_user_exists(session, user_id)
    await require_task_label(session, user_id, payload.label_id)

    template = TimeTrackingTemplate(user_id=user_id, **payload.model_dump())
    session.add(template)
    await session.commit()
    await session.refresh(template)
    await notify_sync_changed(user_id)
    return template


async def get_template(session: AsyncSession, user_id: int, template_id: str) -> TimeTrackingTemplate:
    """Get a template scoped to a specific user to prevent cross-user access."""
    template = await session.get(TimeTrackingTemplate, template_id)
    if template is None or template.user_id != user_id or template.deleted_at is not None:
        raise NotFoundError("template not found")
    return template


async def list_templates_for_user(session: AsyncSession, user_id: int) -> list[TimeTrackingTemplate]:
    result = await session.execute(
        select(TimeTrackingTemplate)
        .where(
            TimeTrackingTemplate.user_id == user_id,
            TimeTrackingTemplate.deleted_at.is_(None),
        )
        .order_by(TimeTrackingTemplate.created_at.desc())
    )
    return list(result.scalars().all())


async def update_template(
    session: AsyncSession, user_id: int, template_id: str, payload: TemplateUpdate
) -> TimeTrackingTemplate:
    template = await get_template(session, user_id, template_id)

    data = payload.model_dump(exclude_unset=True)
    await require_task_label(session, user_id, data.get("label_id", template.label_id))

    for field, value in data.items():
        setattr(template, field, value)
    # Bump the LWW timestamp so a later sync push carrying stale data cannot
    # silently overwrite this edit (conflict detection compares client_updated_at).
    template.client_updated_at = datetime.now(UTC)
    session.add(template)
    await session.commit()
    await session.refresh(template)
    await notify_sync_changed(user_id)
    return template


async def delete_template(session: AsyncSession, user_id: int, template_id: str) -> None:
    template = await get_template(session, user_id, template_id)
    now = datetime.now(UTC)
    template.deleted_at = now
    template.client_updated_at = now
    session.add(template)
    await session.commit()
    await notify_sync_changed(user_id)


# Work location operations


async def create_or_update_work_location(
    session: AsyncSession, user_id: int, payload: WorkLocationCreate, *, actor: AuditActor | None = None
) -> WorkLocation:
    await _ensure_user_exists(session, user_id)

    # The unique index on (user_id, date) is partial (active rows only), so
    # multiple soft-deleted rows are legal at the schema level.  Pick the
    # active row if one exists, otherwise the most recently updated tombstone,
    # instead of scalar_one_or_none() which would raise on duplicates.
    result = await session.execute(
        select(WorkLocation)
        .where(WorkLocation.user_id == user_id, WorkLocation.date == payload.date)
        .order_by(WorkLocation.deleted_at.is_(None).desc(), WorkLocation.updated_at.desc())
        .limit(1)
    )
    location = result.scalars().first()
    created = location is None or location.deleted_at is not None
    if location is None:
        location = WorkLocation(user_id=user_id, **payload.model_dump())
    else:
        for field, value in payload.model_dump().items():
            setattr(location, field, value)
        location.deleted_at = None
        location.client_updated_at = datetime.now(UTC)

    session.add(location)
    await _audit(
        session,
        actor,
        action="create_work_location" if created else "update_work_location",
        resource_type="work_location",
        resource_id=payload.date.isoformat(),
    )
    await session.commit()
    await session.refresh(location)
    await notify_sync_changed(user_id)
    return location


async def get_work_location(session: AsyncSession, user_id: int, value_date: date) -> WorkLocation:
    result = await session.execute(
        select(WorkLocation).where(
            WorkLocation.user_id == user_id,
            WorkLocation.date == value_date,
            WorkLocation.deleted_at.is_(None),
        )
    )
    location = result.scalar_one_or_none()
    if location is None:
        raise NotFoundError("work location not found")
    return location


async def list_work_locations(
    session: AsyncSession,
    *,
    user_id: int,
    start_date: date | None = None,
    end_date: date | None = None,
) -> list[WorkLocation]:
    statement = select(WorkLocation).where(
        WorkLocation.user_id == user_id,
        WorkLocation.deleted_at.is_(None),
    )
    if start_date is not None:
        statement = statement.where(WorkLocation.date >= start_date)
    if end_date is not None:
        statement = statement.where(WorkLocation.date <= end_date)

    result = await session.execute(statement.order_by(WorkLocation.date))
    return list(result.scalars().all())


async def update_work_location(
    session: AsyncSession,
    user_id: int,
    value_date: date,
    payload: WorkLocationUpdate,
    *,
    actor: AuditActor | None = None,
) -> WorkLocation:
    location = await get_work_location(session, user_id, value_date)
    data = payload.model_dump(exclude_unset=True)
    if "country_code" in data and data["country_code"] is None:
        raise ValidationError("country_code cannot be None")

    for field, value in data.items():
        setattr(location, field, value)
    # Bump the LWW timestamp so a later sync push carrying stale data cannot
    # silently overwrite this edit (conflict detection compares client_updated_at).
    location.client_updated_at = datetime.now(UTC)
    session.add(location)
    await _audit(
        session,
        actor,
        action="update_work_location",
        resource_type="work_location",
        resource_id=value_date.isoformat(),
    )
    await session.commit()
    await session.refresh(location)
    await notify_sync_changed(user_id)
    return location


async def delete_work_location(
    session: AsyncSession, user_id: int, value_date: date, *, actor: AuditActor | None = None
) -> None:
    location = await get_work_location(session, user_id, value_date)
    now = datetime.now(UTC)
    location.deleted_at = now
    location.client_updated_at = now
    session.add(location)
    await _audit(
        session,
        actor,
        action="delete_work_location",
        resource_type="work_location",
        resource_id=value_date.isoformat(),
    )
    await session.commit()
    await notify_sync_changed(user_id)


# Gantt task operations


async def validate_gantt_dependencies(session: AsyncSession, user_id: int, task_id: str, targets: list[str]) -> None:
    """Validate the changed edges only; tolerate unrelated legacy corruption."""
    rows = (
        await session.scalars(select(GanttTask).where(GanttTask.user_id == user_id, GanttTask.deleted_at.is_(None)))
    ).all()
    graph = {row.id: row.dependency_ids for row in rows}
    validate_gantt_dependency_graph(graph, task_id, targets)


def validate_gantt_dependency_graph(graph: dict[str, list[str]], task_id: str, targets: list[str]) -> None:
    if task_id in targets:
        raise TaskValidationError(ErrorCode.GANTT_DEPENDENCY_SELF, "task cannot depend on itself")
    if any(target not in graph for target in targets):
        raise TaskValidationError(ErrorCode.GANTT_DEPENDENCY_UNKNOWN, "dependency target is unavailable")
    pending = list(targets)
    visited: set[str] = set()
    while pending:
        current = pending.pop()
        if current == task_id:
            raise TaskValidationError(ErrorCode.GANTT_DEPENDENCY_CYCLE, "dependencies create a cycle")
        if current not in visited:
            visited.add(current)
            pending.extend(graph.get(current, []))


async def remove_gantt_references(session: AsyncSession, user_id: int, task_id: str, now: datetime) -> None:
    rows = (
        await session.scalars(select(GanttTask).where(GanttTask.user_id == user_id, GanttTask.deleted_at.is_(None)))
    ).all()
    for row in rows:
        if task_id in row.dependency_ids:
            row.dependency_ids = [value for value in row.dependency_ids if value != task_id]
            row.client_updated_at = now
            row.updated_at = now
            session.add(row)


async def create_gantt_task(
    session: AsyncSession, user_id: int, payload: GanttTaskCreate, *, actor: AuditActor | None = None
) -> GanttTask:
    await _ensure_user_exists(session, user_id)
    await _validate_task_label_reference(session, user_id, payload.label_id)
    if payload.end_date < payload.start_date:
        raise ValidationError("end_date cannot be earlier than start_date")

    await lock_task_writes(session, user_id)
    targets = parse_dependency_ids(payload.dependencies)
    await validate_gantt_dependencies(session, user_id, "", targets)
    task = GanttTask(user_id=user_id, dependency_ids=targets, **payload.model_dump(exclude={"dependencies"}))
    session.add(task)
    await session.flush()
    await _audit(session, actor, action="create_gantt_task", resource_type="gantt_task", resource_id=task.id)
    await session.commit()
    await session.refresh(task)
    await notify_sync_changed(user_id)
    return task


async def get_gantt_task(session: AsyncSession, user_id: int, task_id: str) -> GanttTask:
    task = await session.get(GanttTask, task_id)
    if task is None or task.user_id != user_id or task.deleted_at is not None:
        raise NotFoundError("gantt task not found")
    return task


@overload
async def list_gantt_tasks(session: AsyncSession, *, user_id: int) -> list[GanttTask]: ...


@overload
async def list_gantt_tasks(
    session: AsyncSession, *, user_id: int, active_on: date | None, limit: int
) -> tuple[list[GanttTask], int]: ...


@overload
async def list_gantt_tasks(
    session: AsyncSession, *, user_id: int, active_on: date | None = None, limit: int | None = None
) -> list[GanttTask] | tuple[list[GanttTask], int]: ...


async def list_gantt_tasks(
    session: AsyncSession, *, user_id: int, active_on: date | None = None, limit: int | None = None
) -> tuple[list[GanttTask], int] | list[GanttTask]:
    # Deterministic ordering and bounded retrieval; active_on filtering in DB
    base_where = [GanttTask.user_id == user_id, GanttTask.deleted_at.is_(None)]
    if active_on is not None:
        base_where.extend([GanttTask.start_date <= active_on, GanttTask.end_date >= active_on])
    # Count query for truncated flag
    if active_on is not None or limit is not None:
        from sqlalchemy import func

        count_stmt = select(func.count()).select_from(GanttTask).where(*base_where)
        count_result = await session.execute(count_stmt)
        total = int(count_result.scalar() or 0)
        stmt = select(GanttTask).where(*base_where).order_by(GanttTask.start_date, GanttTask.id)
        if limit is not None:
            stmt = stmt.limit(limit)
        result = await session.execute(stmt)
        tasks = list(result.scalars().all())
        # If caller expects new tuple signature (active_on/limit supplied), return tuple
        if active_on is not None or limit is not None:
            return tasks, total
        return tasks
    result = await session.execute(select(GanttTask).where(*base_where).order_by(GanttTask.start_date, GanttTask.id))
    tasks = list(result.scalars().all())
    return tasks


async def update_gantt_task(
    session: AsyncSession,
    user_id: int,
    task_id: str,
    payload: GanttTaskUpdate,
    *,
    actor: AuditActor | None = None,
) -> GanttTask:
    await lock_task_writes(session, user_id)
    task = await get_gantt_task(session, user_id, task_id)

    data = payload.model_dump(exclude_unset=True)
    if "label_id" in data:
        await _validate_task_label_reference(session, user_id, data["label_id"])
    candidate_start = data.get("start_date", task.start_date)
    candidate_end = data.get("end_date", task.end_date)
    if candidate_end < candidate_start:
        raise ValidationError("end_date cannot be earlier than start_date")

    if "dependencies" in data:
        targets = parse_dependency_ids(data.pop("dependencies"))
        if targets != task.dependency_ids:
            await validate_gantt_dependencies(session, user_id, task_id, targets)
            task.dependency_ids = targets
    for field, value in data.items():
        setattr(task, field, value)
    # Bump the LWW timestamp so a later sync push carrying stale data cannot
    # silently overwrite this edit (conflict detection compares client_updated_at).
    task.client_updated_at = datetime.now(UTC)
    session.add(task)
    await _audit(session, actor, action="update_gantt_task", resource_type="gantt_task", resource_id=task_id)
    await session.commit()
    await session.refresh(task)
    await notify_sync_changed(user_id)
    return task


async def delete_gantt_task(
    session: AsyncSession, user_id: int, task_id: str, *, actor: AuditActor | None = None
) -> None:
    await lock_task_writes(session, user_id)
    task = await get_gantt_task(session, user_id, task_id)
    now = datetime.now(UTC)
    await remove_gantt_references(session, user_id, task_id, now)
    task.deleted_at = now
    task.client_updated_at = now
    session.add(task)
    await session.execute(
        update(TimeTrackingTask)
        .where(TimeTrackingTask.gantt_task_id == task.id)
        .values(gantt_task_id=None, client_updated_at=now, updated_at=now)
    )
    await _audit(session, actor, action="delete_gantt_task", resource_type="gantt_task", resource_id=task_id)
    await session.commit()
    await notify_sync_changed(user_id)


# User preferences operations


async def get_user_preferences(session: AsyncSession, user_id: int) -> UserPreferences | None:
    """Return the user's preferences row, or None if not yet set."""
    return await session.get(UserPreferences, user_id)


async def upsert_user_preferences(
    session: AsyncSession, user_id: int, payload: UserPreferencesWrite
) -> UserPreferences:
    """Create or update the user's preferences row.

    Last-write-wins: if a row already exists, the payload is accepted only when
    ``payload.client_updated_at`` is strictly newer than the stored
    ``client_updated_at``. Returns the current stored row (possibly unchanged).
    """
    candidate_client_updated_at = as_utc(payload.client_updated_at)
    now = datetime.now(UTC)

    data = payload.data
    if isinstance(data, AccountPreferences):
        data = data.model_copy(update={"updated_at": candidate_client_updated_at}).model_dump(mode="json")
    statement = pg_insert(UserPreferences).values(
        user_id=user_id,
        data=data,
        client_updated_at=candidate_client_updated_at,
        updated_at=now,
    )
    statement = statement.on_conflict_do_update(
        index_elements=["user_id"],
        set_={
            "data": statement.excluded.data,
            "client_updated_at": statement.excluded.client_updated_at,
            "updated_at": statement.excluded.updated_at,
        },
        where=statement.excluded.client_updated_at > UserPreferences.client_updated_at,
    ).returning(UserPreferences)

    result = await session.execute(statement)
    prefs = result.scalar_one_or_none()
    if prefs is None:
        prefs = await session.get(UserPreferences, user_id)
        if prefs is None:
            raise RuntimeError("user preferences upsert failed to return or load a row")

    await session.commit()
    await notify_sync_changed(user_id)
    return prefs


# Time-off entry operations


def apply_time_off_shape(
    entry: TimeOffEntry,
    *,
    kind: str,
    value_date: date | None,
    start_date: date | None,
    end_date: date | None,
    weekday: int | None,
) -> None:
    entry.entry_kind = kind
    entry.date = value_date if kind == "date" else None
    entry.start_date = start_date if kind == "range" else None
    entry.end_date = end_date if kind == "range" else None
    entry.weekday = weekday if kind == "weekly" else None


async def get_time_off_entry(session: AsyncSession, user_id: int, entry_id: str) -> TimeOffEntry:
    result = await session.execute(
        select(TimeOffEntry).where(
            TimeOffEntry.user_id == user_id,
            TimeOffEntry.entry_id == entry_id,
            TimeOffEntry.deleted_at.is_(None),
        )
    )
    entry = result.scalar_one_or_none()
    if entry is None:
        raise NotFoundError("time off entry not found")
    return entry


async def list_time_off_entries(
    session: AsyncSession,
    *,
    user_id: int,
    start_date: date | None = None,
    end_date: date | None = None,
) -> list[TimeOffEntry]:
    statement = select(TimeOffEntry).where(
        TimeOffEntry.user_id == user_id,
        TimeOffEntry.deleted_at.is_(None),
    )
    if start_date is not None:
        # Weekly entries (all date fields NULL) are always included — they recur every week.
        # For date entries: COALESCE(date, end_date) = date → include if date >= start_date.
        # For range entries: COALESCE(date, end_date) = end_date → include if the range ends
        # on or after the filter start (catches ranges that started before the window).
        statement = statement.where(
            or_(
                TimeOffEntry.entry_kind == "weekly",
                sql_func.coalesce(TimeOffEntry.date, TimeOffEntry.end_date) >= start_date,
            )
        )
    if end_date is not None:
        # For date entries: COALESCE(date, start_date) = date → include if date <= end_date.
        # For range entries: COALESCE(date, start_date) = start_date → include if the range
        # starts on or before the filter end (catches ranges that end after the window).
        statement = statement.where(
            or_(
                TimeOffEntry.entry_kind == "weekly",
                sql_func.coalesce(TimeOffEntry.date, TimeOffEntry.start_date) <= end_date,
            )
        )

    result = await session.execute(
        statement.order_by(
            sql_func.coalesce(TimeOffEntry.date, TimeOffEntry.start_date).nulls_last(),
            TimeOffEntry.weekday,
            TimeOffEntry.entry_id,
        )
    )
    return list(result.scalars().all())


async def create_or_update_time_off_entry(
    session: AsyncSession,
    user_id: int,
    payload: TimeOffEntryCreate,
    *,
    actor: AuditActor | None = None,
) -> tuple[TimeOffEntry, bool]:
    """Upsert a time-off entry for (user_id, entry_id).

    The unique index on (user_id, entry_id) has no partial filter, so a
    soft-deleted row with the same entry_id blocks re-insertion of a fresh row.
    This function always *restores* an existing row (including soft-deleted ones)
    rather than inserting a new one, which keeps the constraint satisfied and
    ensures deletion history is preserved.

    Returns ``(entry, created)`` where ``created`` is True only when a brand-new
    row was inserted (i.e. no prior row — active or soft-deleted — existed for
    this entry_id).
    """
    note = normalize_time_off_note(payload.note)
    entry_id = payload.entry_id or str(uuid4())
    result = await session.execute(
        select(TimeOffEntry).where(
            TimeOffEntry.user_id == user_id,
            TimeOffEntry.entry_id == entry_id,
        )
    )
    existing = result.scalar_one_or_none()

    if existing is None:
        entry = TimeOffEntry(
            entry_id=entry_id,
            user_id=user_id,
            entry_type=payload.entry_type,
            entry_flag=payload.entry_flag,
            note=note,
        )
        apply_time_off_shape(
            entry,
            kind=payload.entry_kind,
            value_date=payload.date,
            start_date=payload.start_date,
            end_date=payload.end_date,
            weekday=payload.weekday,
        )
        created = True
    else:
        entry = existing
        apply_time_off_shape(
            entry,
            kind=payload.entry_kind,
            value_date=payload.date,
            start_date=payload.start_date,
            end_date=payload.end_date,
            weekday=payload.weekday,
        )
        entry.entry_type = payload.entry_type
        entry.entry_flag = payload.entry_flag
        entry.note = note
        entry.deleted_at = None
        now = datetime.now(UTC)
        entry.updated_at = now
        entry.client_updated_at = now
        created = False

    session.add(entry)
    audit_action = "create_time_off_entry" if created else "update_time_off_entry"
    await _audit(session, actor, action=audit_action, resource_type="time_off_entry", resource_id=entry_id)
    try:
        await session.commit()
    except IntegrityError:
        await session.rollback()
        result = await session.execute(
            select(TimeOffEntry).where(
                TimeOffEntry.user_id == user_id,
                TimeOffEntry.entry_id == entry_id,
            )
        )
        entry = result.scalar_one_or_none()
        if entry is None:
            raise
        # A concurrent request won the INSERT race; apply our payload to that row.
        apply_time_off_shape(
            entry,
            kind=payload.entry_kind,
            value_date=payload.date,
            start_date=payload.start_date,
            end_date=payload.end_date,
            weekday=payload.weekday,
        )
        entry.entry_type = payload.entry_type
        entry.entry_flag = payload.entry_flag
        entry.note = note
        entry.deleted_at = None
        now = datetime.now(UTC)
        entry.updated_at = now
        entry.client_updated_at = now
        session.add(entry)
        created = False
        # The rollback above discarded the audit entry staged before the
        # failed commit — re-stage it against the now-clean session before
        # retrying, using the corrected action (a concurrent insert winning
        # means this attempt is always an update, never a create).
        await _audit(
            session, actor, action="update_time_off_entry", resource_type="time_off_entry", resource_id=entry_id
        )
        await session.commit()
    await session.refresh(entry)
    await notify_sync_changed(user_id)
    return entry, created


async def update_time_off_entry(
    session: AsyncSession,
    user_id: int,
    entry_id: str,
    payload: TimeOffEntryUpdate,
    *,
    actor: AuditActor | None = None,
) -> TimeOffEntry:
    entry = await get_time_off_entry(session, user_id, entry_id)
    data = payload.model_dump(exclude_unset=True)
    if "note" in data:
        data["note"] = normalize_time_off_note(data["note"])
    non_nullable_fields = _get_non_nullable_model_fields(TimeOffEntry)
    for field, value in data.items():
        if field in non_nullable_fields and value is None:
            raise ValidationError(f"{field} cannot be None")
    if "entry_kind" in data:
        apply_time_off_shape(
            entry,
            kind=data["entry_kind"],
            value_date=data.get("date"),
            start_date=data.get("start_date"),
            end_date=data.get("end_date"),
            weekday=data.get("weekday"),
        )
        data = {
            field: value
            for field, value in data.items()
            if field not in {"entry_kind", "date", "start_date", "end_date", "weekday"}
        }
    for field, value in data.items():
        setattr(entry, field, value)
    now = datetime.now(UTC)
    entry.updated_at = now
    # Bump the LWW timestamp so a later sync push carrying stale data cannot
    # silently overwrite this edit (conflict detection compares client_updated_at).
    entry.client_updated_at = now
    session.add(entry)
    await _audit(session, actor, action="update_time_off_entry", resource_type="time_off_entry", resource_id=entry_id)
    await session.commit()
    await session.refresh(entry)
    await notify_sync_changed(user_id)
    return entry


async def delete_time_off_entry(
    session: AsyncSession, user_id: int, entry_id: str, *, actor: AuditActor | None = None
) -> None:
    """Soft-delete a time-off entry so deletions sync to other devices."""
    entry = await get_time_off_entry(session, user_id, entry_id)
    now = datetime.now(UTC)
    entry.deleted_at = now
    entry.updated_at = now
    entry.client_updated_at = now
    session.add(entry)
    await _audit(session, actor, action="delete_time_off_entry", resource_type="time_off_entry", resource_id=entry_id)
    await session.commit()
    await notify_sync_changed(user_id)
