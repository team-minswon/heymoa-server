-- APP-1475. 접수만 되고 종결되지 않은 run 을 1분마다 찾는다(RejectAbandonedTranscriptAnalysisRunsService). 결과 색인은 열린 run
-- 몇 건뿐이지만, 만들 때는 표 전체를 읽는다. 운영 표 크기는 재지 않았다(운영 접속 없이 작성).
-- 기동 중 쓰기 잠금 대기와 생성 실행을 제한합니다. 넘으면 전체 트랜잭션이 롤백되고 새 태스크만 기동에 실패합니다.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5s';

CREATE INDEX idx_transcript_analysis_runs_in_progress
  ON transcript_analysis_runs (created_at, id)
  WHERE completed_at IS NULL;

-- 되돌리기: 행은 바꾸지 않습니다. DROP INDEX idx_transcript_analysis_runs_in_progress; 로 제거할 수 있습니다.
