"""WS22-04 (AVN-192): per-install X-API-Key auth, as decided in TD-005.

Keys are generated at run time so no key-shaped string is ever committed.
"""

import json
import logging
import subprocess
import sys
from pathlib import Path

import httpx
import pytest
from fastapi import HTTPException
from pydantic import ValidationError

from app.core.config import Settings, get_settings
from app.core.envelope import FALLBACK_MESSAGES, Envelope, ErrorCode
from app.keys import KEY_PATTERN, hash_key, key_id, new_key
from app.main import NO_KEYS, create_app

API = Path(__file__).resolve().parents[2] / "contracts" / "fixtures" / "api"
BACKEND = Path(__file__).resolve().parents[1]
ASK = json.loads((API / "ask.request.json").read_text(encoding="utf-8"))
KEY, OTHER = new_key(), new_key()


def client(*keys: str, mock_mode: bool = False, headers: dict | None = None) -> httpx.AsyncClient:
    app = create_app()
    settings = Settings(mock_mode=mock_mode, provider_timeout_s=0.05,
                        app_api_key_hashes=",".join(hash_key(k) for k in keys))
    app.dependency_overrides[get_settings] = lambda: settings
    return httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test",
                             headers=headers or {})


def assert_unauthorized(r: httpx.Response) -> None:
    assert r.status_code == 401
    body = Envelope.model_validate(r.json())
    assert not body.ok and body.error.code == ErrorCode.unauthorized
    assert body.error.retryable is False
    assert body.message == FALLBACK_MESSAGES[ErrorCode.unauthorized]


# ------------------------------------------------------------------ key format


def test_new_key_matches_td005_format():
    keys = {new_key() for _ in range(50)}
    assert len(keys) == 50
    for k in keys:
        assert len(k) == 47 and KEY_PATTERN.match(k)


def test_hash_is_sha256_hex_and_key_id_is_its_prefix():
    digest = hash_key(KEY)
    assert len(digest) == 64 and int(digest, 16) >= 0
    assert key_id(digest) == digest[:8]
    assert KEY not in digest


def test_cli_new_and_hash_agree():
    run = lambda *a, **kw: subprocess.run(  # noqa: E731
        [sys.executable, "-m", "app.keys", *a], cwd=BACKEND, capture_output=True, text=True, **kw)
    out = run("new").stdout.splitlines()
    key, digest = out[0].split()[-1], out[1].split()[-1]
    assert KEY_PATTERN.match(key) and digest == hash_key(key)
    assert run("hash", input=key + "\n").stdout.strip() == digest
    assert run("hash", input="not-a-key\n").returncode == 1


# ------------------------------------------------------------------ settings and start-up


def test_raw_key_in_hash_setting_is_refused_without_echoing_it():
    with pytest.raises(ValidationError) as err:
        Settings(app_api_key_hashes=KEY)
    assert KEY not in str(err.value)


def test_hashes_are_normalised_and_several_allowed():
    s = Settings(app_api_key_hashes=f" {hash_key(KEY).upper()} , {hash_key(OTHER)},")
    assert s.api_key_hashes == {hash_key(KEY), hash_key(OTHER)}


def test_real_mode_refuses_to_start_without_keys(monkeypatch):
    monkeypatch.setenv("MOCK_MODE", "false")
    monkeypatch.setenv("APP_API_KEY_HASHES", "")
    get_settings.cache_clear()
    try:
        with pytest.raises(RuntimeError, match="APP_API_KEY_HASHES"):
            create_app()
        monkeypatch.setenv("APP_API_KEY_HASHES", hash_key(KEY))
        get_settings.cache_clear()
        create_app()  # starts once a hash is configured
    finally:
        get_settings.cache_clear()
    assert "python -m app.keys new" in NO_KEYS


# ------------------------------------------------------------------ requests


async def test_health_stays_open_without_a_key():
    async with client(KEY) as c:
        r = await c.get("/health")
    assert r.status_code == 200 and r.json()["ok"] is True


@pytest.mark.parametrize("sent", [None, "", "wrong", "avn_short", "x" * 47])
async def test_missing_or_malformed_key_is_401(sent):
    headers = {} if sent is None else {"X-API-Key": sent}
    async with client(KEY, headers=headers) as c:
        assert_unauthorized(await c.post("/ask", json=ASK))


async def test_unknown_well_formed_key_is_401_with_the_same_message():
    async with client(KEY, headers={"X-API-Key": OTHER}) as c:
        assert_unauthorized(await c.post("/ask", json=ASK))


async def test_valid_key_reaches_the_endpoint():
    async with client(KEY, headers={"X-API-Key": KEY}) as c:
        r = await c.post("/ask", json=ASK)
    assert r.status_code == 200
    # No real provider is configured yet: the call fails soft, but auth let it through.
    assert Envelope.model_validate(r.json()).error.code == ErrorCode.provider_error


@pytest.mark.parametrize(("method", "path"), [
    ("POST", "/describe"), ("POST", "/ask"), ("POST", "/screen/summarize"),
    ("POST", "/intent"), ("POST", "/faces/enroll"), ("POST", "/faces/match"),
    ("GET", "/route"), ("POST", "/sos"),
])
async def test_every_endpoint_except_health_needs_a_key(method, path):
    async with client(KEY) as c:
        r = await c.request(method, path, json={} if method == "POST" else None)
    assert_unauthorized(r)


async def test_rotation_and_revocation():
    async with client(KEY, OTHER) as c:
        for k in (KEY, OTHER):
            assert (await c.post("/ask", json=ASK, headers={"X-API-Key": k})).status_code == 200
    async with client(OTHER) as c:  # KEY's hash removed = revoked
        assert_unauthorized(await c.post("/ask", json=ASK, headers={"X-API-Key": KEY}))


async def test_mock_scenario_header_cannot_bypass_or_fake_auth():
    async with client(KEY, headers={"X-Mock-Scenario": "ok"}) as c:
        assert_unauthorized(await c.post("/ask", json=ASK))
    async with client(KEY, headers={"X-API-Key": KEY, "X-Mock-Scenario": "unauthorized"}) as c:
        assert (await c.post("/ask", json=ASK)).status_code == 200


async def test_mock_mode_needs_no_key():
    async with client(mock_mode=True) as c:
        r = await c.post("/ask", json=ASK)
    assert r.status_code == 200 and r.json()["ok"] is True


async def test_logs_hold_key_id_never_the_key(caplog):
    caplog.set_level(logging.INFO, logger="avn")
    async with client(KEY, headers={"X-API-Key": KEY}) as c:
        await c.post("/ask", json=ASK)
    async with client(KEY, headers={"X-API-Key": OTHER}) as c:
        await c.post("/ask", json=ASK)
    text = caplog.text
    assert KEY not in text and OTHER not in text and "avn_" not in text
    lines = [json.loads(r.getMessage()) for r in caplog.records if r.getMessage().startswith("{")]
    assert any(line.get("key_id") == key_id(hash_key(KEY)) for line in lines)
    assert not any(line.get("key_id") == key_id(hash_key(OTHER)) for line in lines)


async def test_http_error_headers_are_kept_for_retry_after():
    app = create_app()

    @app.get("/_probe")
    async def probe():
        raise HTTPException(status_code=429, headers={"Retry-After": "7"})

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app),
                                 base_url="http://test") as c:
        r = await c.get("/_probe")
    assert r.status_code == 429 and r.headers["Retry-After"] == "7"
    assert r.json()["error"]["code"] == "rate_limited"
