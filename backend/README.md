# AVN backend

Thin FastAPI service between the Android app and paid cloud services. Rules: `backend/CLAUDE.md`. Contract: `docs/api-contract.md` and `contracts/`.

## Status

All 9 contract endpoints answer in mock mode (WS22-01): `GET /health`, `POST /describe`, `/ask`, `/screen/summarize`, `/intent`, `GET /route`, `POST /faces/enroll`, `/faces/match`, `/sos`. With `MOCK_MODE=true` each one returns the data of `contracts/fixtures/api/<endpoint>.ok.json`.

`X-API-Key` auth is on for every endpoint except `/health` when `MOCK_MODE=false` (WS22-04, TD-005); see "API keys" below.

Still to build, from `docs/claude-code/backend-prompts.md`: per-key rate limit (WS22-05), image decode and size checks (WS22-07), real providers (B2), database and faces (B3), route proxy (B4), deploy (B5). With `MOCK_MODE=false` every endpoint except `/health` answers with its spoken fallback until a real provider exists.

## Mock scenarios

Send `X-Mock-Scenario` to rehearse the failure paths. It is honoured only when `MOCK_MODE=true`.

| Value | What the server does | Envelope |
| --- | --- | --- |
| `ok` (or no header) | Returns the endpoint's fixture | `ok:true, fallback:false` |
| `timeout` | Waits past `PROVIDER_TIMEOUT_S` | `fallback:true`, error `timeout` |
| `error` | Provider fails | `fallback:true`, error `provider_error` |
| `empty` | Provider returns nothing | `fallback:true`, error `null` |
| anything else | Refuses the request | HTTP 400, `ok:false`, error `bad_request` |

`/faces/match` never falls back: a failed match is returned as unknown (`match: null`). A `screen_type` of `blocked` is refused with "I can't read this screen." and `/faces/enroll` without `consent: true` is refused, in every mode.

```bash
curl -X POST localhost:8000/ask -H "Content-Type: application/json" -H "X-Mock-Scenario: timeout" \
  -d @../contracts/fixtures/api/ask.request.json
```

## Run

```bash
cp ../.env.example ../.env       # keep MOCK_MODE=true until you have keys
docker compose up --build        # http://localhost:8000/docs
```

Without Docker (Python 3.12+):

```bash
python -m venv .venv && source .venv/bin/activate
pip install -e ".[dev]"
ruff check . && pytest
uvicorn app.main:app --reload
```

## API keys

Per-install keys, as decided in `docs/decisions/TD-005-backend-auth.md`.

- Issue a key: `cd backend && python -m app.keys new`. It prints the key once (`avn_` + 43 characters) and its SHA-256 hash. Enter the key in the phone's settings, append the hash to `APP_API_KEY_HASHES` (comma-separated), restart the backend. Do not save the key anywhere else.
- Hash an existing key: `python -m app.keys hash` and paste the key on stdin.
- Rotate: add the new hash, update the phone, then remove the old hash. Revoke: remove the hash.
- `MOCK_MODE=false` with no hash: the server refuses to start. `MOCK_MODE=true`: auth is off, so Android can test with no setup.
- A missing, malformed, unknown or revoked key gets `401` with error `unauthorized` (not retryable) and the same spoken message. `X-Mock-Scenario` is ignored outside mock mode, so it can never bypass auth.
- Logs carry `key_id` (first 8 hex characters of the hash), never the key. The CI secret scan has a rule for the `avn_` key format (`.gitleaks.toml`).
