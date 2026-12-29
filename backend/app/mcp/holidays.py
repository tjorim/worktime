"""Cached public and school holiday MCP reads."""

from __future__ import annotations

from typing import Any

from sqlalchemy.ext.asyncio import AsyncSession

from app.mcp.context import WorktimeMcpContext
from app.routers.holidays import (
    HOLIDAY_COUNTRY_CODE,
    OPENHOLIDAYS_BASE_URL,
    OPENHOLIDAYS_GROUP_CODE,
    _build_openholidays_params,
    _get_or_fetch_holidays,
    _normalize_country,
    _require_public_holiday_country,
    compute_paydates,
    fetch_public_holidays,
    public_holiday_country,
)
from app.schemas.preferences import AccountPreferences
from app.services.db_service import get_user_preferences


async def get_public_holidays(
    context: WorktimeMcpContext, db: AsyncSession, year: int, country: str | None = None
) -> dict[str, Any]:
    """Return public holidays, by default those of the user's office country."""
    if country is None:
        preferences = await get_user_preferences(db, context.user_id)
        settings = AccountPreferences.from_stored(preferences.data if preferences is not None else {}).settings
        country = public_holiday_country(settings.officeCountry)
    data = await fetch_public_holidays(_require_public_holiday_country(country), year, db)
    if data is None:
        raise RuntimeError("Holiday API is unreachable and no cached data is available")
    return {"year": year, "country": country, "holidays": data, "count": len(data)}


async def get_school_holidays(
    context: WorktimeMcpContext, db: AsyncSession, year: int, country: str = HOLIDAY_COUNTRY_CODE
) -> dict[str, Any]:
    del context
    country = _normalize_country(country)
    data = await _get_or_fetch_holidays(
        holiday_type=f"school-{OPENHOLIDAYS_GROUP_CODE.lower()}",
        country=country,
        year=year,
        subdivision=None,
        upstream_url=f"{OPENHOLIDAYS_BASE_URL}/SchoolHolidays",
        upstream_params=_build_openholidays_params(year),
        db=db,
    )
    if data is None:
        raise RuntimeError("School holiday API is unreachable and no cached data is available")
    return {"year": year, "country": country, "holidays": data, "count": len(data)}


async def get_paydates(
    context: WorktimeMcpContext, db: AsyncSession, year: int, country: str = HOLIDAY_COUNTRY_CODE
) -> dict[str, Any]:
    public = await get_public_holidays(context, db, year, _normalize_country(country))
    return {
        "year": year,
        "country": public["country"],
        "paydates": compute_paydates(year, public["holidays"]),
    }
