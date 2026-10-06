-- 할 일 판이 몇 번째 승인 판에서 생겼는지 적습니다. 승인 지식 변경분 조회가 사람이 바꾼 할 일도 판으로 찾게 합니다.
-- 확정이 만든 옛 판은 그 확정의 판으로 채웁니다(비어 있던 새 칼럼을 채우는 것이라 덮어쓰는 값이 없습니다).
-- 사람이 만든 옛 판은 그때의 판을 알 수 없어 비워 둡니다. 변경분 조회는 그 판들보다 앞선 since 에 전체를 돌려줍니다.
ALTER TABLE project_task_revisions
    ADD COLUMN approval_version BIGINT;

UPDATE project_task_revisions r
   SET approval_version = a.approval_version
  FROM meeting_approvals a
 WHERE a.id = r.approval_id;
