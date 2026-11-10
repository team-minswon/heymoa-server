-- 회의 분석 요청 만료 스윕(1분 주기)이 타는 부분 인덱스를 지금 쿼리 조건에 맞춘다.
--
-- V20261006_1659 가 스윕 조건을 `callback_body IS NULL` 에서 `settled_at IS NULL` 로 바꿨는데 인덱스 조건은
-- V20261005_1655 그대로 남아, 플래너가 조건을 증명하지 못해 표 전체를 읽었다(운영 누적 순차 스캔 10.5만 회).
-- 스윕 쿼리는 `kind = 'ANALYSIS'` 를 리터럴로 낸다(JPQL enum 리터럴). 조건이 바뀌면 이 인덱스도 같이 바꾼다.
--
-- CONCURRENTLY 를 안 쓴다 -- V20260929_2224 와 같은 판단. 표가 수백 행이라 생성은 짧고, 잠금 대기에만 상한을 건다.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_meeting_analysis_requests_unsettled
    ON meeting_analysis_requests (created_at)
    WHERE kind = 'ANALYSIS' AND settled_at IS NULL AND rejected_at IS NULL AND expired_at IS NULL;

-- 옛 조건의 인덱스는 어느 쿼리도 못 탄다. 옛 인스턴스도 V20261006_1659 뒤로 같은 쿼리를 쓴다.
DROP INDEX idx_meeting_analysis_requests_expiry;

-- 되돌리기: 데이터 무변경. 새 인덱스를 DROP 하고 V20261005_1655 의 CREATE INDEX 를 다시 실행하면 된다.
