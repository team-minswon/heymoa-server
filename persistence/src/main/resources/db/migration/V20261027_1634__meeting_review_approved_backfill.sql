-- 이미 승인된 회의를 ai 색인에 채우는 MEETING_REVIEW_APPROVED 사건(APP-1459). 배포 전에 승인된 회의는 사건을 받은 적이 없어
-- 회의록 전용 결정·할 일이 ai 색인에 없다. 프로젝트마다 사건 하나를 넣으면 ai 가 since=0 부터 지식 축과 회의록 축을 처음
-- 읽으며 그 프로젝트의 지난 승인을 한 번에 따라잡는다(ai 는 판 비교로 멱등이다).
--
-- 왜 이 값인가
-- - 대상: 노트가 남아 있는 승인 기록이 하나라도 있는 프로젝트. 노트가 지워진 승인(note_id NULL)의 항목은 검토본과 함께 사라졌다.
--   그런 승인 가운데 판이 가장 높은 것으로 noteId·approvalVersion·approvedAt 을 채운다.
-- - approvedBy: ai 가 이 값을 변경분 경로의 requestedBy 로 쓰고 경로가 멤버를 확인한다. 그래서 그 승인자가 아직 멤버면 그
--   사람, 떠났으면 그 워크스페이스에서 가장 먼저 들어온 ADMIN 이다. 둘 다 없으면(멤버 없는 워크스페이스) 그 프로젝트는 건너뛴다.
-- - 페이로드 키는 실시간 사건(ApproveMeetingReviewHandler)과 같다. ai 처리기가 둘을 가르지 않는다.
--
-- 배포 전제: ai 의 MEETING_REVIEW_APPROVED 처리기(APP-1462)가 먼저 나가 있어야 한다. 처리기가 없으면 ai 는 이 사건을 WARN 후
-- 지운다(contracts/server-ai.md §7). 그렇게 사라졌으면 아래 INSERT 를 운영에서 같은 문장 그대로 한 번 더 돌린다.
--
-- 되돌리기: 기존 행을 바꾸지 않고 아웃박스 행을 더하기만 한다. 아직 안 나간 사건을 거두려면
-- `DELETE FROM outbox_events WHERE event_type = 'MEETING_REVIEW_APPROVED' AND status = 'PENDING'` 이다. 이미 나간 사건은 ai 가
-- 처리했고, ai 색인은 server 원본에서 다시 만들 수 있는 사본이라 잃는 것이 없다.
SET LOCAL lock_timeout = '5s';

INSERT INTO outbox_events (event_type, group_key, aggregate_id, payload, status, retry_count, next_attempt_at,
                           created_at, updated_at)
SELECT 'MEETING_REVIEW_APPROVED',
       NULL,
       latest.project_id,
       jsonb_build_object(
         'projectId', latest.project_id,
         'workspaceId', p.workspace_id,
         'noteId', latest.note_id,
         'approvalVersion', latest.approval_version,
         'approvedBy', COALESCE(approver.user_id, admin.user_id),
         'approvedAt', to_char(latest.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')
       ),
       'PENDING',
       0,
       now(),
       now(),
       now()
FROM (SELECT DISTINCT ON (a.project_id) a.project_id, a.note_id, a.approved_by, a.approval_version, a.created_at
      FROM meeting_approvals a
      WHERE a.note_id IS NOT NULL
      ORDER BY a.project_id, a.approval_version DESC) latest
       JOIN projects p ON p.id = latest.project_id
       LEFT JOIN workspace_members approver
                 ON approver.workspace_id = p.workspace_id AND approver.user_id = latest.approved_by
       LEFT JOIN LATERAL (SELECT m.user_id
                          FROM workspace_members m
                          WHERE m.workspace_id = p.workspace_id
                            AND m.role = 'ADMIN'
                          ORDER BY m.created_at, m.id
                          LIMIT 1) admin ON TRUE
WHERE COALESCE(approver.user_id, admin.user_id) IS NOT NULL;
