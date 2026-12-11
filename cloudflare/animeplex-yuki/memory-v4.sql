ALTER TABLE yuki_memory_settings ADD COLUMN auto_enabled INTEGER NOT NULL DEFAULT 0 CHECK(auto_enabled IN (0,1));
CREATE TABLE IF NOT EXISTS yuki_auto_facts (account_id TEXT NOT NULL, preference_key TEXT NOT NULL, fact TEXT NOT NULL, PRIMARY KEY(account_id,preference_key));
