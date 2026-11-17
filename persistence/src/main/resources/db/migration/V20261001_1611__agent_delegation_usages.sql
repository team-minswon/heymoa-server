CREATE TABLE agent_delegation_usages
(
  id            VARCHAR(13)                 NOT NULL,
  delegation_id VARCHAR(13)                 NOT NULL,
  tool_name     VARCHAR(64),
  outcome       VARCHAR(20)                 NOT NULL,
  result_count  INTEGER,
  duration_ms   BIGINT                      NOT NULL,
  occurred_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_delegation_usages PRIMARY KEY (id),
  CONSTRAINT fk_agent_delegation_usages_delegation FOREIGN KEY (delegation_id) REFERENCES agent_delegations (id)
);

CREATE INDEX idx_agent_delegation_usages_delegation_occurred ON agent_delegation_usages (delegation_id, occurred_at);
