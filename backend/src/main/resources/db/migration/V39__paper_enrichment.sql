CREATE TABLE paper_enrichment (
    work_id VARCHAR(36) NOT NULL,
    work_revision BIGINT NOT NULL,
    published_revision BIGINT NOT NULL,
    field_name VARCHAR(100),
    field_source VARCHAR(30),
    PRIMARY KEY (work_id, work_revision),
    FOREIGN KEY (work_id, work_revision) REFERENCES work_revision(id, revision)
);
CREATE INDEX paper_enrichment_field_idx ON paper_enrichment(field_name,published_revision,work_id,work_revision);
CREATE TABLE paper_enrichment_field (
    name VARCHAR(100) PRIMARY KEY,
    first_published_revision BIGINT NOT NULL
);
CREATE TABLE paper_theme (
    work_id VARCHAR(36) NOT NULL,
    work_revision BIGINT NOT NULL,
    theme VARCHAR(50) NOT NULL,
    PRIMARY KEY (work_id, work_revision, theme),
    FOREIGN KEY (work_id, work_revision) REFERENCES paper_enrichment(work_id, work_revision)
);
CREATE TABLE paper_source_institution (
    work_id VARCHAR(36) NOT NULL,
    work_revision BIGINT NOT NULL,
    institution_key VARCHAR(80) NOT NULL,
    name VARCHAR(200) NOT NULL,
    source_url VARCHAR(100) NOT NULL,
    PRIMARY KEY (work_id, work_revision, institution_key),
    FOREIGN KEY (work_id, work_revision) REFERENCES paper_enrichment(work_id, work_revision)
);
CREATE TABLE paper_enrichment_cursor (
    id INTEGER PRIMARY KEY CHECK (id=1),
    work_revision BIGINT NOT NULL,
    work_id VARCHAR(36) NOT NULL,
    processed BIGINT NOT NULL,
    scanned_catalog_revision BIGINT,
    updated_at BIGINT
);
INSERT INTO paper_enrichment_cursor VALUES (1,-1,'',0,NULL,NULL);
