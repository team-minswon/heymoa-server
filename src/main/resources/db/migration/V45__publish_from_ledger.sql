-- 노트 토픽 발행 표시를 outbox 표에서 원장 run 행으로 옮긴다.
--
-- 발행 대기 run 은 끝났고(completed_at) 거절되지 않았고(rejection_reason IS NULL) published_at 이
-- 빈 행이다. run 완료와 그 run 의 변경 행이 한 트랜잭션이라 발행 단위가 run 이고, 그래서
-- proposal_changes 에는 표시를 두지 않는다 — 그 표는 append-only 로 남는다.

ALTER TABLE transcript_analysis_runs
  ADD COLUMN published_at TIMESTAMP(6) WITH TIME ZONE;

-- 옛 outbox 에서 run 행(change_id IS NULL)이 발행됐으면 그 시각을 옮긴다.
-- 나머지는 전부 NULL 로 둔다 — 미발행 행이 남은 run, 옛 격리 행(failed_at)의 run, 변경도
-- outbox 행도 없는 run(거절·판 없음). 배포 뒤 스위퍼가 원장에서 다시 보내고, 보낼 것이 없는
-- run 은 표시만 한다. 중복 메시지는 web 이 (proposalId, revision)·runId 로 거른다.
UPDATE transcript_analysis_runs r
   SET published_at = o.published_at
  FROM context_outbox_events o
 WHERE o.run_id = r.id
   AND o.change_id IS NULL
   AND o.failed_at IS NULL
   AND o.published_at IS NOT NULL;

CREATE INDEX idx_transcript_analysis_runs_unpublished
  ON transcript_analysis_runs (completed_at, id)
  WHERE completed_at IS NOT NULL AND rejection_reason IS NULL AND published_at IS NULL;

-- 되돌리려면 이 표를 다시 만드는 마이그레이션이 필요하다. run 행은 published_at 에서 재구성할 수
-- 있지만 옛 격리 행의 failure_code 는 사라진다. 그 값을 읽는 코드가 없고 격리 경로도 없어 버린다.
DROP TABLE context_outbox_events;
