CREATE TABLE institution_state (
 institution_id VARCHAR(80) PRIMARY KEY REFERENCES institution(id), state VARCHAR(20) NOT NULL CHECK(state IN ('ACTIVE','DISABLED','MERGED')),
 version INTEGER NOT NULL, revision BIGINT NOT NULL, created_revision BIGINT NOT NULL
);
CREATE TABLE institution_revision (
 id VARCHAR(80) NOT NULL REFERENCES institution(id), revision BIGINT NOT NULL, valid_to BIGINT,
 name VARCHAR(200) NOT NULL, english_name VARCHAR(200) NOT NULL, country VARCHAR(100) NOT NULL,
 website VARCHAR(2048) NOT NULL, website_domain VARCHAR(253) NOT NULL, email_domain VARCHAR(253) NOT NULL, ror_id VARCHAR(9) NOT NULL,
 state VARCHAR(20) NOT NULL CHECK(state IN ('ACTIVE','DISABLED','MERGED')), version INTEGER NOT NULL, legacy_snapshot BOOLEAN NOT NULL,
 PRIMARY KEY(id,revision), CHECK(valid_to IS NULL OR valid_to>revision)
);
CREATE TABLE institution_identity_revision (
 institution_id VARCHAR(80) NOT NULL REFERENCES institution(id), revision BIGINT NOT NULL, valid_to BIGINT,
 canonical_id VARCHAR(80) NOT NULL REFERENCES institution(id), PRIMARY KEY(institution_id,revision), CHECK(valid_to IS NULL OR valid_to>revision)
);
CREATE INDEX institution_identity_canonical_idx ON institution_identity_revision(canonical_id,revision,valid_to,institution_id);
CREATE TABLE institution_change (
 id VARCHAR(36) PRIMARY KEY, request_key VARCHAR(100) NOT NULL UNIQUE, request_hash CHAR(64) NOT NULL, action VARCHAR(32) NOT NULL,
 institution_id VARCHAR(80) NOT NULL REFERENCES institution(id), source_id VARCHAR(80) REFERENCES institution(id), target_id VARCHAR(80) REFERENCES institution(id),
 revision BIGINT NOT NULL, actor_id VARCHAR(36) NOT NULL REFERENCES app_user(id), reason VARCHAR(2000) NOT NULL, evidence_url VARCHAR(2048) NOT NULL,
 before_json TEXT NOT NULL, after_json TEXT NOT NULL, created_at BIGINT NOT NULL
);
CREATE INDEX institution_change_object_idx ON institution_change(institution_id,revision);
CREATE TABLE institution_change_subject (
 change_id VARCHAR(36) NOT NULL REFERENCES institution_change(id), institution_id VARCHAR(80) NOT NULL REFERENCES institution(id), PRIMARY KEY(change_id,institution_id)
);
CREATE INDEX institution_change_subject_entity_idx ON institution_change_subject(institution_id,change_id);
CREATE TABLE institution_governance_alias (
 id VARCHAR(36) PRIMARY KEY, institution_id VARCHAR(80) NOT NULL REFERENCES institution(id), alias_type VARCHAR(20) NOT NULL CHECK(alias_type IN ('NAME','ENGLISH','ROR')),
 alias_text TEXT NOT NULL, alias_key TEXT NOT NULL, alias_hash CHAR(64) NOT NULL, change_id VARCHAR(36) NOT NULL REFERENCES institution_change(id),
 created_revision BIGINT NOT NULL, evidence_url VARCHAR(2048) NOT NULL, UNIQUE(institution_id,alias_type,alias_hash)
);
CREATE INDEX institution_governance_alias_entity_idx ON institution_governance_alias(institution_id,created_revision);
-- Earlier entity creation/edits were not versioned: this is an explicit migration baseline, not reconstructed history.
INSERT INTO institution_state SELECT id,'ACTIVE',0,0,0 FROM institution;
INSERT INTO institution_revision
 SELECT i.id,0,NULL,i.name,COALESCE(p.english_name,''),COALESCE(p.country,''),COALESCE(p.website,''),COALESCE(p.website_domain,''),COALESCE(p.email_domain,''),COALESCE(p.ror_id,''),'ACTIVE',0,TRUE
 FROM institution i LEFT JOIN institution_profile p ON p.institution_id=i.id;
INSERT INTO institution_identity_revision SELECT id,0,NULL,id FROM institution;
