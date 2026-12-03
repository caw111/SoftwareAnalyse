ALTER TABLE work ADD COLUMN lifecycle_state VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK(lifecycle_state IN ('ACTIVE','RETRACTED','DELETED'));
ALTER TABLE work ADD COLUMN pre_delete_state VARCHAR(20) CHECK(pre_delete_state IN ('ACTIVE','RETRACTED'));
ALTER TABLE work_revision ADD COLUMN lifecycle_state VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK(lifecycle_state IN ('ACTIVE','RETRACTED','DELETED'));
CREATE TABLE lifecycle_change (
 id VARCHAR(36) PRIMARY KEY, work_id VARCHAR(36) NOT NULL REFERENCES work(id), request_key VARCHAR(100) NOT NULL UNIQUE,
 request_hash VARCHAR(64) NOT NULL, base_revision BIGINT NOT NULL, revision BIGINT NOT NULL,
 before_state VARCHAR(20) NOT NULL, after_state VARCHAR(20) NOT NULL,
 actor_id VARCHAR(36) NOT NULL REFERENCES app_user(id), reason VARCHAR(2000) NOT NULL,
 evidence_url VARCHAR(2048) NOT NULL, before_json TEXT NOT NULL, after_json TEXT NOT NULL, created_at BIGINT NOT NULL
);
CREATE INDEX lifecycle_change_work_idx ON lifecycle_change(work_id,revision);
