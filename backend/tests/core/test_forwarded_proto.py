"""The request scheme comes from X-Forwarded-Proto, but only from the trusted proxy."""

import json
import os
import subprocess
import sys
from pathlib import Path

import pytest
from fastapi import FastAPI, Request
from fastapi.testclient import TestClient
from fastmcp import FastMCP
from starlette.responses import JSONResponse

from app.core.forwarded_proto import ForwardedProtoMiddleware
from app.main import app

PROXY = "172.30.52.2"
HTTPS = [("X-Forwarded-Proto", "https")]


def _seen_by_app(headers, *, peer=PROXY, trusted_proxy_ip=PROXY, url="http://localhost"):
    async def echo(scope, receive, send):
        request = Request(scope)
        seen = {"scheme": scope["scheme"], "client": scope["client"][0], "host": request.url.netloc}
        await JSONResponse(seen)(scope, receive, send)

    wrapped = ForwardedProtoMiddleware(echo, trusted_proxy_ip=trusted_proxy_ip)
    return TestClient(wrapped, base_url=url, client=(peer, 1)).get("/", headers=headers).json()


@pytest.mark.parametrize("peer", [PROXY, f"::ffff:{PROXY}"])
def test_trusted_proxy_sets_only_the_scheme(peer):
    headers = [*HTTPS, ("X-Forwarded-For", "1.1.1.1"), ("X-Real-IP", "1.1.1.1"), ("X-Forwarded-Host", "evil.test")]
    assert _seen_by_app(headers, peer=peer) == {"scheme": "https", "client": peer, "host": "localhost"}


def test_trusted_proxy_can_report_plain_http():
    assert _seen_by_app([("X-Forwarded-Proto", "http")], url="https://localhost")["scheme"] == "http"


@pytest.mark.parametrize("peer", ["172.30.52.3", "172.30.52.130", "127.0.0.1", "8.8.8.8", "testclient"])
def test_another_peer_cannot_choose_the_scheme(peer):
    assert _seen_by_app(HTTPS, peer=peer)["scheme"] == "http"
    assert _seen_by_app([("X-Forwarded-Proto", "http")], peer=peer, url="https://localhost")["scheme"] == "https"


@pytest.mark.parametrize("peer", [PROXY, "127.0.0.1", ""])
def test_empty_setting_trusts_nobody(peer):
    assert _seen_by_app(HTTPS, peer=peer, trusted_proxy_ip="")["scheme"] == "http"


@pytest.mark.parametrize(
    "values",
    [(), ("https", "https"), ("https", "http"), ("https, http",), ("HTTPS",), ("wss",), ("javascript",), ("",)],
)
def test_proxy_must_send_exactly_one_known_scheme(values):
    assert _seen_by_app([("X-Forwarded-Proto", value) for value in values])["scheme"] == "http"


@pytest.fixture()
def proxied(monkeypatch: pytest.MonkeyPatch):
    """The real application with PROXY configured, as seen from a given peer."""
    entry = next(m for m in app.user_middleware if m.cls is ForwardedProtoMiddleware)
    monkeypatch.setitem(entry.kwargs, "trusted_proxy_ip", PROXY)
    monkeypatch.setattr(app, "middleware_stack", None)  # rebuilt with the setting above

    def connect(peer: str) -> TestClient:
        return TestClient(app, base_url="http://localhost", client=(peer, 1), headers=dict(HTTPS))

    return connect


@pytest.mark.parametrize(("peer", "scheme"), [(PROXY, "https"), ("172.30.52.130", "http")])
def test_slash_redirects_use_the_scheme_the_proxy_reports(proxied, peer, scheme):
    redirect = proxied(peer).get("/api/health/", headers={"X-Forwarded-Host": "evil.test"}, follow_redirects=False)
    assert redirect.status_code == 307
    assert redirect.headers["location"] == f"{scheme}://localhost/api/health"


def test_scheme_is_applied_outside_every_other_middleware():
    # The first entry is the outermost, so even TrustedHostMiddleware's own redirect sees the public scheme.
    assert app.user_middleware[0].cls is ForwardedProtoMiddleware


def test_redirects_and_url_for_inside_a_mounted_app_use_the_forwarded_scheme():
    mounted = FastAPI()

    @mounted.get("/item")
    def item(request: Request):
        return {"url": str(request.url_for("item"))}

    outer = FastAPI()
    outer.mount("/sub", mounted)
    outer.add_middleware(ForwardedProtoMiddleware, trusted_proxy_ip=PROXY)
    client = TestClient(outer, client=(PROXY, 1), headers=dict(HTTPS))
    response = client.get("/sub/item/", follow_redirects=False)
    assert response.headers["location"] == "https://testserver/sub/item"
    assert client.get("/sub/item").json() == {"url": "https://testserver/sub/item"}


@pytest.mark.parametrize(("peer", "rejected"), [(PROXY, False), ("172.30.52.130", True)])
def test_mcp_origin_guard_compares_the_forwarded_scheme(peer, rejected):
    # The guard is off in this app. Enabled, a same-origin browser request only matches with the public scheme.
    guarded = FastMCP("guarded").http_app(
        path="/", stateless_http=True, host_origin_protection=True, allowed_hosts=["worktime.example"]
    )
    wrapped = ForwardedProtoMiddleware(guarded, trusted_proxy_ip=PROXY)
    with TestClient(wrapped, base_url="http://worktime.example", client=(peer, 1)) as client:
        response = client.post("/", json={}, headers={**dict(HTTPS), "Origin": "https://worktime.example"})
    assert (response.status_code == 403) is rejected


@pytest.mark.parametrize("configured", [PROXY, ""])
def test_trusted_proxy_setting_reaches_the_app_and_the_mcp_redirect(configured, tmp_path):
    # Settings, middleware and the MCP mount are built at import, so read them in a fresh interpreter.
    script = (
        "import json\n"
        "from fastapi.testclient import TestClient\n"
        "from app.main import app\n"
        f"client = TestClient(app, base_url='http://localhost', client=('{PROXY}', 1),"
        " headers={'X-Forwarded-Proto': 'https'})\n"
        "paths = ('/mcp', '/api/health/')\n"
        "print(json.dumps([client.get(p, follow_redirects=False).headers['location'] for p in paths]))\n"
    )
    result = subprocess.run(
        [sys.executable, "-c", script],
        cwd=Path(__file__).resolve().parents[2],
        env={
            **os.environ,
            "ENVIRONMENT": "development",
            "DATABASE_URL": f"sqlite+aiosqlite:///{tmp_path / 'app.db'}",
            "OIDC_AUDIENCE": "worktime",
            "MCP_RESOURCE_URL": "https://localhost/mcp/",
            "TRUSTED_HOSTS": "*",
            "RATE_LIMIT_TRUSTED_PROXY_IP": configured,
        },
        capture_output=True,
        text=True,
        check=True,
    )
    scheme = "https" if configured else "http"
    assert json.loads(result.stdout.strip().splitlines()[-1]) == [
        f"{scheme}://localhost/mcp/",
        f"{scheme}://localhost/api/health",
    ]
