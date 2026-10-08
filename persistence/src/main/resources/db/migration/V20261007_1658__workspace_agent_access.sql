-- 워크스페이스 외부 에이전트 허용 여부(APP-939). 칸을 더하고 열을 넓히기만 하며 기존 값을 덮지 않는다.
--
-- 기존 워크스페이스는 DEFAULT 로 켜짐이 된다 — 지금까지 모든 워크스페이스가 외부 에이전트 연결을 받아 왔으므로 동작이
-- 그대로다. 끄면 그 워크스페이스의 위임을 모두 회수하고, 다시 켜도 되살리지 않는다.
--
-- 회수 사유 AGENT_ACCESS_DISABLED 가 21자라 20자 열에 들어가지 않는다. 길이를 늘리는 변경이라 PostgreSQL 이 표를
-- 다시 쓰지 않는다.
--
-- 되돌리려면 뒤 마이그레이션에서 칸을 지운다. 그 전에 끈 워크스페이스가 있으면 그 사실이 사라지므로 수를 먼저 센다.
-- 열 길이는 되돌리지 않는다 — 새 사유로 회수된 행이 있으면 줄일 수 없다.

ALTER TABLE workspaces
  ADD COLUMN agent_access_allowed BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE agent_delegations
  ALTER COLUMN revoke_reason TYPE VARCHAR(32);
