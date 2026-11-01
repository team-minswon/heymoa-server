-- 접수만 되고 종결되지 않은 run 을 1분마다 찾는다(RejectAbandonedTranscriptAnalysisRunsService). 열린 run 은 몇 건뿐이라
-- 부분 색인이 작고, 없으면 그 조회가 매 분 표 전체를 훑는다.
-- 되돌리려면 DROP INDEX idx_transcript_analysis_runs_in_progress; 이면 된다. 값을 바꾸지 않는다.
CREATE INDEX idx_transcript_analysis_runs_in_progress
  ON transcript_analysis_runs (created_at, id)
  WHERE completed_at IS NULL;
