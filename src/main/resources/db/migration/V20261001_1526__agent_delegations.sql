-- APP-801 (PRO-54): 외부 에이전트 위임과 연결 자격.
--
-- 위임(누가 어느 워크스페이스를 맡겼나)과 연결 자격(그걸 무엇으로 증명하나)을 다른 표로 둔다.
-- 2단계에서 OAuth 토큰이 같은 위임에 묶여야 하고, 위임을 한 번 회수하면 묶인 자격이 종류와 상관없이
-- 함께 막혀야 해서다. 자격 표에는 토큰 원문이 없다 — SHA-256 digest 와 표시용 앞자리만 남는다.
--
-- 새 표 둘을 만들 뿐 기존 행을 건드리지 않는다. 되돌리려면 두 표를 지우면 된다(자격 → 위임 순서).

CREATE TABLE agent_delegations
(
  id            VARCHAR(13)                 NOT NULL,
  user_id       VARCHAR(13)                 NOT NULL,
  workspace_id  VARCHAR(13)                 NOT NULL,
  name          VARCHAR(50)                 NOT NULL,
  last_used_at  TIMESTAMP(6) WITH TIME ZONE,
  expires_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  revoked_at    TIMESTAMP(6) WITH TIME ZONE,
  revoke_reason VARCHAR(20),
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_delegations PRIMARY KEY (id),
  CONSTRAINT fk_agent_delegations_user FOREIGN KEY (user_id) REFERENCES users (id),
  CONSTRAINT fk_agent_delegations_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id),
  CONSTRAINT ck_agent_delegations_revoked CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);

-- 내 연결 목록은 user_id 로, 멤버십이 끝날 때의 회수는 (workspace_id, user_id) 로 찾는다.
CREATE INDEX idx_agent_delegations_user_id ON agent_delegations (user_id);
CREATE INDEX idx_agent_delegations_workspace_user ON agent_delegations (workspace_id, user_id);

CREATE TABLE agent_credentials
(
  id            VARCHAR(13)                 NOT NULL,
  delegation_id VARCHAR(13)                 NOT NULL,
  kind          VARCHAR(20)                 NOT NULL,
  token_digest  VARCHAR(64)                 NOT NULL,
  token_hint    VARCHAR(16)                 NOT NULL,
  created_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at    TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_credentials PRIMARY KEY (id),
  -- 요청마다 들고 온 토큰의 digest 로 찾는다. 유일 제약이 곧 그 조회의 인덱스다.
  CONSTRAINT uq_agent_credentials_token_digest UNIQUE (token_digest),
  CONSTRAINT fk_agent_credentials_delegation FOREIGN KEY (delegation_id) REFERENCES agent_delegations (id)
);

CREATE INDEX idx_agent_credentials_delegation_id ON agent_credentials (delegation_id);
