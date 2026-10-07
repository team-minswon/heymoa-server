-- APP-881. FAILED 현재 수를 종류별로 관측할 때 발행 완료 이력까지 반복해서 훑지 않게 합니다.
-- 기존 인덱스는 PENDING만 포함하므로 이 조회에 쓰이지 않습니다.
-- 기동 중 쓰기 잠금 대기와 생성 실행을 제한합니다. 넘으면 전체 트랜잭션이 롤백되고 새 태스크만 기동에 실패합니다.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5s';

CREATE INDEX idx_outbox_events_failed
    ON outbox_events (event_type)
    WHERE status = 'FAILED';

-- 되돌리기: 행은 바꾸지 않습니다. DROP INDEX idx_outbox_events_failed로 제거할 수 있습니다.
