"""X-API-Key check for every endpoint except /health (TD-005, WS22-04).

A FastAPI dependency, attached per router in main.py, so /health stays open. It runs before
the endpoint's own dependencies (mock scenario, provider), so X-Mock-Scenario can never bypass
or fake it. With MOCK_MODE=true auth is off, so Android can test with no setup.

Missing, malformed, unknown and revoked keys all give the same 401 `unauthorized` envelope;
the reason is never revealed. Only a short key id (first 8 hex chars of the hash) is kept on
the request for logging; the key itself is never stored or logged.
"""

import hmac
from typing import Annotated

from fastapi import Depends, Header, HTTPException, Request

from app.core.config import Settings, get_settings
from app.keys import hash_key, is_well_formed, key_id


def require_api_key(
    request: Request,
    settings: Annotated[Settings, Depends(get_settings)],
    x_api_key: Annotated[str | None, Header()] = None,
) -> None:
    if settings.mock_mode:
        return
    digest = hash_key(x_api_key) if x_api_key and is_well_formed(x_api_key) else ""
    # Compare against every stored hash, without stopping early, in constant time.
    matched = False
    for stored in settings.api_key_hashes:
        matched |= hmac.compare_digest(digest or "0" * 64, stored)
    if not (digest and matched):
        raise HTTPException(status_code=401)
    request.state.key_id = key_id(digest)
