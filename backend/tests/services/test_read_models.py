"""Tests for authenticated reusable read-model endpoints."""

from __future__ import annotations

from collections.abc import Callable

from fastapi.testclient import TestClient

from tests.conftest import utc_timestamp_offset as _ts


def _seed_work_context(
    db_client: TestClient,
    headers: dict[str, str],
    *,
    schedule_type: str | None,
    team_number: int | None,
    enable_time_off: bool = True,
) -> None:
    payload: dict[str, object] = {
        "settings": {
            "enableTimeOff": enable_time_off,
        }
    }
    if schedule_type is not None:
        payload["scheduleType"] = schedule_type
    if team_number is not None:
        payload["myTeam"] = team_number

    response = db_client.put(
        "/api/preferences",
        json={"data": payload, "client_updated_at": _ts()},
        headers=headers,
    )
    assert response.status_code == 200, response.text


def test_dashboard_requires_auth(db_client: TestClient) -> None:
    response = db_client.get("/api/read-models/dashboard")
    assert response.status_code == 401


def test_dashboard_returns_reusable_read_models(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    user_id = create_user_factory(db_client, admin_headers, "read-model-user")
    headers = auth_headers(user_id)

    _seed_work_context(db_client, headers, schedule_type="5-shift", team_number=1)

    first_time_off = db_client.post(
        "/api/time-off",
        json={
            "entry_id": "summer-trip",
            "entry_kind": "date",
            "date": "2025-07-20",
            "entry_type": "vacation",
            "entry_flag": "full_day",
            "note": "Summer trip",
        },
        headers=headers,
    )
    assert first_time_off.status_code == 201, first_time_off.text

    second_time_off = db_client.post(
        "/api/time-off",
        json={
            "entry_id": "training-week",
            "entry_kind": "range",
            "start_date": "2025-07-25",
            "end_date": "2025-07-28",
            "entry_type": "course",
            "entry_flag": "full_day",
            "note": "Training week",
        },
        headers=headers,
    )
    assert second_time_off.status_code == 201, second_time_off.text

    response = db_client.get(
        "/api/read-models/dashboard?as_of=2025-07-17T08:30:00Z",
        headers=headers,
    )

    assert response.status_code == 200
    body = response.json()

    assert body["identity"] == {
        "id": user_id,
        "username": "read-model-user",
        "display_name": "Read-Model-User",
        "is_admin": False,
    }
    assert body["work_context"] == {
        "schedule_type": "5-shift",
        "team_number": 1,
        "effective_team_number": 1,
        "state": "ready",
        "feature_flags": {"time_off_enabled": True},
    }
    assert body["current_status"]["current_shift"]["team_number"] == 1
    assert body["current_status"]["current_shift"]["shift"]["code"] == "M"
    assert body["current_status"]["currently_working_team"]["team_number"] == 1
    assert body["current_status"]["currently_working_team"]["is_currently_working"] is True
    assert body["next_shifts"]["items"][0]["date"] == "2025-07-18"
    assert body["next_shifts"]["items"][0]["shift"]["code"] == "L"
    assert len(body["team_status"]["items"]) == 5
    assert body["team_status"]["items"][0]["is_currently_working"] is True
    assert body["time_off_summary"]["active_items"] == []
    assert body["time_off_summary"]["total_upcoming"] == 2
    assert [item["entry_id"] for item in body["time_off_summary"]["upcoming_items"]] == [
        "summer-trip",
        "training-week",
    ]


def test_dashboard_handles_missing_work_context(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    user_id = create_user_factory(db_client, admin_headers, "read-model-empty")
    headers = auth_headers(user_id)

    _seed_work_context(db_client, headers, schedule_type=None, team_number=None)

    response = db_client.get(
        "/api/read-models/dashboard?as_of=2025-07-17T08:30:00Z",
        headers=headers,
    )

    assert response.status_code == 200
    body = response.json()
    assert body["work_context"]["state"] == "missing_work_context"
    assert body["current_status"]["current_shift"] is None
    assert body["next_shifts"]["items"] == []
    assert body["team_status"]["items"] == []


def test_delegated_pebble_token_is_limited_to_dedicated_dashboard(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    user_id = create_user_factory(db_client, admin_headers, "pebble-scope-user")
    pebble_headers = auth_headers(user_id, via_pat=True)

    pebble_dashboard = db_client.get("/api/pebble/dashboard", headers=pebble_headers)
    full_dashboard = db_client.get("/api/read-models/dashboard", headers=pebble_headers)
    regular_api = db_client.get("/api/read-models/current-status", headers=pebble_headers)

    assert pebble_dashboard.status_code == 200
    assert full_dashboard.status_code == 403
    assert regular_api.status_code == 403


def test_next_shifts_endpoint_respects_limit(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    user_id = create_user_factory(db_client, admin_headers, "read-model-limit")
    headers = auth_headers(user_id)

    _seed_work_context(db_client, headers, schedule_type="5-shift", team_number=1)

    response = db_client.get(
        "/api/read-models/next-shifts?as_of=2025-07-17T08:30:00Z&limit=2",
        headers=headers,
    )

    assert response.status_code == 200
    body = response.json()
    assert [item["date"] for item in body["items"]] == ["2025-07-18", "2025-07-19"]


def test_dashboard_rejects_unknown_timezone_with_a_code(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    user_id = create_user_factory(db_client, admin_headers, "read-model-bad-tz")

    response = db_client.get(
        "/api/read-models/dashboard?timezone=Mars/Olympus_Mons",
        headers=auth_headers(user_id),
    )

    assert response.status_code == 400
    assert response.json()["code"] == "unknown_timezone"


def test_current_working_team_uses_each_candidates_own_shift_day() -> None:
    from datetime import UTC, date, datetime

    from app.services.read_models_service import _get_current_working_team, _resolve_shift

    # 02:00 belongs to the shift day that started the evening before, so the team
    # working is the one with the night shift on 07-19, not the one starting at 23:00 on 07-20.
    as_of = datetime(2025, 7, 20, 2, 0, tzinfo=UTC)
    current = _get_current_working_team("5-shift", as_of)

    assert current is not None
    assert current.date == date(2025, 7, 19)
    assert current.shift.code == "N"
    assert _resolve_shift("5-shift", current.team_number, date(2025, 7, 19)).code == "N"


def test_shift_calendar_returns_every_day_including_days_off(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    user_id = create_user_factory(db_client, auth_headers(1, is_admin=True), "shift-calendar-user")
    headers = auth_headers(user_id)
    _seed_work_context(db_client, headers, schedule_type="5-shift", team_number=1)

    response = db_client.get(
        "/api/read-models/shifts?start_date=2025-07-16&end_date=2025-07-25",
        headers=headers,
    )

    assert response.status_code == 200, response.text
    body = response.json()
    assert body["team_number"] == 1
    assert [item["date"] for item in body["items"]] == [f"2025-07-{day}" for day in range(16, 26)]
    assert "".join(item["shift"]["code"] for item in body["items"]) == "MMLLNNOOOO"
    # A night shift is named after the day before it, as in the other read models.
    assert body["items"][4]["shift_code"] == "2529.6N"
    assert body["items"][6]["shift"]["is_working"] is False


def test_shift_calendar_is_empty_without_a_schedule(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    user_id = create_user_factory(db_client, auth_headers(1, is_admin=True), "shift-calendar-new-user")

    response = db_client.get(
        "/api/read-models/shifts?start_date=2025-07-16&end_date=2025-07-25",
        headers=auth_headers(user_id),
    )

    assert response.status_code == 200
    assert response.json() == {
        "start_date": "2025-07-16",
        "end_date": "2025-07-25",
        "team_number": None,
        "items": [],
    }


def test_shift_calendar_rejects_reversed_and_oversized_ranges(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    user_id = create_user_factory(db_client, auth_headers(1, is_admin=True), "shift-calendar-range-user")
    headers = auth_headers(user_id)

    for start, end, expected in (
        ("2025-07-16", "2025-07-15", 400),
        ("2025-01-01", "2026-02-04", 200),
        ("2025-01-01", "2026-02-05", 400),
    ):
        response = db_client.get(f"/api/read-models/shifts?start_date={start}&end_date={end}", headers=headers)
        assert response.status_code == expected, (start, end)


def test_shift_calendar_requires_auth(db_client: TestClient) -> None:
    response = db_client.get("/api/read-models/shifts?start_date=2025-07-16&end_date=2025-07-25")
    assert response.status_code == 401
