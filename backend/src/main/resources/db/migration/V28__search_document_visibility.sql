ALTER TABLE search_document ADD COLUMN simulated BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE search_document ADD COLUMN searchable BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE search_document ADD COLUMN valid_to BIGINT;

UPDATE search_document d
SET simulated=w.simulated, searchable=(w.lifecycle_state<>'DELETED'), valid_to=w.valid_to
FROM work_revision w
WHERE w.id=d.work_id AND w.revision=d.revision;
