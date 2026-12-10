CREATE TABLE openalex_quota_account (
 id VARCHAR(36) PRIMARY KEY,
 owner_id VARCHAR(36) UNIQUE REFERENCES app_user(id) ON DELETE CASCADE,
 sealed_key VARCHAR(3000),
 project_key_digest VARCHAR(64),
 checked_at BIGINT,
 status VARCHAR(30) NOT NULL,
 daily_budget_usd NUMERIC(24,12),
 daily_used_usd NUMERIC(24,12),
 daily_remaining_usd NUMERIC(24,12),
 resets_at BIGINT,
 CHECK ((id='project' AND owner_id IS NULL AND sealed_key IS NULL)
     OR (id<>'project' AND owner_id IS NOT NULL AND sealed_key IS NOT NULL))
);
INSERT INTO openalex_quota_account (id,status) VALUES ('project','UNCHECKED');
