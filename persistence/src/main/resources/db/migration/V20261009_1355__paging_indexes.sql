-- 목록 키셋 페이지네이션(APP-1020·APP-1032)이 읽는 축에 인덱스를 맞춘다.
--
-- 1) 에이전트 채팅: 키셋 정렬은 (updated_at DESC, id DESC) 다. 기존 인덱스는 id 가 없어 같은 시각의 행을
--    DB 가 다시 정렬해야 한다(커서 조건 `updated_at < ? OR (updated_at = ? AND id < ?)` 도 id 까지 같은 축이면 범위로 읽는다).
-- 2) 임시 참여자: 키셋 정렬은 (display_name, id) 오름차순이고 워크스페이스로 좁힌다. 기존 인덱스는 workspace_id 하나라
--    쪽마다 그 워크스페이스의 전건을 읽어 정렬했다.
--
-- 새 인덱스가 옛 인덱스의 앞부분을 그대로 포함하므로 옛 인덱스는 지운다(같은 앞부분 인덱스를 둘 두면 쓰기만 느려진다).
-- 되돌리려면 옛 인덱스를 다시 만들면 된다 — 데이터는 바뀌지 않는다:
--   CREATE INDEX idx_agent_chats_user_workspace_updated ON agent_chats (user_id, workspace_id, updated_at DESC);
--   CREATE INDEX idx_workspace_guests_workspace ON workspace_guests (workspace_id);
--   DROP INDEX idx_agent_chats_user_workspace_updated_id; DROP INDEX idx_workspace_guests_workspace_name;
--
-- 노트 목록(APP-1019)은 손대지 않는다. 정렬 키가 `coalesce(meetingStartedAt, 첫 세션 시작, createdAt)` 라 단일 인덱스로
-- 받을 수 없다 — 프로젝트(워크스페이스) 범위를 읽은 뒤 정렬한다.

-- 순서가 계약이다 — user_id 가 첫 축이다(대화는 개인 것이라 워크스페이스만으로 좁히면 남의 대화 제목이 나간다).
CREATE INDEX idx_agent_chats_user_workspace_updated_id
  ON agent_chats (user_id, workspace_id, updated_at DESC, id DESC);
DROP INDEX idx_agent_chats_user_workspace_updated;

CREATE INDEX idx_workspace_guests_workspace_name
  ON workspace_guests (workspace_id, display_name, id);
DROP INDEX idx_workspace_guests_workspace;
