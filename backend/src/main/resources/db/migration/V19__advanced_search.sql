ALTER TABLE work_revision ADD COLUMN primary_source_name VARCHAR(200);
ALTER TABLE work_revision ADD COLUMN source_updated_at BIGINT;
UPDATE work_revision SET
 primary_source_name=(SELECT s.source_name FROM source_record s WHERE s.work_id=work_revision.id AND s.accepted=TRUE AND s.revision<=work_revision.revision ORDER BY s.revision DESC,s.fetched_at DESC,s.id DESC LIMIT 1),
 source_updated_at=(SELECT s.source_updated_at FROM source_record s WHERE s.work_id=work_revision.id AND s.accepted=TRUE AND s.revision<=work_revision.revision ORDER BY s.revision DESC,s.fetched_at DESC,s.id DESC LIMIT 1);

CREATE TABLE work_search_value (
 work_id VARCHAR(36) NOT NULL, revision BIGINT NOT NULL,
 field_name VARCHAR(40) NOT NULL, value_text TEXT NOT NULL, value_key TEXT NOT NULL,
 FOREIGN KEY(work_id,revision) REFERENCES work_revision(id,revision)
);
CREATE INDEX work_search_value_work_idx ON work_search_value(work_id,revision,field_name);
CREATE INDEX work_search_value_field_idx ON work_search_value(field_name,work_id,revision);
CREATE TABLE work_search_projection (
 work_id VARCHAR(36) NOT NULL, revision BIGINT NOT NULL, rule_version VARCHAR(80) NOT NULL,
 PRIMARY KEY(work_id,revision), FOREIGN KEY(work_id,revision) REFERENCES work_revision(id,revision)
);

CREATE TABLE field_taxonomy_release (
 revision BIGINT PRIMARY KEY, source_name VARCHAR(200) NOT NULL, source_url VARCHAR(2048) NOT NULL,
 reason VARCHAR(2000) NOT NULL, created_by VARCHAR(36) NOT NULL REFERENCES app_user(id), created_at BIGINT NOT NULL
);
CREATE TABLE field_taxonomy_node (
 revision BIGINT NOT NULL REFERENCES field_taxonomy_release(revision), name VARCHAR(100) NOT NULL, parent VARCHAR(100),
 PRIMARY KEY(revision,name), FOREIGN KEY(revision,parent) REFERENCES field_taxonomy_node(revision,name)
);
CREATE TABLE field_taxonomy_closure (
 revision BIGINT NOT NULL, ancestor VARCHAR(100) NOT NULL, descendant VARCHAR(100) NOT NULL, depth INTEGER NOT NULL CHECK(depth>=0),
 PRIMARY KEY(revision,ancestor,descendant),
 FOREIGN KEY(revision,ancestor) REFERENCES field_taxonomy_node(revision,name),
 FOREIGN KEY(revision,descendant) REFERENCES field_taxonomy_node(revision,name)
);
CREATE INDEX field_taxonomy_descendant_idx ON field_taxonomy_closure(revision,descendant,ancestor);
