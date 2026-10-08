-- apply 거절 사유 식별자를 run 에 남긴다 (APP-507). 지금까지는 거절이 전부
-- CONTEXT_APPLY_INVALID 하나로 접혀 어느 검증에 걸렸는지 로그로도 행으로도 알 수 없었다.
--
-- 기존 거절 행은 사유를 복원할 근거가 없어 NULL 로 남는다 — 그래서 NOT NULL 을 걸지 않는다.
-- 되돌리기: 새 컬럼 하나라 새 마이그레이션으로 DROP COLUMN 하면 되고, 잃는 것은 사유 이력뿐이다.
ALTER TABLE context_classification_runs
  ADD COLUMN rejection_reason VARCHAR(64);
