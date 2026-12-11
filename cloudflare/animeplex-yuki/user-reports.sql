CREATE TABLE IF NOT EXISTS yuki_user_reports (id INTEGER PRIMARY KEY AUTOINCREMENT, account_id TEXT NOT NULL, excerpt TEXT NOT NULL CHECK(length(excerpt)<=500), created_at INTEGER NOT NULL DEFAULT(unixepoch()));
CREATE INDEX IF NOT EXISTS yuki_user_reports_account ON yuki_user_reports(account_id,created_at);
