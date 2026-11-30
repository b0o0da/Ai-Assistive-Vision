-- 0001 initial schema (WS23-01, AVN-151).
-- Portable SQL: runs unchanged on PostgreSQL 16 and on SQLite (tests).
-- Privacy (CLAUDE.md, backend rule 8): no column holds images, audio, screen text,
-- questions, answers, transcripts, embeddings or coordinates. Logs keep labels and numbers only.
-- Face embeddings (pgvector) arrive in migration 0002 (WS23-02).

CREATE TABLE users (
    id            TEXT PRIMARY KEY,
    api_key_hash  TEXT NOT NULL UNIQUE,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE known_people (
    id            TEXT PRIMARY KEY,
    user_id       TEXT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    display_name  TEXT NOT NULL CHECK (length(display_name) BETWEEN 1 AND 64),
    consent_at    TIMESTAMP NOT NULL,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_known_people_user ON known_people (user_id);

CREATE TABLE settings (
    user_id       TEXT NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    key           TEXT NOT NULL CHECK (length(key) BETWEEN 1 AND 64),
    value         TEXT NOT NULL CHECK (length(value) <= 512),
    updated_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, key)
);

CREATE TABLE request_history (
    request_id    TEXT PRIMARY KEY,
    user_id       TEXT REFERENCES users (id) ON DELETE SET NULL,
    endpoint      TEXT NOT NULL,
    status_code   INTEGER NOT NULL,
    fallback      BOOLEAN NOT NULL DEFAULT FALSE,
    latency_ms    INTEGER NOT NULL CHECK (latency_ms >= 0),
    provider      TEXT,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_request_history_created ON request_history (created_at);

CREATE TABLE event_log (
    id             TEXT PRIMARY KEY,
    user_id        TEXT REFERENCES users (id) ON DELETE CASCADE,
    source         TEXT NOT NULL
        CHECK (source IN ('camera', 'voice', 'screen', 'navigation', 'notification', 'system')),
    type           TEXT NOT NULL,
    label          TEXT CHECK (length(label) <= 64),
    side           TEXT CHECK (side IN ('left', 'center', 'right')),
    distance_band  TEXT CHECK (distance_band IN ('near', 'medium', 'far')),
    level          TEXT CHECK (level IN ('critical', 'warning', 'info')),
    risk           INTEGER CHECK (risk BETWEEN 0 AND 100),
    decision       TEXT NOT NULL CHECK (decision IN ('spoken', 'suppressed')),
    reason         TEXT,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_event_log_created ON event_log (created_at);
