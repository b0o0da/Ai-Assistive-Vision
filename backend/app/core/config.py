from functools import lru_cache
from pathlib import Path
from typing import Literal

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

from app.keys import HASH_PATTERN


class Settings(BaseSettings):
    """Settings from the environment (or the repo-root .env). Keys never live in code."""

    model_config = SettingsConfigDict(
        env_file=("../.env", ".env"),
        env_file_encoding="utf-8",
        extra="ignore",
        # A config error must never print a value: it may be a key or a secret.
        hide_input_in_errors=True,
    )

    mock_mode: bool = True
    vlm_provider: Literal["anthropic", "gemini"] = "anthropic"
    vlm_api_key: str = ""
    maps_api_key: str = ""
    database_url: str = "postgresql+psycopg://avn:avn@db:5432/avn"
    # SHA-256 hex digests of the per-install keys accepted in X-API-Key, comma-separated
    # (TD-005). Several at once allow rotation; remove a hash to revoke. Issue keys with
    # `python -m app.keys new`. Required when MOCK_MODE=false; ignored in mock mode.
    app_api_key_hashes: str = ""
    # Hard ceiling for any provider call. Each endpoint also has its own budget below; the
    # gateway uses the smaller of the two (WS22-07).
    provider_timeout_s: float = Field(default=4.0, gt=0, le=30)
    # Per-endpoint time budgets inside the 1.5-4 s cloud target (docs/architecture.md WS-22).
    # Override with ENDPOINT_BUDGETS_S='{"describe": 3.5}' (JSON). Unknown endpoints: ceiling.
    endpoint_budgets_s: dict[str, float] = Field(
        default_factory=lambda: {
            "describe": 4.0,
            "ask": 4.0,
            "screen_summarize": 4.0,
            "intent": 3.0,
            "route": 3.0,
            "faces_enroll": 2.0,
            "faces_match": 1.5,
            "sos": 2.0,
        }
    )
    # Request bodies above this are refused with 413 before parsing. 600 KB covers the
    # contract's 400,000-char base64 image plus the other fields (WS22-07).
    max_body_bytes: int = Field(default=600_000, gt=0)
    log_level: str = "info"
    # Canned responses for MOCK_MODE. Defaults to the repo's contracts/fixtures/api; the Docker
    # image gets them through a read-only volume (see docker-compose.yml).
    mock_fixtures_dir: Path = Path(__file__).resolve().parents[3] / "contracts" / "fixtures" / "api"

    def budget_for(self, endpoint: str) -> float:
        """Seconds the gateway waits for this endpoint's provider: never above the ceiling."""
        budget = self.endpoint_budgets_s.get(endpoint, self.provider_timeout_s)
        return min(max(budget, 0.001), self.provider_timeout_s)

    @field_validator("app_api_key_hashes")
    @classmethod
    def _hashes_are_sha256(cls, value: str) -> str:
        for item in (h.strip().lower() for h in value.split(",")):
            if item and not HASH_PATTERN.match(item):
                # Never echo the value: it may be a raw key pasted by mistake.
                raise ValueError("APP_API_KEY_HASHES must hold SHA-256 hex digests, not keys")
        return value

    @property
    def api_key_hashes(self) -> frozenset[str]:
        return frozenset(h.strip().lower() for h in self.app_api_key_hashes.split(",") if h.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
