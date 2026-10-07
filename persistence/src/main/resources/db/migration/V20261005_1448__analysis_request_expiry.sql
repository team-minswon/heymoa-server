-- APP-874. 분석 요청의 12분 한도는 읽는 시점에 계산하는 값이라, 만료된 요청이 몇 건인지·만료 뒤 콜백이
-- 되돌린 요청이 몇 건인지 어디에도 남지 않았다. 기록 전용 열 둘을 더한다 — 흐름 판정(statusOf)은 그대로다.
--
--   expired_at        1분 스윕이 「한도를 넘겼는데 콜백이 없는 행」에 한 번 적는다(조건부 UPDATE).
--   late_callback_at  한도를 넘긴 뒤 수락한 콜백의 시각. 둘 다 있으면 만료로 보였다가 되돌아간 요청이다.
--
-- 프로젝트 쪽도 요청 행에 둔다. 읽기 판정의 generationRequestedAt 은 요청 행 created_at 을 조인한 값이라
-- 같은 시계이고, 요약 행에 두면 요청마다 덮여 이력이 안 남는다.
--
-- 새 열뿐이라 기존 값을 덮지 않는다. 기존 행은 NULL 로 남고, 롤링 배포 중 옛 인스턴스는 이 열을 몰라도 그대로 돈다.
-- ADD COLUMN 은 순간이지만 ACCESS EXCLUSIVE 를 잡으려고 콜백의 FOR UPDATE 트랜잭션 뒤에 설 수 있다 —
-- V20260929_2224 와 같은 판단으로 잠금 대기에 상한을 건다. 넘으면 새 태스크 기동만 실패하고 다시 배포하면 된다.
--
-- 되돌리기: 두 표에서 expired_at, late_callback_at 을 DROP COLUMN 하면 된다. 잃는 것은 기록뿐이다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE meeting_analysis_requests
    ADD COLUMN expired_at TIMESTAMPTZ,
    ADD COLUMN late_callback_at TIMESTAMPTZ;

ALTER TABLE project_analysis_requests
    ADD COLUMN expired_at TIMESTAMPTZ,
    ADD COLUMN late_callback_at TIMESTAMPTZ;
