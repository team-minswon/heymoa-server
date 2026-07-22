ALTER TABLE analysis_jobs
  ADD COLUMN retried_by_watchdog BOOLEAN NOT NULL DEFAULT FALSE;

-- 워치독의 분주 스캔(status in (PENDING,RUNNING) and updated_at < threshold)용 부분 인덱스.
-- 활성(미완결) 잡만 색인해 완료 잡이 쌓여도 스캔이 전체 테이블을 훑지 않게 한다.
CREATE INDEX idx_analysis_jobs_watchdog ON analysis_jobs (updated_at)
  WHERE status IN ('PENDING', 'RUNNING');
