-- 외부 에이전트 OAuth 토큰과 동의로 만든 위임(APP-886). 열·제약·인덱스를 더하고 NOT NULL 을 풀 뿐 기존 행의 값은 바꾸지 않는다.
--
-- agent_credentials: OAuth 자격은 토큰 digest 대신 SAS 의 등록 클라이언트와 인가 기록을 가리킨다. 토큰이 살았는지는
-- 인가 기록이, 위임이 살았는지는 agent_delegations 가 판정한다. SAS 표에 외래 키를 걸지 않는다 — 인가 기록은 정리로
-- 지워지지만, 자격은 「이 클라이언트로 연결이 생긴 적 있음」과 연결 목록의 종류 표시 근거로 남는다.
--
-- oauth2_authorization: 코드 교환과 /mcp 가 값(digest)으로 찾으므로 두 값 열에 인덱스를 둔다. 정리가 나이를 잴 수
-- 있게 만든 시각을 더한다 — SAS 의 insert 는 이 열을 모르므로 기본값이 들어간다.
--
-- 되돌리려면 뒤 마이그레이션에서 kind = 'OAUTH' 자격 행을 지운 뒤 두 열·제약·인덱스를 지우고 NOT NULL 을 되돌린다.
-- 운영은 OAuth 가 꺼져 있어 그 행이 없다.

ALTER TABLE agent_credentials
    ALTER COLUMN token_digest DROP NOT NULL,
    ALTER COLUMN token_hint DROP NOT NULL,
    ADD COLUMN oauth_registered_client_id VARCHAR(100),
    ADD COLUMN oauth_authorization_id VARCHAR(100);

-- 종류마다 채우는 열이 다르다. 개인 토큰은 digest·hint 만, OAuth 는 두 OAuth 열만
ALTER TABLE agent_credentials
    ADD CONSTRAINT ck_agent_credentials_kind_columns CHECK (
        (kind = 'PERSONAL_TOKEN'
            AND token_digest IS NOT NULL AND token_hint IS NOT NULL
            AND oauth_registered_client_id IS NULL AND oauth_authorization_id IS NULL)
        OR (kind = 'OAUTH'
            AND token_digest IS NULL AND token_hint IS NULL
            AND oauth_registered_client_id IS NOT NULL AND oauth_authorization_id IS NOT NULL)
    );

-- /mcp 가 인가 기록 id 로 자격을 찾는다. 유일 제약이 곧 그 조회의 인덱스다
ALTER TABLE agent_credentials
    ADD CONSTRAINT uq_agent_credentials_oauth_authorization_id UNIQUE (oauth_authorization_id);

-- 쓰지 않은 등록 정리가 「이 클라이언트로 연결이 생긴 적 있나」를 본다
CREATE INDEX idx_agent_credentials_oauth_registered_client_id ON agent_credentials (oauth_registered_client_id);

ALTER TABLE oauth2_authorization
    ADD COLUMN created_at TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL;

CREATE INDEX idx_oauth2_authorization_authorization_code_value ON oauth2_authorization (authorization_code_value);
CREATE INDEX idx_oauth2_authorization_access_token_value ON oauth2_authorization (access_token_value);
