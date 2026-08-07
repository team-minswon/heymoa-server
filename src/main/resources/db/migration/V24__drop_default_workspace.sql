-- 「로그인 후 어디로 갈지」를 브라우저의 마지막 방문 기록으로 옮긴다(APP-401).
--
-- 이 컬럼은 NOT NULL + FK라 두 가지를 강제하고 있었다.
--   1. 멤버가 아닌 워크스페이스를 기본으로 들고 있어도 막지 못한다 — 「기본은 내 워크스페이스여야
--      한다」는 users × workspace_members 사이의 조건이라 이 FK로 표현되지 않는다. 마지막
--      워크스페이스에서 추방되면 옮길 곳이 없어 나간 워크스페이스를 계속 가리켰다.
--   2. 워크스페이스를 지울 수 없다. 그것을 기본으로 가진 유저를 먼저 옮겨야 하는데, 옮길 곳이
--      없는 유저는 옮길 수 없다.
ALTER TABLE users
  DROP CONSTRAINT fk_users_default_workspace;

ALTER TABLE users
  DROP COLUMN default_workspace_id;
