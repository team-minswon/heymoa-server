-- 외부 에이전트 OAuth 의 바뀐 refresh 토큰(APP-887). 새 표 하나를 만들 뿐 기존 행은 건드리지 않는다.
--
-- SAS 는 refresh 를 교체하면 인가 기록의 refresh 값을 새 값으로 덮어써, 옛 값이 다시 와도 재사용인지 알 근거가 남지
-- 않는다. 교체될 때마다 옛 값의 digest 를 여기 남기고, 다시 오면 그 인가 기록의 위임을 회수한다. 인가 기록에 외래 키를
-- 걸지 않는다 — 인가 기록이 정리된 뒤 옛 토큰이 와도 위임은 OAuth 자격으로 찾는다.
--
-- 되돌리려면 뒤 마이그레이션에서 표를 지운다. 운영은 OAuth 가 꺼져 있어 행이 생기지 않는다.

CREATE TABLE agent_oauth_retired_refresh_tokens
(
  -- 옛 refresh 의 저장 값(`sha256:` + hex). 다시 온 값을 같은 방식으로 바꿔 찾는다
  token_digest     VARCHAR(100)                NOT NULL,
  authorization_id VARCHAR(100)                NOT NULL,
  -- 바뀐 시각. 재시도 유예를 잰다
  retired_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  -- 옛 토큰의 원래 만료. 지나면 정리한다
  expires_at       TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_oauth_retired_refresh_tokens PRIMARY KEY (token_digest)
);

CREATE INDEX idx_agent_oauth_retired_refresh_tokens_expires_at ON agent_oauth_retired_refresh_tokens (expires_at);

-- 갱신은 refresh 값(digest)으로 인가 기록을 잠그고 찾는다. 기록은 refresh 가 만료될 때까지(90일) 남으므로 인덱스가 없으면
-- 요청마다 표 전체를 훑는다
CREATE INDEX idx_oauth2_authorization_refresh_token_value ON oauth2_authorization (refresh_token_value);
