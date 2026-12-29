"""Holiday proxy endpoints.

Proxies public holiday requests to date.nager.at and school holiday requests
to openholidaysapi.org, caching responses in two layers:
- L1: in-memory ``FileCache`` (fast, lost on restart)
- L2: PostgreSQL ``cached_holidays`` table (persists across restarts)

Staleness windows:
- Current and future years: 24 h
- Past years: 7 days

Also exposes a ``/holidays/paydates`` endpoint that computes the 12 monthly
payday dates server-side from the cached public holiday data.
"""

from __future__ import annotations

import asyncio
import logging
import time
from collections import defaultdict
from collections.abc import Callable
from datetime import UTC, timedelta
from datetime import date as dt_date
from datetime import datetime as dt_datetime
from typing import Annotated, Any

import httpx
from fastapi import APIRouter, Depends, Query, status
from fastapi.responses import JSONResponse
from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.errors import ErrorCode, api_error
from app.db.engine import get_session
from app.models import CachedHoliday
from app.services.cache.store import get_cache

from ..schemas import LongWeekendRead, PublicHolidayRead, SchoolHolidayRead

logger = logging.getLogger(__name__)

NAGER_BASE_URL = "https://date.nager.at/api/v3"
OPENHOLIDAYS_BASE_URL = "https://openholidaysapi.org"
HOLIDAY_COUNTRY_CODE = "NL"
# Countries the app offers as home and office country (frontend/src/types/countries.ts).
PUBLIC_HOLIDAY_COUNTRIES = frozenset({"NL", "BE", "DE", "LU", "FR", "GB"})
_GB_SUBDIVISIONS = frozenset({"GB-ENG", "GB-NIR", "GB-SCT", "GB-WLS"})
OPENHOLIDAYS_LANGUAGE_CODE = "EN"
OPENHOLIDAYS_GROUP_CODE = "NL-ZU"

# Staleness thresholds
_STALE_CURRENT_YEAR = timedelta(hours=24)
_STALE_PAST_YEAR = timedelta(days=7)

# After a failed upstream request, how long to answer from the caches instead of trying again. The status of the
# apps, the watch and MCP reads the holidays too, and must not wait for the timeout each time.
_UPSTREAM_RETRY_SECONDS = 60.0

# The day of the month payday is scheduled for.
_PAYDAY_DOM = 25

router = APIRouter(tags=["Holidays"])
YearQuery = Annotated[int, Query(description="Year, e.g. 2026", ge=1900, le=2100)]
_holiday_fetch_locks: defaultdict[str, asyncio.Lock] = defaultdict(asyncio.Lock)
_upstream_failed_at: dict[str, float] = {}


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------


def _make_cache_key(
    holiday_type: str,
    country: str,
    year: int,
    subdivision: str | None = None,
) -> str:
    """Build a deterministic in-memory cache key for a holiday request."""
    key = f"{holiday_type}:{country}:{year}"
    if subdivision:
        key += f":{subdivision}"
    return key


def _build_openholidays_params(year: int) -> dict[str, str]:
    """Build the query parameters for an openholidaysapi.org request."""
    return {
        "countryIsoCode": HOLIDAY_COUNTRY_CODE,
        "validFrom": f"{year}-01-01",
        "validTo": f"{year}-12-31",
        "languageIsoCode": OPENHOLIDAYS_LANGUAGE_CODE,
        "groupCode": OPENHOLIDAYS_GROUP_CODE,
    }


def _normalize_country(country: str | None = None) -> str:
    """Validate and return the currently supported holiday country code."""
    if country is None:
        return HOLIDAY_COUNTRY_CODE
    if country == HOLIDAY_COUNTRY_CODE:
        return country
    raise api_error(
        status.HTTP_400_BAD_REQUEST,
        ErrorCode.UNSUPPORTED_COUNTRY,
        f"Unsupported country code: {country}. Only {HOLIDAY_COUNTRY_CODE} is supported.",
    )


def _require_public_holiday_country(country: str) -> str:
    if country not in PUBLIC_HOLIDAY_COUNTRIES:
        raise api_error(
            status.HTTP_400_BAD_REQUEST, ErrorCode.UNSUPPORTED_COUNTRY, f"Unsupported country code: {country}."
        )
    return country


def public_holiday_country(office_country: str | None) -> str:
    """Return whose public holidays apply: the office country's, or the Dutch ones by default.

    Mirrors the frontend's ``useHolidayCountry`` and Android's ``holidayCountry`` (#2277).
    """
    return office_country if office_country in PUBLIC_HOLIDAY_COUNTRIES else HOLIDAY_COUNTRY_CODE


def _select_public_holidays(holidays: list[Any]) -> list[Any]:
    """Keep the public holidays, marking those of every part of the UK as nationwide.

    Nager.At lists New Year's Day in Great Britain as four regional holidays in one entry.
    """
    return [
        {**h, "global": True, "counties": None} if set(h.get("counties") or []) >= _GB_SUBDIVISIONS else h
        for h in holidays
        if "Public" in h.get("types", [])
    ]


def is_nationwide(holiday: dict[str, Any]) -> bool:
    """Return whether a public holiday applies to the whole country; there is no region setting."""
    return holiday.get("global") is not False and not holiday.get("counties")


def _is_stale(fetched_at: dt_datetime, year: int) -> bool:
    """Return True if the cached entry is too old and should be re-fetched."""
    now = dt_datetime.now(UTC)
    # Ensure fetched_at is timezone-aware for comparison
    if fetched_at.tzinfo is None:
        fetched_at = fetched_at.replace(tzinfo=UTC)
    age = now - fetched_at
    threshold = _STALE_PAST_YEAR if year < now.year else _STALE_CURRENT_YEAR
    return age > threshold


# ---------------------------------------------------------------------------
# Two-level cache fetch
# ---------------------------------------------------------------------------


async def _get_or_fetch_holidays_once(
    holiday_type: str,
    country: str,
    year: int,
    subdivision: str | None,
    upstream_url: str,
    upstream_params: dict[str, str],
    db: AsyncSession,
    *,
    response_filter: Callable[[list[Any]], list[Any]] | None = None,
) -> list[Any] | None:
    """Return holiday data, using L1 -> L2 -> upstream waterfall.

    Returns the holiday list on success, or ``None`` if the upstream is
    unreachable and both caches are cold.

    Args:
        holiday_type: Cache key prefix, e.g. ``"public"`` or ``"school"``.
        country: ISO 3166-1 alpha-2 country code.
        year: The calendar year to fetch holidays for.
        subdivision: Optional region/subdivision code (school holidays only).
        upstream_url: Full URL of the upstream API endpoint to request.
        upstream_params: Query parameters to pass with the upstream request.
            Pass an empty dict when the endpoint uses path parameters only
            (e.g. Nager.At ``/PublicHolidays/{year}/{country}``).
        db: The async database session used for L2 cache reads/writes.
        response_filter: Optional callable applied to the raw JSON list returned
            by the upstream before the data is cached and returned.  Use this to
            strip entries that do not match the desired type — e.g. keeping only
            ``"Public"``-typed entries from the Nager.At response.
    """
    cache_key = _make_cache_key(holiday_type, country, year, subdivision)
    mem_cache = get_cache()

    # --- L1: in-memory cache ---
    cached_entry = mem_cache.get_holiday(cache_key)
    if cached_entry is not None:
        logger.debug("L1 cache hit for %s holidays: %s", holiday_type, cache_key)
        return cached_entry.data

    # --- L2: database cache ---
    stmt = select(CachedHoliday).where(
        CachedHoliday.holiday_type == holiday_type,
        CachedHoliday.country == country,
        CachedHoliday.year == year,
        CachedHoliday.subdivision == (subdivision or ""),
    )
    result = await db.execute(stmt)
    db_entry = result.scalar_one_or_none()

    if db_entry is not None and not _is_stale(db_entry.fetched_at, year):
        logger.debug("L2 DB cache hit for %s holidays: %s", holiday_type, cache_key)
        mem_cache.set_holiday(cache_key, db_entry.data)
        return db_entry.data

    failed_at = _upstream_failed_at.get(cache_key)
    if failed_at is not None and time.monotonic() - failed_at < _UPSTREAM_RETRY_SECONDS:
        return db_entry.data if db_entry is not None else None

    # --- Upstream fetch ---
    logger.debug("Cache miss for %s holidays: %s — fetching from upstream", holiday_type, cache_key)
    try:
        async with httpx.AsyncClient(timeout=10.0) as client:
            response = await client.get(
                upstream_url,
                params=upstream_params,
                headers={"Accept": "application/json"},
            )

        if not response.is_success:
            _upstream_failed_at[cache_key] = time.monotonic()
            logger.warning(
                "Upstream holiday API returned %s for %s holidays (%s)",
                response.status_code,
                holiday_type,
                cache_key,
            )
            # Return stale DB data if available rather than nothing
            if db_entry is not None:
                logger.info("Serving stale DB entry for %s holidays: %s", holiday_type, cache_key)
                return db_entry.data
            return None

        data: list[Any] = response.json()
        if response_filter is not None:
            data = response_filter(data)

    except Exception:
        _upstream_failed_at[cache_key] = time.monotonic()
        logger.exception("Failed to fetch %s holidays from upstream (%s)", holiday_type, cache_key)
        # Serve stale DB data on network error
        if db_entry is not None:
            logger.info(
                "Serving stale DB entry after upstream failure for %s holidays: %s",
                holiday_type,
                cache_key,
            )
            return db_entry.data
        return None

    _upstream_failed_at.pop(cache_key, None)

    # --- Persist to DB (upsert) ---
    try:
        upsert_stmt = (
            pg_insert(CachedHoliday)
            .values(
                holiday_type=holiday_type,
                country=country,
                year=year,
                subdivision=subdivision or "",
                data=data,
                fetched_at=dt_datetime.now(UTC),
            )
            .on_conflict_do_update(
                index_elements=["holiday_type", "country", "year", "subdivision"],
                set_={"data": data, "fetched_at": dt_datetime.now(UTC)},
            )
        )
        await db.execute(upsert_stmt)
        await db.commit()
    except Exception:
        logger.exception("Failed to persist %s holidays to DB (%s)", holiday_type, cache_key)
        await db.rollback()

    # --- Store in L1 ---
    mem_cache.set_holiday(cache_key, data)
    return data


async def _get_or_fetch_holidays(
    holiday_type: str,
    country: str,
    year: int,
    subdivision: str | None,
    upstream_url: str,
    upstream_params: dict[str, str],
    db: AsyncSession,
    *,
    response_filter: Callable[[list[Any]], list[Any]] | None = None,
) -> list[Any] | None:
    """Coalesce concurrent cold-cache requests for the same holiday data."""
    cache_key = _make_cache_key(holiday_type, country, year, subdivision)
    mem_cache = get_cache()
    cached_entry = mem_cache.get_holiday(cache_key)
    if cached_entry is not None:
        return cached_entry.data

    async with _holiday_fetch_locks[cache_key]:
        cached_entry = mem_cache.get_holiday(cache_key)
        if cached_entry is not None:
            return cached_entry.data
        return await _get_or_fetch_holidays_once(
            holiday_type,
            country,
            year,
            subdivision,
            upstream_url,
            upstream_params,
            db,
            response_filter=response_filter,
        )


async def fetch_public_holidays(country: str, year: int, db: AsyncSession) -> list[Any] | None:
    """Return the cached or fetched public holidays, or ``None`` when neither is available."""
    holidays = await _get_or_fetch_holidays(
        holiday_type="public",
        country=country,
        year=year,
        subdivision=None,
        upstream_url=f"{NAGER_BASE_URL}/PublicHolidays/{year}/{country}",
        upstream_params={},
        db=db,
        response_filter=_select_public_holidays,
    )
    # Again on the way out: rows cached before this rule still have the parts of the UK apart.
    return None if holidays is None else _select_public_holidays(holidays)


# ---------------------------------------------------------------------------
# Payday computation
# ---------------------------------------------------------------------------


def _build_holiday_date_set(holidays: list[Any]) -> set[str]:
    """Expand holiday entries into a flat set of ISO date strings.

    Handles both the Nager.At format (single ``date`` field) and the legacy
    OpenHolidays format (``startDate``/``endDate`` range).
    """
    dates: set[str] = set()
    for h in holidays:
        if not isinstance(h, dict):
            continue
        if isinstance(h.get("date"), str):
            # Nager.At format: single date field
            dates.add(h["date"])
        elif isinstance(h.get("startDate"), str) and isinstance(h.get("endDate"), str):
            # OpenHolidays format: date range
            try:
                start = dt_date.fromisoformat(h["startDate"])
                end = dt_date.fromisoformat(h["endDate"])
            except ValueError:
                continue
            current = start
            while current <= end:
                dates.add(current.isoformat())
                current += timedelta(days=1)
    return dates


def _is_business_day(d: dt_date, holiday_dates: set[str]) -> bool:
    """Return True if *d* is neither a weekend day nor a public holiday."""
    if d.weekday() in (5, 6):  # Saturday=5, Sunday=6
        return False
    return d.isoformat() not in holiday_dates


def _payday_for_month(year: int, month: int, holiday_dates: set[str]) -> dt_date:
    """Return the payday date for *month* in *year*.

    Normally the 25th; for December the rule is: if the 25th is a public
    holiday (Christmas Day), start from the 23rd instead.  Then walk
    backward until a business day is found.
    """
    scheduled = dt_date(year, month, _PAYDAY_DOM)
    # December special case: Christmas on the 25th → start the walk-back from 23rd.
    candidate = dt_date(year, 12, 23) if month == 12 and scheduled.isoformat() in holiday_dates else scheduled
    while not _is_business_day(candidate, holiday_dates):
        candidate -= timedelta(days=1)
    return candidate


def compute_paydates(year: int, holidays: list[Any]) -> list[str]:
    """Compute the 12 monthly paydates for *year* given public *holidays*.

    Returns a list of ISO date strings (YYYY-MM-DD), one per month.
    """
    holiday_dates = _build_holiday_date_set(holidays)
    return [_payday_for_month(year, month, holiday_dates).isoformat() for month in range(1, 13)]


# ---------------------------------------------------------------------------
# Endpoints
# ---------------------------------------------------------------------------


@router.get("/holidays/public", response_model=list[PublicHolidayRead])
async def get_public_holidays(
    year: YearQuery,
    country: Annotated[str, Query(description="Country ISO code")] = HOLIDAY_COUNTRY_CODE,
    db: AsyncSession = Depends(get_session),
) -> JSONResponse:
    """Return public holidays for a country/year, proxied from date.nager.at.

    Only entries whose ``types`` list includes ``"Public"`` are returned.
    Responses are stored in PostgreSQL (L2) and an in-memory cache (L1).
    Staleness windows: 24 h for the current and future years, 7 days for past years.
    Returns 503 if the upstream is unreachable and both caches are cold.
    """
    data = await fetch_public_holidays(_require_public_holiday_country(country), year, db)
    if data is None:
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"detail": "Holiday API is unreachable"},
        )
    return JSONResponse(content=data)


@router.get("/holidays/school", response_model=list[SchoolHolidayRead])
async def get_school_holidays(
    year: YearQuery,
    country: Annotated[str, Query(description="Country ISO code, currently NL only")] = HOLIDAY_COUNTRY_CODE,
    db: AsyncSession = Depends(get_session),
) -> JSONResponse:
    """Return school holidays for a country/year, proxied from openholidaysapi.org.

    Responses are stored in PostgreSQL (L2) and an in-memory cache (L1).
    Staleness windows: 24 h for the current and future years, 7 days for past years.
    Returns 503 if the upstream is unreachable and both caches are cold.

    The openholidays upstream is always queried with ``languageIsoCode=EN`` so
    the response consistently includes an English primary name plus the native
    Dutch entry, matching the Nager.Date behavior used for public holidays.
    The Netherlands South holiday group (``groupCode=NL-ZU``) is also fixed for
    now to match the currently supported school-holiday dataset.
    """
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
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"detail": "Holiday API is unreachable"},
        )
    return JSONResponse(content=data)


@router.get("/holidays/longweekend", response_model=list[LongWeekendRead])
async def get_long_weekends(
    year: YearQuery,
    country: Annotated[str, Query(description="Country ISO code, currently NL only")] = HOLIDAY_COUNTRY_CODE,
    availableBridgeDays: Annotated[
        int, Query(ge=0, le=5, description="Max bridge days to include (0 = no bridge days)")
    ] = 0,
) -> JSONResponse:
    """Return long weekend opportunities for a country/year, proxied from date.nager.at.

    Optionally includes periods that require up to ``availableBridgeDays`` bridge
    days (i.e. annual-leave days) to create the long weekend.  Responses are
    stored **in memory only** (keyed on country + year + availableBridgeDays).
    The DB is intentionally skipped because the result set varies per
    ``availableBridgeDays`` value (capped at 5), so the in-memory cache is
    sufficient for this bounded set of parameter combinations.

    Returns 503 if the upstream is unreachable and the in-memory cache is cold.
    """
    country = _normalize_country(country)
    cache_key = f"longweekend:{country}:{year}:{availableBridgeDays}"
    mem_cache = get_cache()

    # In-memory cache only (no DB persistence)
    cached_entry = mem_cache.get_holiday(cache_key)
    if cached_entry is not None:
        logger.debug("L1 cache hit for long weekends: %s", cache_key)
        return JSONResponse(content=cached_entry.data)

    upstream_url = f"{NAGER_BASE_URL}/LongWeekend/{year}/{country}"
    upstream_params: dict[str, str] = {}
    if availableBridgeDays > 0:
        upstream_params["availableBridgeDays"] = str(availableBridgeDays)

    try:
        async with httpx.AsyncClient(timeout=10.0) as client:
            response = await client.get(
                upstream_url,
                params=upstream_params,
                headers={"Accept": "application/json"},
            )

        if not response.is_success:
            logger.warning(
                "Upstream Nager.Date returned %s for long weekends (%s)",
                response.status_code,
                cache_key,
            )
            return JSONResponse(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                content={"detail": "Long weekend API is unreachable"},
            )

        data: list[Any] = response.json()

    except Exception:
        logger.exception("Failed to fetch long weekends from upstream (%s)", cache_key)
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"detail": "Long weekend API is unreachable"},
        )

    mem_cache.set_holiday(cache_key, data)
    return JSONResponse(content=data)


@router.get("/holidays/paydates", response_model=list[dt_date])
async def get_paydates(
    year: YearQuery,
    country: Annotated[str, Query(description="Country ISO code, currently NL only")] = HOLIDAY_COUNTRY_CODE,
    db: AsyncSession = Depends(get_session),
) -> JSONResponse:
    """Return the 12 monthly payday dates for a country/year.

    Fetches (or reuses cached) public holidays for the given country/year and
    computes the payday for each month: the 25th of the month, or the nearest
    previous business day.  December has a special rule: if the 25th is a
    public holiday, start from the 23rd.

    Returns a JSON array of ISO date strings (YYYY-MM-DD), one per month.
    """
    country = _normalize_country(country)
    holidays = await fetch_public_holidays(country, year, db)
    if holidays is None:
        return JSONResponse(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            content={"detail": "Holiday API is unreachable"},
        )
    paydates = compute_paydates(year, holidays)
    return JSONResponse(content=paydates)
