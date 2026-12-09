CREATE TABLE paper_document_gate (
 id INTEGER PRIMARY KEY, next_request_at BIGINT NOT NULL
);
INSERT INTO paper_document_gate VALUES (1,0);

CREATE TABLE paper_document (
 work_id VARCHAR(36) NOT NULL REFERENCES work(id),
 format VARCHAR(4) NOT NULL CHECK(format IN ('HTML','PDF')),
 source_url VARCHAR(250) NOT NULL,
 scheduled BOOLEAN NOT NULL, next_run_at BIGINT, claim_until BIGINT NOT NULL,
 attempt INTEGER NOT NULL, state VARCHAR(32) NOT NULL,
 last_checked_at BIGINT, fetched_at BIGINT, byte_count INTEGER,
 checksum VARCHAR(64), etag VARCHAR(1000), last_modified VARCHAR(200), content_base64 TEXT, metadata_json TEXT,
 PRIMARY KEY(work_id,format)
);
CREATE INDEX paper_document_due_idx ON paper_document(next_run_at);
