CREATE TABLE IF NOT EXISTS yuki_diagnostics_consent (account_id TEXT PRIMARY KEY, enabled INTEGER NOT NULL CHECK(enabled IN(0,1)));
CREATE TABLE IF NOT EXISTS yuki_diagnostics_daily (account_id TEXT NOT NULL, day TEXT NOT NULL, kind TEXT NOT NULL CHECK(kind IN('chat','credential_block','feedback_good','feedback_bad')), hits INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(account_id,day,kind));
CREATE TABLE IF NOT EXISTS yuki_diagnostics_audit (id INTEGER PRIMARY KEY AUTOINCREMENT, actor_id TEXT NOT NULL, target_id TEXT NOT NULL, created_at INTEGER NOT NULL DEFAULT(unixepoch()));
