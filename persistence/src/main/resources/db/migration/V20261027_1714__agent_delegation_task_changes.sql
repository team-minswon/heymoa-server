-- 외부 에이전트가 할 일을 만들고 고치게 허용하는 위임(APP-1461).
--
-- 왜 이 값인가
-- - allows_task_changes: 연결할 때 사람이 고르는 허용 여부다. 기존 연결은 쓰기를 허용한 적이 없으니 거짓이다. 쓰려면 새로
--   연결하며 허용한다(spec 결정 — 기존 연결을 몰래 넓히지 않는다).
-- - oauth2_registered_client.scopes: 등록 클라이언트는 지금까지 mcp:read 하나만 받았다. 동의 화면이 쓰기를 고르려면 클라이언트가
--   mcp:write 를 요청할 수 있어야 하므로 이미 등록한 클라이언트에도 더한다. 클라이언트가 쓸 수 있는 범위가 늘 뿐, 무엇을
--   허락할지는 여전히 사람이 동의 화면에서 정한다. 기존 토큰·인가(oauth2_authorization)는 건드리지 않는다 — 그 범위는 그대로다.
--
-- 되돌리기
-- - 열: 이 열을 읽는 코드를 먼저 되돌린 뒤 `ALTER TABLE agent_delegations DROP COLUMN allows_task_changes`. 허용했던 기록은 잃는다.
-- - 범위: `UPDATE oauth2_registered_client SET scopes = 'mcp:read' WHERE scopes = 'mcp:read,mcp:write'`. 이 마이그레이션 전에는
--   모든 등록 클라이언트가 mcp:read 였으므로 원래 값을 추측하지 않는다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE agent_delegations ADD COLUMN allows_task_changes BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE oauth2_registered_client SET scopes = 'mcp:read,mcp:write' WHERE scopes = 'mcp:read';
