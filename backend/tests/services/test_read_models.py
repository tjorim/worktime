"""Tests for authenticated reusable read-model endpoints."""

from __future__ import annotations

from collections.abc import Callable
from typing import Any
from unittest.mock import AsyncMock

import pytest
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


def _holiday(date: str, name: str, *, nationwide: bool = True) -> dict[str, object]:
    return {"date": date, "localName": name, "name": name, "global": nationwide, "counties": None}


def _public_holidays(country: str, year: int, _session: object) -> list[dict[str, object]] | None:
    holidays = {
        "NL": [_holiday("2026-04-27", "Koningsdag")],
        "BE": [_holiday("2026-05-01", "Dag van de arbeid"), _holiday("2026-04-28", "Regional", nationwide=False)],
    }
    return [holiday for holiday in holidays[country] if str(holiday["date"]).startswith(str(year))]


@pytest.fixture()
def status_of(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> Callable[..., dict[str, Any]]:
    """Read the dashboard of a user with these settings and time off, at a local time in Brussels."""
    headers = auth_headers(create_user_factory(db_client, auth_headers(1, is_admin=True), "days-off-user"))

    def read(
        as_of: str,
        *,
        schedule_type: str = "9-5",
        office_country: str | None = "BE",
        enable_time_off: bool = True,
        time_off: list[dict[str, object]] | None = None,
    ) -> dict[str, Any]:
        settings = {"enableTimeOff": enable_time_off, "officeCountry": office_country}
        saved = db_client.put(
            "/api/preferences",
            json={
                "data": {"scheduleType": schedule_type, "myTeam": 1, "settings": settings},
                "client_updated_at": _ts(),
            },
            headers=headers,
        )
        assert saved.status_code == 200, saved.text
        for index, entry in enumerate(time_off or []):
            created = db_client.post("/api/time-off", json={"entry_id": f"entry-{index}", **entry}, headers=headers)
            assert created.status_code == 201, created.text
        response = db_client.get(
            "/api/read-models/dashboard",
            params={"as_of": as_of, "timezone": "Europe/Brussels"},
            headers=headers,
        )
        assert response.status_code == 200, response.text
        return response.json()

    return read


def _next_date(dashboard: dict[str, Any]) -> str:
    return dashboard["next_shifts"]["items"][0]["date"]


def test_a_public_holiday_of_the_office_country_is_a_day_off(
    status_of: Callable[..., dict[str, Any]], status_holidays: AsyncMock
) -> None:
    status_holidays.side_effect = _public_holidays

    labour_day = status_of("2026-05-01T10:00:00+02:00")
    kings_day = status_of("2026-04-27T10:00:00+02:00")
    dutch_kings_day = status_of("2026-04-27T10:00:00+02:00", office_country=None)

    status = labour_day["current_status"]
    assert status["day_off"] == {"reason": "public_holiday", "name": "Dag van de arbeid", "country": "BE"}
    assert status["current_shift"]["shift"]["code"] == "D"  # the roster stays readable
    assert status["current_shift"]["is_currently_working"] is False
    assert kings_day["current_status"]["day_off"] is None
    assert kings_day["current_status"]["current_shift"]["is_currently_working"] is True
    assert _next_date(kings_day) == "2026-04-28"  # a regional holiday does not count
    assert dutch_kings_day["current_status"]["day_off"]["country"] == "NL"


def test_next_shifts_skip_holidays_and_time_off(
    status_of: Callable[..., dict[str, Any]], status_holidays: AsyncMock
) -> None:
    status_holidays.side_effect = _public_holidays
    leave = {"entry_kind": "range", "start_date": "2026-05-04", "end_date": "2026-05-05", "entry_type": "vacation"}

    dashboard = status_of("2026-04-30T10:00:00+02:00", time_off=[leave])

    # Friday is the holiday, then the weekend, then two days of leave.
    assert [item["date"] for item in dashboard["next_shifts"]["items"]] == ["2026-05-06", "2026-05-07", "2026-05-08"]


def test_a_night_shift_belongs_to_the_holiday_it_runs_into(
    status_of: Callable[..., dict[str, Any]], status_holidays: AsyncMock
) -> None:
    status_holidays.side_effect = lambda _country, year, _session: (
        [_holiday("2025-07-21", "Nationale feestdag")] if year == 2025 else []
    )

    evening_before = status_of("2025-07-20T23:30:00+02:00", schedule_type="5-shift")
    small_hours = status_of("2025-07-21T03:00:00+02:00", schedule_type="5-shift")
    evening_itself = status_of("2025-07-21T23:30:00+02:00", schedule_type="5-shift")

    assert evening_before["current_status"]["day_off"]["name"] == "Nationale feestdag"
    assert small_hours["current_status"]["day_off"]["name"] == "Nationale feestdag"
    assert evening_itself["current_status"]["day_off"] is None
    assert evening_itself["current_status"]["current_shift"]["is_currently_working"] is True


def _one_day(entry_type: str = "vacation", entry_flag: str = "full_day", date: str = "2026-04-29") -> dict[str, object]:
    return {"entry_kind": "date", "date": date, "entry_type": entry_type, "entry_flag": entry_flag}


@pytest.mark.parametrize(
    ("time_off", "name"),
    [
        ([_one_day()], "Vacation"),
        ([_one_day("ill")], "Sick leave"),
        ([_one_day("other")], "Time off"),
        ([{"entry_kind": "weekly", "weekday": 3, "entry_type": "vacation"}], "Vacation"),
        ([_one_day("ill", "half_am"), _one_day("vacation", "half_pm")], "Sick leave"),
        ([_one_day(entry_flag="half_am")], None),
        ([_one_day("business")], None),
        ([_one_day("in")], None),
        ([_one_day(entry_flag="onsite")], None),
        ([_one_day(date="2026-04-28")], None),
    ],
)
def test_only_a_whole_day_of_leave_is_a_day_off(
    status_of: Callable[..., dict[str, Any]], time_off: list[dict[str, object]], name: str | None
) -> None:
    day_off = status_of("2026-04-29T10:00:00+02:00", time_off=time_off)["current_status"]["day_off"]

    assert day_off == (None if name is None else {"reason": "time_off", "name": name, "country": None})


def test_yesterdays_leave_still_covers_a_night_shift_past_midnight(status_of: Callable[..., dict[str, Any]]) -> None:
    dashboard = status_of("2025-07-21T03:00:00+02:00", schedule_type="5-shift", time_off=[_one_day(date="2025-07-20")])

    assert dashboard["current_status"]["day_off"]["name"] == "Vacation"
    assert _next_date(dashboard) == "2025-07-21"


def test_time_off_does_not_count_while_the_feature_is_off(status_of: Callable[..., dict[str, Any]]) -> None:
    dashboard = status_of("2026-04-29T10:00:00+02:00", enable_time_off=False, time_off=[_one_day()])

    assert dashboard["current_status"]["day_off"] is None


def test_the_roster_is_shown_when_holidays_cannot_be_read(
    status_of: Callable[..., dict[str, Any]], status_holidays: AsyncMock
) -> None:
    status_holidays.return_value = None

    assert status_of("2026-05-01T10:00:00+02:00")["current_status"]["day_off"] is None
