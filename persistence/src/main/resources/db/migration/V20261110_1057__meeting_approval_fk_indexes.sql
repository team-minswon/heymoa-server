-- 확정 기록(meeting_approvals)을 찾거나 지울 때 표 전체를 훑던 열에 인덱스를 둔다.
--
-- 1. meeting_approvals.project_id -- 프로젝트 삭제의 CASCADE 와, 프로젝트 지식 조회 대부분이 거는
--    `project_id = ? [and approval_version > ?]` 조건이 인덱스 없이 돌았다.
-- 2. 확정 기록을 가리키는 FK 셋 -- 확정 기록 한 행을 지울 때마다 자식 표를 FK 로 검사하는데, 셋 다 자식 열이
--    어떤 인덱스의 선두 열도 아니었다. 프로젝트 하나에 확정이 N 건이면 세 표를 N 번씩 훑는다.
--    meeting_reviews.approval_id 는 확정 결과 조회의 조인 조건이기도 하다.
--
-- 부분 인덱스로 줄이지 않는다 -- FK 검사가 타는지를 `IndexCoverageIT` 와 같은 기준(조건 없는 선두 열)으로 본다.
-- CONCURRENTLY 를 안 쓴다 -- V20260929_2224 와 같은 판단. 넷 다 수백~2만 행이다.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_meeting_approvals_project_version ON meeting_approvals (project_id, approval_version);
CREATE INDEX idx_meeting_reviews_approval ON meeting_reviews (approval_id);
CREATE INDEX idx_project_task_revisions_approval ON project_task_revisions (approval_id);
CREATE INDEX idx_meeting_review_items_ended_by_approval ON meeting_review_items (ended_by_approval_id);

-- 되돌리기: 데이터 무변경. 위 넷을 DROP INDEX 하면 된다.
