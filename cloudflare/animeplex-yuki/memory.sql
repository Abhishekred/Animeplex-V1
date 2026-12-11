CREATE TABLE IF NOT EXISTS yuki_memory (account_id TEXT NOT NULL, fact TEXT NOT NULL, created_at INTEGER NOT NULL DEFAULT (unixepoch()), PRIMARY KEY(account_id,fact));
CREATE TABLE IF NOT EXISTS yuki_memory_settings (account_id TEXT PRIMARY KEY, enabled INTEGER NOT NULL DEFAULT 1 CHECK(enabled IN (0,1)));
CREATE INDEX IF NOT EXISTS yuki_memory_recent ON yuki_memory(account_id,created_at DESC);
