-- 외부 에이전트 위임을 끊으면 연결 자격(agent_credentials)과 OAuth 인가 기록(oauth2_authorization)을 지운다(PRO-69, APP-1420).
-- 연결 화면은 끊긴 연결도 종류(개인 토큰·OAuth)와 함께 보이므로, 종류를 자격 대신 위임 행이 갖게 한다.
-- 기존 값은 자격 행에서 그대로 옮겨 적을 뿐 덮거나 버리는 값은 없다. 위임 하나에 자격은 하나다(만들 때 같은 트랜잭션에서 둘을 쓰고,
-- 정리도 둘을 같이 지운다). 되돌리려면 이 열을 지우면 된다 — 자격이 남아 있는 위임은 종류를 자격에서 다시 읽을 수 있다.
ALTER TABLE agent_delegations ADD COLUMN credential_kind VARCHAR(20);
UPDATE agent_delegations d SET credential_kind = c.kind FROM agent_credentials c WHERE c.delegation_id = d.id;
ALTER TABLE agent_delegations ALTER COLUMN credential_kind SET NOT NULL;
