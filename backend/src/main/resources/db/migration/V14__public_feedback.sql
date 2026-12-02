CREATE TABLE feedback_gate (id INTEGER PRIMARY KEY);
INSERT INTO feedback_gate VALUES(1);
CREATE TABLE feedback_challenge (
 id VARCHAR(36) PRIMARY KEY, answer_hash VARCHAR(64) NOT NULL, client_hash VARCHAR(64) NOT NULL,
 created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL
);
CREATE TABLE public_feedback (
 id VARCHAR(36) PRIMARY KEY, user_id VARCHAR(36) REFERENCES app_user(id), receipt_hash VARCHAR(64) NOT NULL,
 target_kind VARCHAR(12) NOT NULL, target_id VARCHAR(80) NOT NULL, issue_type VARCHAR(40) NOT NULL,
 description VARCHAR(4000) NOT NULL, evidence_url VARCHAR(2048) NOT NULL,
 state VARCHAR(24) NOT NULL, version INTEGER NOT NULL DEFAULT 0,
 reviewer_id VARCHAR(36) REFERENCES app_user(id), lease_until BIGINT,
 reason VARCHAR(2000) NOT NULL DEFAULT '', related_change_id VARCHAR(36) REFERENCES governance_change(id),
 client_hash VARCHAR(64) NOT NULL, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL
);
CREATE INDEX feedback_owner_idx ON public_feedback(user_id,updated_at);
CREATE INDEX feedback_rate_idx ON public_feedback(client_hash,created_at);
CREATE TABLE feedback_event (
 feedback_id VARCHAR(36) NOT NULL REFERENCES public_feedback(id), version INTEGER NOT NULL,
 actor_id VARCHAR(36) REFERENCES app_user(id), before_state VARCHAR(24), after_state VARCHAR(24) NOT NULL,
 reason VARCHAR(2000) NOT NULL, created_at BIGINT NOT NULL, PRIMARY KEY(feedback_id,version)
);
CREATE TABLE feedback_material (
 feedback_id VARCHAR(36) NOT NULL REFERENCES public_feedback(id), version INTEGER NOT NULL,
 description VARCHAR(4000) NOT NULL, evidence_url VARCHAR(2048) NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(feedback_id,version)
);
