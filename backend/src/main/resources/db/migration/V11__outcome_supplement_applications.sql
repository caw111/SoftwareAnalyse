ALTER TABLE claim DROP CONSTRAINT claim_kind_allowed;
ALTER TABLE claim ADD CONSTRAINT claim_kind_allowed CHECK (kind IN ('IDENTITY','PORTAL','OUTCOME','REVOKE','INSTITUTION','PORTAL_NEW','SUPPLEMENT'));
CREATE TABLE outcome_application (
 claim_id VARCHAR(36) PRIMARY KEY REFERENCES claim(id), work_json TEXT NOT NULL,
 approved_work_id VARCHAR(36) REFERENCES work(id), published_revision BIGINT
);
