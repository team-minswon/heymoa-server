-- APP-767. 노트를 지우면 발화(transcript_segments)가 CASCADE 로 지워지고, 발화 한 행마다 그 발화를
-- 가리키는 표를 FK 로 검사한다. 아래 일곱 FK 는 자식 열이 어떤 인덱스의 선두 열도 아니라 검사가
-- 매 행 표 전체를 훑었다 -- 운영 롤백 EXPLAIN 에서 발화 175개 노트 삭제 355ms 의 대부분.
-- 동시 삭제가 몰리면 커넥션을 5초 넘게 쥐어 다른 요청까지 500 이 났다.
--
-- CONCURRENTLY 를 안 쓴다 -- V20260922_1257 과 같은 판단. 가장 큰 transcript_segments 도 수십 MB 라
-- 인덱스 생성 자체는 짧다. 다만 잠금은 커밋까지 쥐고, 앞선 긴 트랜잭션이 있으면 그 뒤에서 기다리는
-- 동안 뒤의 요청까지 줄을 선다. 그래서 잠금 대기에 상한을 건다 -- 넘으면 마이그레이션 전체가
-- 롤백되고 새 태스크 기동이 실패할 뿐, 도는 태스크는 그대로다. 다시 배포하면 된다.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_proposal_citations_transcript_segment_id ON proposal_citations (transcript_segment_id);
CREATE INDEX idx_meeting_review_item_citations_segment_id ON meeting_review_item_citations (segment_id);
CREATE INDEX idx_diarization_segment_mappings_segment_id ON diarization_segment_mappings (segment_id);
CREATE INDEX idx_project_summary_statement_source_evidence_segment_id
    ON project_summary_statement_source_evidence (segment_id);
CREATE INDEX idx_knowledge_relation_evidence_segment_id ON knowledge_relation_evidence (segment_id);
CREATE INDEX idx_transcript_segments_transcription_session_id ON transcript_segments (transcription_session_id);
CREATE INDEX idx_meeting_review_items_proposal_id_proposal_revision
    ON meeting_review_items (proposal_id, proposal_revision);

-- 같은 선두 열의 유니크·복합 인덱스가 이미 있는 것 다섯. 쓰기마다 값만 치른다.
DROP INDEX IF EXISTS idx_agent_chats_user_id;            -- idx_agent_chats_user_workspace_updated (user_id, …)
DROP INDEX IF EXISTS idx_tool_connections_workspace_id;  -- uq_tool_connections_workspace_provider (workspace_id, provider)
DROP INDEX IF EXISTS idx_speaker_assignments_note;       -- uk_speaker_assignments_note_label (note_id, speaker_label)
DROP INDEX IF EXISTS idx_meeting_item_evidence_item;     -- 유니크 (meeting_item_id, position) 등
DROP INDEX IF EXISTS idx_meeting_items_analysis;         -- 유니크 (analysis_id, kind, position)

-- 쓰던 워치독이 없어진 부분 인덱스 둘. 턴 워치독은 status IN (IN_PROGRESS, WAITING_APPROVAL) 로
-- uq_agent_chat_turns_live 를 타고, analysis_jobs 는 note_id 로만 찾는다.
DROP INDEX IF EXISTS ix_agent_chat_turns_stale;
DROP INDEX IF EXISTS idx_analysis_jobs_watchdog;

-- 되돌리기: 데이터 무변경. 위 CREATE 는 DROP INDEX 로, DROP 은 V8·V9·V23·V27·V34·V7 의
-- CREATE INDEX 를 그대로 다시 실행하면 된다.
