"""Tests for database-backed work location endpoints."""

from __future__ import annotations

from collections.abc import Callable

from fastapi.testclient import TestClient


def test_work_location_upsert_and_filtering(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    owner_id = create_user_factory(db_client, admin_headers, "loc-owner")
    other_id = create_user_factory(db_client, admin_headers, "loc-other")

    owner_headers = auth_headers(owner_id)
    other_headers = auth_headers(other_id)

    first_create = db_client.post(
        f"/api/work-locations?user_id={owner_id}",
        json={"date": "2026-02-01", "country_code": "nl", "label": "Home"},
        headers=owner_headers,
    )
    assert first_create.status_code == 201
    assert "id" not in first_create.json()

    upsert_update = db_client.post(
        f"/api/work-locations?user_id={owner_id}",
        json={"date": "2026-02-01", "country_code": "BE", "label": "Client office"},
        headers=owner_headers,
    )
    assert upsert_update.status_code == 201
    assert upsert_update.json()["date"] == first_create.json()["date"]
    assert upsert_update.json()["country_code"] == "BE"
    assert upsert_update.json()["label"] == "Client office"

    other_user_location = db_client.post(
        f"/api/work-locations?user_id={other_id}",
        json={"date": "2026-02-01", "country_code": "DE", "label": "HQ"},
        headers=other_headers,
    )
    assert other_user_location.status_code == 201

    owner_filtered = db_client.get(
        f"/api/work-locations?user_id={owner_id}&start_date=2026-02-01&end_date=2026-02-01",
        headers=owner_headers,
    )
    assert owner_filtered.status_code == 200
    assert owner_filtered.json()["total"] == 1
    assert "id" not in owner_filtered.json()["items"][0]
    assert owner_filtered.json()["items"][0]["date"] == "2026-02-01"

    owner_out_of_range = db_client.get(
        f"/api/work-locations?user_id={owner_id}&start_date=2026-02-02&end_date=2026-02-03",
        headers=owner_headers,
    )
    assert owner_out_of_range.status_code == 200
    assert owner_out_of_range.json()["total"] == 0


def test_work_location_country_code_validation(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    user_id = create_user_factory(db_client, admin_headers, "loc-validation")
    headers = auth_headers(user_id)

    invalid_country_code = db_client.post(
        f"/api/work-locations?user_id={user_id}",
        json={"date": "2026-02-02", "country_code": "ZZ", "label": "Unknown"},
        headers=headers,
    )
    assert invalid_country_code.status_code == 422


def test_cross_user_cannot_read_modify_or_delete_work_locations(
    db_client: TestClient,
    auth_headers: Callable[..., dict[str, str]],
    create_user_factory: Callable[..., int],
) -> None:
    admin_headers = auth_headers(1, is_admin=True)
    owner_id = create_user_factory(db_client, admin_headers, "loc-isolation-owner")
    other_id = create_user_factory(db_client, admin_headers, "loc-isolation-other")

    owner_headers = auth_headers(owner_id)
    other_headers = auth_headers(other_id)

    create_response = db_client.post(
        f"/api/work-locations?user_id={owner_id}",
        json={"date": "2026-02-05", "country_code": "NL", "label": "Home"},
        headers=owner_headers,
    )
    assert create_response.status_code == 201

    assert (
        db_client.get(
            f"/api/work-locations/2026-02-05?user_id={owner_id}",
            headers=other_headers,
        ).status_code
        == 403
    )
    assert (
        db_client.post(
            f"/api/work-locations?user_id={owner_id}",
            json={"date": "2026-02-05", "country_code": "BE", "label": "Office"},
            headers=other_headers,
        ).status_code
        == 403
    )
    assert (
        db_client.delete(
            f"/api/work-locations/2026-02-05?user_id={owner_id}",
            headers=other_headers,
        ).status_code
        == 403
    )


def test_work_location_upsert_rejects_non_iso_and_null(db_client, auth_headers, create_user_factory):
    user_id = create_user_factory(db_client, auth_headers(1, is_admin=True), "country-update")
    headers = auth_headers(user_id)
    url = f"/api/work-locations?user_id={user_id}"
    assert (
        db_client.post(
            f"/api/work-locations?user_id={user_id}", headers=headers, json={"date": "2026-02-02", "country_code": "us"}
        ).status_code
        == 201
    )
    for code in ["XX", "ZZ", "UK", "USA", None]:
        response = db_client.post(url, headers=headers, json={"date": "2026-02-02", "country_code": code})
        assert response.status_code == 422
    response = db_client.post(url, headers=headers, json={"date": "2026-02-02", "country_code": "gb"})
    assert response.status_code == 201
    assert response.json()["country_code"] == "GB"


def test_put_work_location_upserts_by_path_date_and_audits(db_client, auth_headers, create_user_factory):
    user_id = create_user_factory(db_client, auth_headers(1, is_admin=True), "put-location")
    headers = auth_headers(user_id)
    path = "/api/work-locations/2026-02-01"

    created = db_client.put(path, json={"country_code": "nl", "label": "Home"}, headers=headers)
    assert created.status_code == 200
    assert created.json()["country_code"] == "NL"
    assert created.json()["date"] == "2026-02-01"
    assert "id" not in created.json()

    updated = db_client.put(path, json={"country_code": "BE"}, headers=headers)
    assert updated.status_code == 200
    assert updated.json()["date"] == created.json()["date"]
    assert "id" not in updated.json()
    assert updated.json()["label"] is None
    assert updated.json()["updated_at"] >= created.json()["updated_at"]
    assert db_client.get(path, headers=headers).json() == updated.json()

    audit = db_client.get("/api/audit", headers=headers).json()["items"]
    assert {entry["action"] for entry in audit} >= {"create_work_location", "update_work_location"}
