-- 인덱스 없이 남은 외래키 열 둘.
--
-- proposal_changes.run_id -- V44 가 복합 PK (run_id, output_ordinal) 를 id 단독 PK 로 바꾸면서
-- run_id 를 앞세운 인덱스가 사라졌다. 남은 것은 (note_id, id) 뿐이라 실행 하나의 변경을 찾는
-- 문장이 표 전체를 훑는다. 받쳐 주는 조회: MeetingAnalysisSourceQueryDaoImpl(실행별 변경 수),
-- PublishTranscriptAnalysisRunService(발행 스위퍼), ProposalQueryDaoImpl.findChangeIdsByRunId.
--
-- diarization_turns.diarization_job_id -- 만들 때부터 (note_id, started_at_ms, ended_at_ms) 만
-- 있었다. 받쳐 주는 조회: DiarizationTurnJpaRepository 의 잡별 count·목록, 그리고 노트 삭제가
-- diarization_jobs 를 CASCADE 로 지울 때 자식을 찾는 FK 검사.
--
-- 두 표는 INSERT 만 있고 UPDATE·DELETE 가 없다. CONCURRENTLY 를 안 쓴다 -- 트랜잭션 밖 실행이
-- 필요해 Flyway 설정이 하나 더 드는데, 표가 작아(MB 단위) 잠금이 밀리초라 얻는 것이 없다.
--
-- 되돌리기: 데이터 무변경. 아래 두 문장으로 끝난다.
--   DROP INDEX idx_proposal_changes_run;
--   DROP INDEX idx_diarization_turns_job;
CREATE INDEX idx_proposal_changes_run ON proposal_changes (run_id);
CREATE INDEX idx_diarization_turns_job ON diarization_turns (diarization_job_id);
