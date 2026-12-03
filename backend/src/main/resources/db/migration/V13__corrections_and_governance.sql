ALTER TABLE claim DROP CONSTRAINT claim_kind_allowed;
ALTER TABLE claim ADD CONSTRAINT claim_kind_allowed CHECK (kind IN ('IDENTITY','PORTAL','OUTCOME','REVOKE','INSTITUTION','PORTAL_NEW','SUPPLEMENT','INDEX','CORRECTION'));
CREATE TABLE correction_application (
 claim_id VARCHAR(36) PRIMARY KEY REFERENCES claim(id), work_id VARCHAR(36) NOT NULL REFERENCES work(id),
 base_revision BIGINT NOT NULL, proposal_json TEXT NOT NULL, evidence_url VARCHAR(2048) NOT NULL,
 published_revision BIGINT
);
CREATE TABLE governance_change (
 id VARCHAR(36) PRIMARY KEY, work_id VARCHAR(36) NOT NULL REFERENCES work(id),
 base_revision BIGINT NOT NULL, published_revision BIGINT NOT NULL,
 before_json TEXT NOT NULL, after_json TEXT NOT NULL,
 actor_id VARCHAR(36) NOT NULL REFERENCES app_user(id), reason VARCHAR(2000) NOT NULL,
 evidence_url VARCHAR(2048) NOT NULL, created_at BIGINT NOT NULL
);
ALTER TABLE metadata_conflict ADD COLUMN version INTEGER NOT NULL DEFAULT 0;
ALTER TABLE metadata_conflict ADD COLUMN resolved_by VARCHAR(36) REFERENCES app_user(id);
ALTER TABLE metadata_conflict ADD COLUMN resolution_reason VARCHAR(2000);
ALTER TABLE metadata_conflict ADD COLUMN resolved_at BIGINT;
ALTER TABLE metadata_conflict ADD COLUMN resolved_revision BIGINT;
ALTER TABLE metadata_conflict ADD COLUMN observed_work_revision BIGINT;
ALTER TABLE metadata_conflict ADD COLUMN candidate_json TEXT;
UPDATE metadata_conflict SET observed_work_revision=(SELECT revision FROM work WHERE id=metadata_conflict.work_id);
UPDATE metadata_conflict SET candidate_json=(SELECT normalized_json FROM source_record WHERE id=metadata_conflict.source_id);
