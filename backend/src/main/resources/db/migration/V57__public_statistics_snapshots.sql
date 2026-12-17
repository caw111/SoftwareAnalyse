CREATE TABLE public_statistics_snapshot (
    snapshot_key VARCHAR(64) PRIMARY KEY,
    scope_hash VARCHAR(64) NOT NULL,
    target_revision BIGINT NOT NULL,
    scheduled_scope BOOLEAN NOT NULL,
    completed_at BIGINT NOT NULL,
    result_json TEXT NOT NULL
);
CREATE INDEX public_statistics_latest ON public_statistics_snapshot(scope_hash, target_revision DESC);
