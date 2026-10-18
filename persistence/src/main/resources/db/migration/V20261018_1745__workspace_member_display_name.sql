-- APP-1204: 워크스페이스마다 멤버의 표시 이름을 둔다. NULL 이면 계정 이름(users.name)이 보인다.
-- 새 열만 더하고 기존 값을 덮지 않는다. 되돌리려면 이 열을 지우면 된다(지운 표시 이름은 되살릴 수 없다).
ALTER TABLE workspace_members ADD COLUMN display_name VARCHAR(30);
