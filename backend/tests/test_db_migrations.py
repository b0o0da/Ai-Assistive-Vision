"""WS23-01 (AVN-151): migrations apply up and down on an empty SQLite DB, no ORM needed."""

import sqlite3
from pathlib import Path

import pytest

from app.db import migrate
from app.db.migrate import MigrationError, SqliteDatabase

EXPECTED_TABLES = {"users", "known_people", "settings", "request_history", "event_log"}
# Backend rule 8 and WS-28: no stored content. Any column with one of these words fails.
FORBIDDEN_COLUMN_WORDS = (
    "image",
    "frame",
    "photo",
    "screenshot",
    "audio",
    "transcript",
    "question",
    "answer",
    "screen_text",
    "notification_text",
    "embedding",
    "lat",
    "lon",
    "location",
    "body",
    "content",
)


@pytest.fixture
def db():
    database = SqliteDatabase(":memory:")
    yield database
    database.close()


def tables(db: SqliteDatabase) -> set[str]:
    rows = db.execute("SELECT name FROM sqlite_master WHERE type = 'table'")
    return {name for (name,) in rows} - {"schema_migrations", "sqlite_sequence"}


def columns(db: SqliteDatabase, table: str) -> list[str]:
    return [row[1] for row in db.execute(f"PRAGMA table_info({table})")]


def seed_user(db: SqliteDatabase, user_id: str = "u1") -> None:
    db.execute("INSERT INTO users (id, api_key_hash) VALUES (?, ?)", (user_id, f"hash-{user_id}"))


def test_migration_files_are_complete_and_numbered():
    loaded = migrate.load_migrations()
    assert [m.version for m in loaded] == list(range(1, len(loaded) + 1))
    assert all(m.up_sql.strip() and m.down_sql.strip() for m in loaded)


def test_up_creates_schema_and_records_version(db):
    assert migrate.current_version(db) == 0
    version = migrate.upgrade(db)
    assert version == migrate.load_migrations()[-1].version
    assert migrate.current_version(db) == version
    assert EXPECTED_TABLES <= tables(db)


def test_up_is_idempotent(db):
    first = migrate.upgrade(db)
    assert migrate.upgrade(db) == first
    assert db.execute("SELECT COUNT(*) FROM schema_migrations")[0][0] == first


def test_down_to_zero_leaves_empty_schema(db):
    migrate.upgrade(db)
    assert migrate.downgrade(db, 0) == 0
    assert tables(db) == set()
    assert migrate.current_version(db) == 0


def test_up_down_up_round_trip(db):
    migrate.upgrade(db)
    migrate.downgrade(db, 0)
    migrate.upgrade(db)
    assert EXPECTED_TABLES <= tables(db)


def test_no_content_columns(db):
    migrate.upgrade(db)
    for table in tables(db):
        for column in columns(db, table):
            for word in FORBIDDEN_COLUMN_WORDS:
                assert word not in column.split("_") and word != column, (
                    f"{table}.{column} looks like stored content ({word})"
                )


def test_deleting_user_cascades_to_people_and_settings(db):
    migrate.upgrade(db)
    seed_user(db)
    db.execute(
        "INSERT INTO known_people (id, user_id, display_name, consent_at) "
        "VALUES ('p1', 'u1', 'Sara', CURRENT_TIMESTAMP)"
    )
    db.execute("INSERT INTO settings (user_id, key, value) VALUES ('u1', 'speech_rate', '1.0')")
    db.execute(
        "INSERT INTO request_history (request_id, user_id, endpoint, status_code, latency_ms) "
        "VALUES ('r1', 'u1', '/describe', 200, 812)"
    )
    db.execute("DELETE FROM users WHERE id = 'u1'")
    assert db.execute("SELECT COUNT(*) FROM known_people")[0][0] == 0
    assert db.execute("SELECT COUNT(*) FROM settings")[0][0] == 0
    # History keeps the anonymous metrics row, unlinked from the deleted user.
    assert db.execute("SELECT user_id FROM request_history WHERE request_id = 'r1'") == [(None,)]


def test_known_person_needs_consent_time(db):
    migrate.upgrade(db)
    seed_user(db)
    with pytest.raises(sqlite3.IntegrityError):
        db.execute(
            "INSERT INTO known_people (id, user_id, display_name) VALUES ('p1', 'u1', 'Sara')"
        )


@pytest.mark.parametrize(
    ("column", "value"),
    [("distance_band", "3m"), ("side", "behind"), ("decision", "maybe"), ("source", "web")],
)
def test_event_log_enforces_contract_enums(db, column, value):
    migrate.upgrade(db)
    row = {"id": "e1", "source": "camera", "type": "obstacle_ahead", "decision": "spoken"}
    row[column] = value
    names = ", ".join(row)
    marks = ", ".join("?" for _ in row)
    with pytest.raises(sqlite3.IntegrityError):
        db.execute(f"INSERT INTO event_log ({names}) VALUES ({marks})", tuple(row.values()))


def test_failed_migration_rolls_back(db):
    good = migrate.load_migrations()
    bad = migrate.Migration(
        len(good) + 1,
        "broken",
        "CREATE TABLE half_done (id TEXT); CREATE TABLE oops (",
        "SELECT 1;",
    )
    migrate.upgrade(db, migrations=good)
    with pytest.raises(sqlite3.Error):
        migrate.upgrade(db, migrations=[*good, bad])
    assert "half_done" not in tables(db)
    assert migrate.current_version(db) == good[-1].version


def test_invalid_target_is_rejected(db):
    with pytest.raises(MigrationError):
        migrate.upgrade(db, target=999)
    with pytest.raises(MigrationError):
        migrate.downgrade(db, target=1)


def test_loader_rejects_missing_down_and_gaps(tmp_path: Path):
    (tmp_path / "0001_a.up.sql").write_text("SELECT 1;")
    with pytest.raises(MigrationError, match="both"):
        migrate.load_migrations(tmp_path)
    (tmp_path / "0001_a.down.sql").write_text("SELECT 1;")
    (tmp_path / "0003_c.up.sql").write_text("SELECT 1;")
    (tmp_path / "0003_c.down.sql").write_text("SELECT 1;")
    with pytest.raises(MigrationError, match="gap"):
        migrate.load_migrations(tmp_path)


def test_cli_up_status_down(tmp_path: Path, capsys):
    url = f"sqlite:///{tmp_path / 'avn.db'}"
    latest = migrate.load_migrations()[-1].version
    assert migrate.main(["up", "--url", url]) == 0
    assert f"schema version {latest}" in capsys.readouterr().out
    assert migrate.main(["status", "--url", url]) == 0
    assert migrate.main(["down", "--url", url]) == 0
    assert "schema version 0" in capsys.readouterr().out.splitlines()[-1]


def test_connect_rejects_unknown_url():
    with pytest.raises(MigrationError):
        migrate.connect("mysql://nope")
