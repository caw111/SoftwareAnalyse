CREATE TABLE work_merge (
 id VARCHAR(36) PRIMARY KEY, source_id VARCHAR(36) NOT NULL UNIQUE REFERENCES work(id), target_id VARCHAR(36) NOT NULL REFERENCES work(id),
 revision BIGINT NOT NULL, request_key VARCHAR(100) NOT NULL UNIQUE, request_hash VARCHAR(64) NOT NULL,
 source_revision BIGINT NOT NULL, target_revision BIGINT NOT NULL, actor_id VARCHAR(36) NOT NULL REFERENCES app_user(id),
 reason VARCHAR(2000) NOT NULL, evidence_url VARCHAR(2048) NOT NULL, before_json TEXT NOT NULL, after_json TEXT NOT NULL, created_at BIGINT NOT NULL,
 CHECK(source_id<>target_id)
);
CREATE TABLE work_redirect_current (
 source_id VARCHAR(36) PRIMARY KEY REFERENCES work(id), target_id VARCHAR(36) NOT NULL REFERENCES work(id), CHECK(source_id<>target_id)
);
CREATE TABLE work_key_alias (
 canonical_key VARCHAR(500) PRIMARY KEY, work_id VARCHAR(36) NOT NULL REFERENCES work(id), created_revision BIGINT NOT NULL
);
CREATE TABLE work_source_link (
 source_id VARCHAR(36) NOT NULL REFERENCES source_record(id), work_id VARCHAR(36) NOT NULL REFERENCES work(id), revision BIGINT NOT NULL,
 PRIMARY KEY(source_id,work_id)
);
CREATE TABLE work_identifier_alias (
 identifier_value VARCHAR(300) NOT NULL, work_id VARCHAR(36) NOT NULL REFERENCES work(id), revision BIGINT NOT NULL,
 PRIMARY KEY(identifier_value,work_id)
);
CREATE TABLE merge_outcome_archive (
 id VARCHAR(36) PRIMARY KEY, merge_id VARCHAR(36) NOT NULL REFERENCES work_merge(id), user_id VARCHAR(36) NOT NULL REFERENCES app_user(id),
 former_work_id VARCHAR(36) NOT NULL REFERENCES work(id), former_binding_id BIGINT NOT NULL, scholar_id VARCHAR(80) NOT NULL REFERENCES scholar(id),
 title VARCHAR(1000) NOT NULL, contribution_role VARCHAR(40) NOT NULL, personal_tags VARCHAR(500) NOT NULL, personal_note VARCHAR(4000) NOT NULL,
 display_order INTEGER NOT NULL, annotation_version INTEGER NOT NULL, archived_at BIGINT NOT NULL
);
CREATE INDEX merge_archive_owner_idx ON merge_outcome_archive(user_id,archived_at);
