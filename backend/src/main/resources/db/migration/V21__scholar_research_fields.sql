CREATE TABLE scholar_field_set (
 scholar_id VARCHAR(80) NOT NULL REFERENCES scholar(id), revision BIGINT NOT NULL,
 source_name VARCHAR(200) NOT NULL, source_url VARCHAR(2048) NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(scholar_id,revision)
);
CREATE TABLE scholar_field_revision (
 scholar_id VARCHAR(80) NOT NULL, revision BIGINT NOT NULL, field_name VARCHAR(100) NOT NULL,
 PRIMARY KEY(scholar_id,revision,field_name), FOREIGN KEY(scholar_id,revision) REFERENCES scholar_field_set(scholar_id,revision)
);
CREATE INDEX scholar_field_lookup ON scholar_field_revision(field_name,scholar_id,revision);
CREATE TABLE scholar_field_change (
 id VARCHAR(36) PRIMARY KEY, scholar_id VARCHAR(80) NOT NULL REFERENCES scholar(id),
 request_key VARCHAR(100) NOT NULL UNIQUE, request_hash VARCHAR(64) NOT NULL,
 base_revision BIGINT NOT NULL, revision BIGINT NOT NULL, actor_id VARCHAR(36) NOT NULL REFERENCES app_user(id),
 reason VARCHAR(2000) NOT NULL, before_json TEXT NOT NULL, after_json TEXT NOT NULL, created_at BIGINT NOT NULL
);

-- Legacy scholars have no recoverable creation release; new managed entries are pinned for paging.
CREATE TABLE scholar_directory_state (
 scholar_id VARCHAR(80) PRIMARY KEY REFERENCES scholar(id), created_revision BIGINT NOT NULL
);
INSERT INTO scholar_directory_state SELECT id,0 FROM scholar;
