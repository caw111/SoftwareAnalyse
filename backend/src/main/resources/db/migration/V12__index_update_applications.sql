ALTER TABLE claim DROP CONSTRAINT claim_kind_allowed;
ALTER TABLE claim ADD CONSTRAINT claim_kind_allowed CHECK (kind IN ('IDENTITY','PORTAL','OUTCOME','REVOKE','INSTITUTION','PORTAL_NEW','SUPPLEMENT','INDEX'));
ALTER TABLE crawl_task ADD COLUMN direct_scope_json TEXT NOT NULL DEFAULT '{}';
ALTER TABLE crawl_task ADD COLUMN invalid_excluded INTEGER NOT NULL DEFAULT 0;
ALTER TABLE source_record ALTER COLUMN source_key TYPE VARCHAR(300);
ALTER TABLE source_head ALTER COLUMN source_key TYPE VARCHAR(300);
ALTER TABLE work ALTER COLUMN primary_source_key TYPE VARCHAR(300);
CREATE TABLE index_application (
 claim_id VARCHAR(36) PRIMARY KEY REFERENCES claim(id), scope_json TEXT NOT NULL, request_key VARCHAR(64) NOT NULL,
 processing_version INTEGER NOT NULL DEFAULT 0, current_task_id VARCHAR(36) REFERENCES crawl_task(id),
 selected_work_id VARCHAR(36) REFERENCES work(id), selection_reason VARCHAR(2000),
 probe_json TEXT NOT NULL DEFAULT '{}', probe_scope_hash VARCHAR(64), probed_at BIGINT
);
CREATE TABLE index_task_link (
 claim_id VARCHAR(36) NOT NULL REFERENCES claim(id), sequence_no INTEGER NOT NULL,
 task_id VARCHAR(36) NOT NULL UNIQUE REFERENCES crawl_task(id), created_at BIGINT NOT NULL,
 PRIMARY KEY(claim_id,sequence_no)
);
