"""Plain-SQL migration runner (WS23-01, AVN-151).

Migrations live in ``app/db/migrations`` as numbered pairs::

    0001_initial_schema.up.sql
    0001_initial_schema.down.sql

The runner does not import any ORM or app model, so the schema can be rebuilt from
these files alone. Applied versions are recorded in ``schema_migrations``. Each
migration runs in its own transaction: a failing migration leaves the previous version.

Usage (from backend/)::

    python -m app.db.migrate status
    python -m app.db.migrate up                 # to the latest version
    python -m app.db.migrate down --target 0    # roll everything back
    python -m app.db.migrate up --url sqlite:///avn.db

Inside Docker: ``docker compose exec api python -m app.db.migrate up``
(reads ``DATABASE_URL``; PostgreSQL needs the ``db`` extra: ``pip install .[db]``).
"""

from __future__ import annotations

import argparse
import os
import re
import sqlite3
import sys
from collections.abc import Iterator, Sequence
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Protocol

MIGRATIONS_DIR = Path(__file__).with_name("migrations")
_FILE_RE = re.compile(r"^(?P<version>\d{4})_(?P<name>[a-z0-9_]+)\.(?P<direction>up|down)\.sql$")

_VERSION_TABLE = (
    "CREATE TABLE IF NOT EXISTS schema_migrations ("
    " version INTEGER PRIMARY KEY,"
    " name TEXT NOT NULL,"
    " applied_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)"
)


class MigrationError(RuntimeError):
    """The migration set on disk or the requested target is invalid."""


@dataclass(frozen=True)
class Migration:
    version: int
    name: str
    up_sql: str
    down_sql: str


def load_migrations(directory: Path = MIGRATIONS_DIR) -> list[Migration]:
    """Read every migration pair, checking numbering has no gaps and every up has a down."""
    found: dict[int, dict[str, Any]] = {}
    for path in sorted(directory.glob("*.sql")):
        match = _FILE_RE.match(path.name)
        if not match:
            raise MigrationError(f"Unexpected file in migrations: {path.name}")
        version = int(match["version"])
        entry = found.setdefault(version, {"name": match["name"]})
        if entry["name"] != match["name"]:
            raise MigrationError(f"Version {version:04d} has two different names")
        entry[match["direction"]] = path.read_text(encoding="utf-8")

    migrations: list[Migration] = []
    for expected, version in enumerate(sorted(found), start=1):
        if version != expected:
            raise MigrationError(f"Migration numbering has a gap: expected {expected:04d}")
        entry = found[version]
        if "up" not in entry or "down" not in entry:
            raise MigrationError(f"Migration {version:04d} needs both .up.sql and .down.sql")
        migrations.append(Migration(version, entry["name"], entry["up"], entry["down"]))
    return migrations


def split_statements(sql: str) -> list[str]:
    """Split a migration file into statements. Comments are dropped.

    Kept deliberately simple: migrations must not contain ';' inside string literals
    or function bodies.
    """
    lines = [line.split("--", 1)[0] for line in sql.splitlines()]
    return [stmt.strip() for stmt in "\n".join(lines).split(";") if stmt.strip()]


class Database(Protocol):
    """Minimal DB-API wrapper so the runner works on SQLite and PostgreSQL alike."""

    def execute(self, sql: str, params: Sequence[Any] = ()) -> list[tuple[Any, ...]]: ...

    def transaction(self) -> Any: ...

    def close(self) -> None: ...


class SqliteDatabase:
    def __init__(self, path: str) -> None:
        self._conn = sqlite3.connect(path, isolation_level=None)
        self._conn.execute("PRAGMA foreign_keys = ON")

    @property
    def connection(self) -> sqlite3.Connection:
        return self._conn

    def execute(self, sql: str, params: Sequence[Any] = ()) -> list[tuple[Any, ...]]:
        return self._conn.execute(sql, tuple(params)).fetchall()

    @contextmanager
    def transaction(self) -> Iterator[None]:
        self._conn.execute("BEGIN")
        try:
            yield
        except BaseException:
            self._conn.execute("ROLLBACK")
            raise
        self._conn.execute("COMMIT")

    def close(self) -> None:
        self._conn.close()


class PostgresDatabase:
    def __init__(self, url: str) -> None:
        try:
            import psycopg
        except ImportError as exc:  # pragma: no cover - depends on the optional extra
            raise MigrationError("PostgreSQL needs psycopg: pip install '.[db]'") from exc
        try:
            self._conn = psycopg.connect(url, autocommit=True, connect_timeout=5)
        except psycopg.OperationalError as exc:
            # Never echo the URL: it may hold the database password.
            raise MigrationError("Cannot connect to PostgreSQL (check DATABASE_URL)") from exc

    def execute(self, sql: str, params: Sequence[Any] = ()) -> list[tuple[Any, ...]]:
        with self._conn.cursor() as cur:
            cur.execute(sql.replace("?", "%s"), tuple(params))
            return cur.fetchall() if cur.description else []

    @contextmanager
    def transaction(self) -> Iterator[None]:
        with self._conn.transaction():
            yield

    def close(self) -> None:
        self._conn.close()


def connect(url: str) -> Database:
    """Open ``sqlite:///path`` (``sqlite://`` alone means in memory) or ``postgresql[+psycopg]://``."""
    if url.startswith("sqlite://"):
        path = url.removeprefix("sqlite://").removeprefix("/") or ":memory:"
        return SqliteDatabase(path)
    if url.startswith(("postgresql://", "postgresql+psycopg://", "postgres://")):
        return PostgresDatabase(url.replace("postgresql+psycopg://", "postgresql://", 1))
    raise MigrationError("DATABASE_URL must start with sqlite:// or postgresql://")


def current_version(db: Database) -> int:
    db.execute(_VERSION_TABLE)
    rows = db.execute("SELECT MAX(version) FROM schema_migrations")
    return int(rows[0][0] or 0)


def upgrade(
    db: Database, target: int | None = None, migrations: list[Migration] | None = None
) -> int:
    """Apply pending migrations up to ``target`` (default: latest). Returns the new version."""
    migrations = load_migrations() if migrations is None else migrations
    latest = migrations[-1].version if migrations else 0
    target = latest if target is None else target
    if not 0 <= target <= latest:
        raise MigrationError(f"Target {target} is outside 0..{latest}")
    version = current_version(db)
    for migration in migrations:
        if version < migration.version <= target:
            with db.transaction():
                for statement in split_statements(migration.up_sql):
                    db.execute(statement)
                db.execute(
                    "INSERT INTO schema_migrations (version, name) VALUES (?, ?)",
                    (migration.version, migration.name),
                )
            version = migration.version
    return version


def downgrade(db: Database, target: int = 0, migrations: list[Migration] | None = None) -> int:
    """Revert applied migrations down to ``target`` (default: empty schema)."""
    migrations = load_migrations() if migrations is None else migrations
    version = current_version(db)
    if not 0 <= target <= version:
        raise MigrationError(f"Target {target} is outside 0..{version}")
    for migration in reversed(migrations):
        if target < migration.version <= version:
            with db.transaction():
                for statement in split_statements(migration.down_sql):
                    db.execute(statement)
                db.execute("DELETE FROM schema_migrations WHERE version = ?", (migration.version,))
            version = migration.version - 1
    return version


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="python -m app.db.migrate", description="Apply AVN SQL migrations."
    )
    parser.add_argument("command", choices=["up", "down", "status"])
    parser.add_argument("--target", type=int, default=None, help="version to stop at")
    parser.add_argument("--url", default=None, help="defaults to $DATABASE_URL")
    args = parser.parse_args(argv)

    url = args.url or os.environ.get("DATABASE_URL")
    if not url:
        parser.error("set DATABASE_URL or pass --url")
    try:
        db = connect(url)
    except MigrationError as exc:
        print(f"migration failed: {exc}", file=sys.stderr)
        return 1
    try:
        latest = load_migrations()[-1].version
        if args.command == "up":
            version = upgrade(db, args.target)
        elif args.command == "down":
            version = downgrade(db, 0 if args.target is None else args.target)
        else:
            version = current_version(db)
        print(f"schema version {version} (latest {latest})")
    except MigrationError as exc:
        print(f"migration failed: {exc}", file=sys.stderr)
        return 1
    finally:
        db.close()
    return 0


if __name__ == "__main__":  # pragma: no cover
    raise SystemExit(main())
