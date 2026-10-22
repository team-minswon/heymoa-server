-- 기존 초대 알림의 payload·dedupe_key 백필(APP-1337, PRO-67-I06). NULL 인 칸만 채우고 값을 덮지 않으므로 원본 보존 문제가 없다.
--
-- 멱등이다 — 비어 있는 칸만 고른다. Flyway 는 한 번만 돌므로, 롤링 배포 중 옛 인스턴스가 이 열을 모른 채 만든 행은 비어 남는다.
-- 배포 점검표: 롤링이 모든 인스턴스에 끝난 뒤 이 파일의 두 UPDATE 를 같은 문장 그대로 한 번 더 돌린다(점검용 lab 경유).
-- 다시 돌리지 않아도 읽기는 깨지지 않는다 — 목록은 payload 가 비어 있는 초대 행을 원본 조회로 보여 준다.
--
-- 원본(초대·워크스페이스)이 사라진 행은 복원할 값이 없어 payload 를 비워 둔다(목록이 일반 문구로 그린다). 사람 이름은 담지 않는다.
-- 되돌리기: 필요 없다(빈 칸을 채웠을 뿐이다). 지워야 하면 `UPDATE notifications SET payload = NULL, dedupe_key = NULL` 이다.
SET LOCAL lock_timeout = '5s';

-- 같은 (사용자, 원본) 행이 둘이면 유일 제약이 막으므로 가장 먼저 만든 행에만 키를 준다. 지금 경로로는 생기지 않는다
-- (초대마다 알림 하나) — 운영 검산 질의 2 가 0 행이어야 한다(migration.md).
UPDATE notifications n
SET dedupe_key = 'WORKSPACE_INVITATION:' || n.resource_id
WHERE n.type = 'WORKSPACE_INVITATION'
  AND n.dedupe_key IS NULL
  AND NOT EXISTS (SELECT 1
                  FROM notifications d
                  WHERE d.user_id = n.user_id
                    AND d.dedupe_key = 'WORKSPACE_INVITATION:' || n.resource_id)
  AND n.id = (SELECT min(f.id)
              FROM notifications f
              WHERE f.user_id = n.user_id
                AND f.type = 'WORKSPACE_INVITATION'
                AND f.resource_id = n.resource_id);

UPDATE notifications n
SET payload = jsonb_build_object(
        'invitationId', i.id,
        'workspaceId', w.id,
        'workspaceName', w.name,
        'inviterUserId', i.inviter_user_id)
FROM workspace_invitations i
         JOIN workspaces w ON w.id = i.workspace_id
WHERE n.type = 'WORKSPACE_INVITATION'
  AND n.payload IS NULL
  AND i.id = n.resource_id;
