"""Worktime Backend API - Main application entry point.

This FastAPI application provides database-backed Worktime features over
PostgreSQL.
"""

import asyncio
import logging
from contextlib import asynccontextmanager, suppress
from typing import Any

from fastapi import Depends, FastAPI
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import PlainTextResponse
from fastmcp.utilities.lifespan import combine_lifespans
from starlette.exceptions import HTTPException as StarletteHTTPException
from starlette.middleware.trustedhost import TrustedHostMiddleware

from app.core.config import settings
from app.core.cors import get_cors_origins
from app.core.forwarded_proto import ForwardedProtoMiddleware
from app.core.logging import LOG_FORMAT
from app.core.request_limits import RateLimitExceeded, RateLimitHeadersMiddleware
from app.db import init_db
from app.services.sse import sync_event_manager

from .core.errors import (
    handle_http_exception,
    handle_label_validation_error,
    handle_unhandled_exception,
)
from .core.observability import observe_request_timing
from .middleware.rate_limit import handle_rate_limit_exceeded, limiter, rate_limit
from .middleware.request_id import RequestIdMiddleware
from .middleware.request_timing import RequestTimingMiddleware
from .routers.auth import router as auth_router
from .routers.health import router as health_router
from .routers.holidays import router as holidays_router
from .routers.metrics import router as metrics_router
from .schemas import McpCapabilities
from .version import APP_VERSION

# Configure logging
logging.basicConfig(level=logging.INFO, format=LOG_FORMAT)
logger = logging.getLogger(__name__)

if settings.MCP_RESOURCE_URL:
    from .mcp.server import MCP_CAPABILITY_CONTRACT_VERSION as _MCP_CAPABILITY_CONTRACT_VERSION
    from .mcp.server import MCP_TOOL_CAPABILITIES as _MCP_TOOL_CAPABILITIES
    from .mcp.server import create_mcp_http_app as _create_mcp_http_app
    from .mcp.server import tool_manifest_entry as _tool_manifest_entry

    _mcp, _mcp_app = _create_mcp_http_app(path="/", stateless_http=True)
else:
    from .mcp.server import MCP_CAPABILITY_CONTRACT_VERSION as _MCP_CAPABILITY_CONTRACT_VERSION
    from .mcp.server import MCP_TOOL_CAPABILITIES as _MCP_TOOL_CAPABILITIES
    from .mcp.server import tool_manifest_entry as _tool_manifest_entry

    _mcp = None
    _mcp_app = None

# Initialize Sentry error tracking when SENTRY_DSN is configured.
# sentry-sdk[fastapi] must be installed separately: uv add sentry-sdk[fastapi]
if settings.SENTRY_DSN:
    try:
        import sentry_sdk

        sentry_sdk.init(
            dsn=settings.SENTRY_DSN,
            traces_sample_rate=settings.SENTRY_TRACES_SAMPLE_RATE,
            # sentry-sdk 3 removed ``send_default_pii``; this restates its "off" behavior.
            # Requests authenticate with bearer tokens, so cookies are not needed at all.
            data_collection={
                "user_info": False,
                "cookies": {"mode": "off"},
                "http_headers": {
                    "request": {
                        "mode": "denylist",
                        "terms": ["forwarded", "-ip", "remote-", "via", "-user"],
                    }
                },
                "url_query_params": {
                    "mode": "denylist",
                    "terms": ["forwarded", "-ip", "remote-", "via", "-user"],
                },
                "graphql": {"document": False, "variables": False},
                "gen_ai": {"inputs": False, "outputs": False},
                "mcp": {"inputs": False, "outputs": False},
                "database_query_data": False,
                "queues": False,
            },
        )
        logger.info("✓ Sentry error tracking initialized")
    except ImportError:
        logger.warning(
            "⚠️  SENTRY_DSN is configured but sentry-sdk is not installed. Install it with: uv add sentry-sdk[fastapi]"
        )


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Application lifespan handler for startup and shutdown events."""
    # Startup
    logger.info("=" * 60)
    logger.info("Worktime Backend API - Starting up")
    logger.info("=" * 60)

    # Log configuration
    settings.log_configuration()

    # Initialize database before accepting connections
    if settings.DATABASE_ENABLED:
        try:
            init_db()
            logger.info("✓ Database initialized")
        except Exception as e:
            logger.error(f"❌ Database initialization failed: {e}")
            raise

        # Start Postgres LISTEN/NOTIFY for cross-process SSE broadcast
        await sync_event_manager.start_pg_listener(settings.resolved_database_url())
    else:
        logger.info("Database initialization skipped (DATABASE_ENABLED=false)")

    # Periodically force-refresh the OIDC JWKS cache so a provider-side key
    # rotation that reuses the same `kid`, or a JWKS URI change, is picked up
    # without a backend restart (the reactive refresh-on-miss path alone
    # can't detect either case).
    jwks_refresh_task = None
    if settings.OIDC_ISSUER_URL:
        from app.core.oidc import start_periodic_jwks_refresh

        jwks_refresh_task = start_periodic_jwks_refresh()
        logger.info("✓ Periodic OIDC JWKS refresh started in background")

    # Planned-task-reminder Web Push: opt-in via VAPID keys, so most deployments
    # (and every test run) never start this loop at all.
    planned_task_reminder_task = None
    if settings.DATABASE_ENABLED and settings.push_notifications_enabled:
        from .services.planned_task_reminder_scheduler import start_periodic_planned_task_reminders

        planned_task_reminder_task = start_periodic_planned_task_reminders()
        logger.info("✓ Periodic planned-task-reminder push notifications started in background")

    logger.info("=" * 60)
    logger.info("Startup complete - Server ready to accept connections")
    logger.info("=" * 60)

    yield

    # Shutdown
    logger.info("Worktime Backend API shutting down...")
    if jwks_refresh_task is not None:
        jwks_refresh_task.cancel()
        with suppress(asyncio.CancelledError):
            await jwks_refresh_task
    if planned_task_reminder_task is not None:
        planned_task_reminder_task.cancel()
        with suppress(asyncio.CancelledError):
            await planned_task_reminder_task
    if settings.DATABASE_ENABLED:
        await sync_event_manager.stop_pg_listener()


_lifespan = combine_lifespans(lifespan, _mcp_app.lifespan) if _mcp_app is not None else lifespan

# Create FastAPI application
app = FastAPI(
    dependencies=[Depends(rate_limit)],
    title="Worktime Backend API",
    description="API server for Worktime shift tracker and time-off management",
    version=APP_VERSION,
    lifespan=_lifespan,
)

# Configure CORS middleware with production safety
cors_origins = get_cors_origins(settings.CORS_ORIGINS, settings.ENVIRONMENT)

if not cors_origins:
    logger.error(
        "⚠️  No CORS origins configured - all cross-origin requests will be blocked! "
        "Set CORS_ORIGINS environment variable."
    )
else:
    logger.info(f"CORS middleware configured with origins: {cors_origins}")

_cors_kwargs: dict[str, Any] = {
    "allow_origins": cors_origins,
    "allow_credentials": "*" not in cors_origins,
    "allow_methods": ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"],
    "allow_headers": ["Content-Type", "Authorization", "Prefer", "X-Request-ID"],
    "expose_headers": [
        "Retry-After",
        "X-RateLimit-Limit",
        "X-RateLimit-Remaining",
        "X-RateLimit-Reset",
        "X-Request-ID",
        "X-Total-Ms",
    ],
}
if _mcp_app is not None:

    class _MCPAwareCORSMiddleware:
        def __init__(self, app, **kwargs) -> None:
            self._app = app
            self._cors = CORSMiddleware(app, **kwargs)

        async def __call__(self, scope, receive, send) -> None:
            if scope.get("type") == "http" and scope.get("path", "").startswith("/mcp"):
                await self._app(scope, receive, send)
            else:
                await self._cors(scope, receive, send)

    app.add_middleware(_MCPAwareCORSMiddleware, **_cors_kwargs)
else:
    app.add_middleware(CORSMiddleware, **_cors_kwargs)

# Per-client-IP rate limiting. `limiter.enabled` (RATE_LIMIT_ENABLED) gates
# actual enforcement; the middleware is always registered so a 429 still gets
# a request ID, timing header, and access-log entry like any other response.
app.state.limiter = limiter
app.add_exception_handler(RateLimitExceeded, handle_rate_limit_exceeded)
app.add_exception_handler(StarletteHTTPException, handle_http_exception)
app.add_exception_handler(RequestValidationError, handle_label_validation_error)
app.add_exception_handler(Exception, handle_unhandled_exception)
app.add_middleware(RateLimitHeadersMiddleware, owner=app, check_before_body=rate_limit)
if settings.RATE_LIMIT_ENABLED:
    logger.info(f"✓ Rate limiting enabled ({settings.RATE_LIMIT_DEFAULT} per client IP)")
else:
    logger.info("Rate limiting disabled (RATE_LIMIT_ENABLED=false)")

# RequestIdMiddleware sets/echoes X-Request-ID and emits structured access logs
# after every response, with user_id included for authenticated requests.
app.add_middleware(RequestIdMiddleware)
# RequestTimingMiddleware sets Server-Timing and logs slow requests by route
# template (apps#246); only TrustedHostMiddleware and ForwardedProtoMiddleware wrap it.
app.add_middleware(RequestTimingMiddleware, observe_response=observe_request_timing)

# TrustedHostMiddleware rejects requests with an unrecognized Host header before
# any of the middleware above runs. TRUSTED_HOSTS="*" (development default)
# disables validation; production should set explicit hostnames.
trusted_hosts = settings.get_trusted_hosts_list()
app.add_middleware(TrustedHostMiddleware, allowed_hosts=trusted_hosts)

# Outermost, so everything that reads the scheme sees the public one: slash
# redirects (TrustedHostMiddleware's too), mounted apps and request.url_for.
app.add_middleware(ForwardedProtoMiddleware, trusted_proxy_ip=settings.RATE_LIMIT_TRUSTED_PROXY_IP)

# Register API routers — all backend routes are served under /api
app.include_router(auth_router, prefix="/api")
app.include_router(health_router, prefix="/api")
app.include_router(metrics_router, prefix="/api")
app.include_router(holidays_router, prefix="/api")

if settings.DATABASE_ENABLED:
    from .routers.access_tokens import router as access_tokens_router
    from .routers.account import router as account_router
    from .routers.audit import router as audit_router
    from .routers.client_diagnostics import router as client_diagnostics_router
    from .routers.gantt import router as gantt_router
    from .routers.ical import router as ical_router
    from .routers.integration_clients import router as integration_clients_router
    from .routers.pebble import router as pebble_router
    from .routers.preferences import router as preferences_router
    from .routers.push import router as push_router
    from .routers.read_models import router as read_models_router
    from .routers.registration import router as registration_router
    from .routers.sync import router as sync_router
    from .routers.time_off import router as time_off_router
    from .routers.time_tracking import labels_router
    from .routers.time_tracking import router as time_tracking_router
    from .routers.users import router as users_router
    from .routers.work_locations import router as work_locations_router

    app.include_router(account_router, prefix="/api")
    app.include_router(access_tokens_router, prefix="/api")
    app.include_router(integration_clients_router, prefix="/api")
    app.include_router(ical_router, prefix="/api")
    app.include_router(audit_router, prefix="/api")
    app.include_router(client_diagnostics_router, prefix="/api")
    app.include_router(registration_router, prefix="/api")
    app.include_router(users_router, prefix="/api")
    app.include_router(labels_router, prefix="/api")
    app.include_router(time_tracking_router, prefix="/api")
    app.include_router(work_locations_router, prefix="/api")
    app.include_router(gantt_router, prefix="/api")
    app.include_router(sync_router, prefix="/api")
    app.include_router(preferences_router, prefix="/api")
    app.include_router(read_models_router, prefix="/api")
    app.include_router(pebble_router, prefix="/api")
    app.include_router(time_off_router, prefix="/api")
    app.include_router(push_router, prefix="/api")
    logger.info("✓ Database API endpoints enabled")
else:
    logger.info("Database API endpoint registration skipped (DATABASE_ENABLED=false)")

if _mcp_app is not None:
    app.mount("/mcp", _mcp_app)
    logger.info("✓ MCP server mounted at /mcp")


# ``exclude_unset`` keeps the wire shape exactly as built below: ``effect_detail`` only on write tools.
@app.get("/api/mcp/capabilities", tags=["Info"], response_model=McpCapabilities, response_model_exclude_unset=True)
async def mcp_capabilities() -> dict[str, Any]:
    """Authoritative MCP capability manifest (issue #1054).

    Sourced directly from ``app.mcp.server.MCP_TOOL_CAPABILITIES`` — the same
    dict ``create_mcp_server()`` iterates to register tools — so this
    response cannot drift from what's actually registered on the running
    server. ``tools`` is empty when the MCP server isn't mounted
    (``MCP_RESOURCE_URL`` unset).
    """
    enabled = _mcp_app is not None
    return {
        "contract_version": _MCP_CAPABILITY_CONTRACT_VERSION,
        "enabled": enabled,
        "mount_path": "/mcp",
        "version": _mcp.version if _mcp is not None else None,
        "tools": [_tool_manifest_entry(name) for name in sorted(_MCP_TOOL_CAPABILITIES)] if enabled else [],
        "resources": [],
        "prompts": [],
    }


@app.get("/", response_class=PlainTextResponse, tags=["Info"])
async def root():
    """Root endpoint with basic API information.

    Returns:
        Plain text message with API title and version.
    """
    return f"{app.title} v{app.version}"


if __name__ == "__main__":
    import uvicorn

    uvicorn.run(
        "app.main:app",
        host=settings.HOST,
        port=settings.PORT,
        reload=settings.ENVIRONMENT == "development",
        log_level="info",
        proxy_headers=False,
    )
