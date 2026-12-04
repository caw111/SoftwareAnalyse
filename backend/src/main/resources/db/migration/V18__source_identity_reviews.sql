CREATE TABLE contributor_affiliation (
 work_id VARCHAR(36) NOT NULL REFERENCES work(id), position INTEGER NOT NULL,
 source_text VARCHAR(2000) NOT NULL, source_hash CHAR(64) NOT NULL,
 institution_id VARCHAR(80) NOT NULL REFERENCES institution(id),
 PRIMARY KEY(work_id,position,source_hash)
);
CREATE TABLE contributor_affiliation_revision (
 work_id VARCHAR(36) NOT NULL REFERENCES work(id), revision BIGINT NOT NULL, position INTEGER NOT NULL,
 source_text VARCHAR(2000) NOT NULL, source_hash CHAR(64) NOT NULL,
 institution_id VARCHAR(80) NOT NULL REFERENCES institution(id),
 PRIMARY KEY(work_id,revision,position,source_hash)
);
CREATE INDEX contributor_affiliation_revision_institution ON contributor_affiliation_revision(institution_id,work_id,revision);
CREATE TABLE match_review (
 id VARCHAR(36) PRIMARY KEY, kind VARCHAR(20) NOT NULL CHECK(kind IN ('PERSON','INSTITUTION')),
 work_id VARCHAR(36) NOT NULL REFERENCES work(id), contributor_position INTEGER NOT NULL,
 target_id VARCHAR(80) NOT NULL, base_revision BIGINT NOT NULL, target_hash CHAR(64) NOT NULL,
 alias_text VARCHAR(2000) NOT NULL, reason VARCHAR(2000) NOT NULL, evidence_url VARCHAR(2048) NOT NULL,
 basis_json TEXT NOT NULL, state VARCHAR(20) NOT NULL CHECK(state IN ('OPEN','ADOPTED','KEPT','REJECTED')),
 version INTEGER NOT NULL, published_revision BIGINT, active_key CHAR(64) UNIQUE,
 created_by VARCHAR(36) NOT NULL REFERENCES app_user(id), resolved_by VARCHAR(36) REFERENCES app_user(id),
 created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL
);
CREATE INDEX match_review_queue ON match_review(state,kind,created_at,id);
CREATE TABLE match_review_event (
 id VARCHAR(36) PRIMARY KEY, review_id VARCHAR(36) NOT NULL REFERENCES match_review(id),
 version INTEGER NOT NULL, actor_id VARCHAR(36) NOT NULL REFERENCES app_user(id), action VARCHAR(20) NOT NULL,
 state VARCHAR(20) NOT NULL, reason VARCHAR(2000) NOT NULL, basis_json TEXT NOT NULL, created_at BIGINT NOT NULL,
 UNIQUE(review_id,version)
);
CREATE TABLE entity_alias (
 id VARCHAR(36) PRIMARY KEY, kind VARCHAR(20) NOT NULL CHECK(kind IN ('PERSON','INSTITUTION')),
 target_id VARCHAR(80) NOT NULL, alias_text VARCHAR(2000) NOT NULL, alias_hash CHAR(64) NOT NULL,
 review_id VARCHAR(36) NOT NULL REFERENCES match_review(id), confirmed_by VARCHAR(36) NOT NULL REFERENCES app_user(id),
 reason VARCHAR(2000) NOT NULL, evidence_url VARCHAR(2048) NOT NULL, created_at BIGINT NOT NULL,
 UNIQUE(kind,alias_hash,target_id)
);
CREATE INDEX entity_alias_target ON entity_alias(kind,target_id);
