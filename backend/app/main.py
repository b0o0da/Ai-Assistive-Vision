"""AVN backend app factory.

The 9 contract endpoints with envelope, request ids and fail-soft error handlers.
MOCK_MODE=true answers from contracts/fixtures/api (X-Mock-Scenario picks ok, timeout, error
or empty). Every endpoint except /health needs X-API-Key when MOCK_MODE=false (TD-005,
WS22-04). Real providers (B2 to B4) and deploy (B5) come later:
docs/claude-code/backend-prompts.md.
"""

import logging

from fastapi import Depends, FastAPI
from fastapi.exceptions import RequestValidationError
from starlette.exceptions import HTTPException as StarletteHTTPException

from app import __version__
from app.core.auth import require_api_key
from app.core.config import get_settings
from app.core.middleware import (
    BodySizeLimit,
    http_error_handler,
    request_context,
    unhandled_error_handler,
    validation_error_handler,
)
from app.routers import faces, health, intent, route, screen, sos, vision

NO_KEYS = (
    "MOCK_MODE=false needs at least one key hash in APP_API_KEY_HASHES "
    "(issue one with: python -m app.keys new)."
)


def create_app() -> FastAPI:
    settings = get_settings()
    if not settings.mock_mode and not settings.api_key_hashes:
        # Refuse to start rather than serve paid endpoints that nobody can call, or worse.
        raise RuntimeError(NO_KEYS)
    logging.basicConfig(level=settings.log_level.upper(), format="%(message)s")

    app = FastAPI(title="AVN backend", version=__version__)
    app.middleware("http")(request_context)
    # Added last, so it runs first: oversize bodies are refused before anything else reads them.
    app.add_middleware(BodySizeLimit, max_bytes=settings.max_body_bytes)
    app.add_exception_handler(RequestValidationError, validation_error_handler)
    app.add_exception_handler(StarletteHTTPException, http_error_handler)
    app.add_exception_handler(Exception, unhandled_error_handler)
    app.include_router(health.router)  # open: no key needed
    for module in (vision, screen, intent, route, faces, sos):
        app.include_router(module.router, dependencies=[Depends(require_api_key)])
    return app


app = create_app()
