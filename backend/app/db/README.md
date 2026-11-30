# Database schema and migrations (WS-23)

Plain SQL migrations, no ORM. The files in `migrations/` are the source of truth for the schema.

| Version | File | What it adds |
| --- | --- | --- |
| 0001 | `0001_initial_schema` | `users`, `known_people`, `settings`, `request_history`, `event_log` |

Face embeddings (`face_embeddings`, pgvector) come in 0002 with WS23-02.

## Run

```
cd backend
pip install -e ".[db,dev]"
python -m app.db.migrate status                 # reads DATABASE_URL
python -m app.db.migrate up                     # to the latest version
python -m app.db.migrate down --target 0        # roll everything back
python -m app.db.migrate up --url sqlite:///avn.db
```

In Docker: `docker compose up -d` then `docker compose exec api python -m app.db.migrate up`.

## Rules

- Every version is a pair: `NNNN_name.up.sql` and `NNNN_name.down.sql`, numbered without gaps.
- Write portable SQL where possible (tests run the migrations on SQLite). PostgreSQL-only features
  such as `vector` columns go in their own migration and are tested against PostgreSQL.
- No `;` inside string literals or function bodies (the runner splits on `;`).
- Each migration runs in one transaction; a failure leaves the previous version.
- Never add a column that stores images, audio, screen or notification text, questions, answers,
  transcripts or coordinates (backend rule 8). `tests/test_db_migrations.py` checks column names.
- Never edit a migration that is already on `develop`; add a new one.
