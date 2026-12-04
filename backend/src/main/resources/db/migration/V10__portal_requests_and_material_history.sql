ALTER TABLE claim DROP CONSTRAINT claim_kind_allowed;
ALTER TABLE claim ADD CONSTRAINT claim_kind_allowed CHECK (kind IN ('IDENTITY','PORTAL','OUTCOME','REVOKE','INSTITUTION','PORTAL_NEW'));
ALTER TABLE claim ADD COLUMN predecessor_id VARCHAR(36) REFERENCES claim(id);
CREATE INDEX claim_predecessor_idx ON claim(predecessor_id);

CREATE TABLE portal_application (
 claim_id VARCHAR(36) PRIMARY KEY REFERENCES claim(id),
 name VARCHAR(100) NOT NULL, institution_id VARCHAR(80) NOT NULL REFERENCES institution(id),
 bio VARCHAR(2000) NOT NULL, source_url VARCHAR(2048) NOT NULL, orcid VARCHAR(19) NOT NULL,
 simulated BOOLEAN NOT NULL, approved_scholar_id VARCHAR(80) REFERENCES scholar(id), resolution VARCHAR(100)
);
CREATE TABLE scholar_profile (
 scholar_id VARCHAR(80) PRIMARY KEY REFERENCES scholar(id), orcid VARCHAR(19) NOT NULL, source_url VARCHAR(2048) NOT NULL
);
CREATE TABLE portal_registry_lock (id INTEGER PRIMARY KEY);
INSERT INTO portal_registry_lock VALUES(1);

CREATE TABLE claim_material (
 claim_id VARCHAR(36) NOT NULL REFERENCES claim(id), material_version INTEGER NOT NULL,
 evidence TEXT NOT NULL, details_json TEXT NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(claim_id,material_version)
);
INSERT INTO claim_material SELECT id,material_version,evidence,'{}',updated_at FROM claim;
CREATE TABLE claim_event (
 claim_id VARCHAR(36) NOT NULL REFERENCES claim(id), version INTEGER NOT NULL,
 actor_id VARCHAR(36) REFERENCES app_user(id), action VARCHAR(80) NOT NULL,
 before_state VARCHAR(30), after_state VARCHAR(30) NOT NULL, reason VARCHAR(2000) NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(claim_id,version)
);
INSERT INTO claim_event SELECT id,version,NULL,'MIGRATION_SNAPSHOT',NULL,state,'V10迁移时状态快照，早期变更保留在审计记录中',updated_at FROM claim;
