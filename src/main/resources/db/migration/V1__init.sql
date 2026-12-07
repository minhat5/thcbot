CREATE TABLE IF NOT EXISTS guild_settings (
    guild_id                INTEGER PRIMARY KEY,
    dj_role_id              INTEGER,
    default_volume          INTEGER,
    music_channel_id        INTEGER,
    antiscam_enabled        INTEGER,
    mod_log_channel_id      INTEGER,
    strict_mode             INTEGER,
    suspicious_threshold    INTEGER,
    likely_scam_threshold   INTEGER,
    scam_threshold          INTEGER,
    timeout_likely_scam_sec INTEGER,
    timeout_scam_sec        INTEGER,
    updated_at              TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS guild_whitelist (
    guild_id    INTEGER NOT NULL,
    target_type TEXT    NOT NULL CHECK (target_type IN ('ROLE', 'CHANNEL')),
    target_id   INTEGER NOT NULL,
    PRIMARY KEY (guild_id, target_type, target_id)
);

CREATE TABLE IF NOT EXISTS guild_domain_list (
    guild_id   INTEGER NOT NULL,
    domain     TEXT    NOT NULL,
    list_type  TEXT    NOT NULL CHECK (list_type IN ('ALLOW', 'BLOCK')),
    added_by   INTEGER NOT NULL,
    created_at TEXT    NOT NULL,
    PRIMARY KEY (guild_id, domain)
);

CREATE TABLE IF NOT EXISTS moderation_log (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    guild_id        INTEGER NOT NULL,
    user_id         INTEGER NOT NULL,
    channel_id      INTEGER NOT NULL,
    rule_ids        TEXT    NOT NULL,
    score           INTEGER NOT NULL,
    severity        TEXT    NOT NULL,
    action          TEXT    NOT NULL,
    domains         TEXT    NOT NULL,
    content_snippet TEXT    NOT NULL,
    created_at      TEXT    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_moderation_log_guild_created
    ON moderation_log (guild_id, created_at);

CREATE INDEX IF NOT EXISTS idx_moderation_log_created
    ON moderation_log (created_at);
