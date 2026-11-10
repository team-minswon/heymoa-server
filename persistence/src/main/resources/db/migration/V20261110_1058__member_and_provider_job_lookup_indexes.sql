-- 선두 열이 안 맞아 인덱스를 못 타던 조회 둘.
--
-- 1. workspace_members.user_id -- 「내 워크스페이스 목록」이 `user_id = ?` 로 찾고 가입 순으로 정렬한다. 유니크가
--    (workspace_id, user_id) 라 user_id 만으로는 못 탄다. 정렬까지 인덱스로 끝나게 (user_id, created_at, id) 로 둔다.
-- 2. diarization_jobs.provider_job_id -- 화자 분리 webhook 과 결과 재조회가 업체 잡 ID 로 잡을 찾는다(잠금 조회 포함).
--    제출 전에는 NULL 이라 부분 인덱스다. 유니크로 두지 않는다 -- 업체가 ID 를 다시 쓰지 않는다는 보장을 우리가 갖고 있지 않다.
--
-- CONCURRENTLY 를 안 쓴다 -- V20260929_2224 와 같은 판단. 둘 다 수백 행이다.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_workspace_members_user_created ON workspace_members (user_id, created_at, id);
CREATE INDEX idx_diarization_jobs_provider_job ON diarization_jobs (provider_job_id) WHERE provider_job_id IS NOT NULL;

-- 되돌리기: 데이터 무변경. 위 둘을 DROP INDEX 하면 된다.
