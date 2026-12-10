ALTER TABLE auth_session ADD COLUMN remember_token_hash VARCHAR(64);
ALTER TABLE auth_session ADD CONSTRAINT session_remember_parent
    FOREIGN KEY (remember_token_hash) REFERENCES auth_session(token_hash) ON DELETE CASCADE;
CREATE INDEX session_remember_idx ON auth_session(remember_token_hash);
