CREATE TABLE catalog_retention (
 id INTEGER PRIMARY KEY CHECK(id=1),
 minimum_available_revision BIGINT NOT NULL CHECK(minimum_available_revision>=0),
 legacy_through_revision BIGINT NOT NULL CHECK(legacy_through_revision>=0),
 legacy_protection_started_at BIGINT,
 legacy_protected_until BIGINT,
 last_reclaimed_at BIGINT
);
-- Existing revisions are a compatible legacy range, not reconstructed publication dates.
INSERT INTO catalog_retention(id,minimum_available_revision,legacy_through_revision)
 SELECT 1,0,revision FROM catalog_release WHERE id=1;

CREATE TABLE catalog_release_history (
 revision BIGINT PRIMARY KEY CHECK(revision>=0),
 published_at BIGINT,
 superseded_at BIGINT,
 expires_at BIGINT,
 CHECK((superseded_at IS NULL AND expires_at IS NULL)
   OR (superseded_at IS NOT NULL AND expires_at IS NOT NULL AND expires_at>=superseded_at))
);
CREATE INDEX catalog_release_history_expiry ON catalog_release_history(expires_at,revision);
