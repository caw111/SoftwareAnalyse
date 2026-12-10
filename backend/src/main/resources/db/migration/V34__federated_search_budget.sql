CREATE TABLE federated_search_budget (
 source VARCHAR(20) PRIMARY KEY, window_day BIGINT NOT NULL, requests INTEGER NOT NULL,
 next_request_at BIGINT NOT NULL, lease_until BIGINT NOT NULL
);
INSERT INTO federated_search_budget VALUES ('OpenAlex',0,0,0,0),('arXiv',0,0,0,0);
