-- 노트 물리 삭제를 위해 노트에 매달린 FK 7개를 ON DELETE CASCADE로 바꾼다 (APP-335).
--
-- 왜 DB에 맡기나: 서비스가 자식을 순서대로 지우면 자식 테이블이 늘 때마다 그 서비스를 고쳐야
-- 하고, 빠뜨려도 컴파일이 안 잡는다. notes -> transcription_sessions -> transcript_segments 처럼
-- 2단이라 순서도 틀리기 쉽다. FK가 스스로 지키게 한다.
--
-- 되돌리기: 제약 재생성이므로 되돌릴 수 있다 -- 같은 이름으로 ON DELETE 절 없이 다시 만들면 된다.
-- 다만 이 마이그레이션 이후 지워진 행은 되돌릴 수 없다. 노트 삭제는 전사, 요약, 채팅을 통째로
-- 지운다. 복구 요구가 실제로 생기면 휴지통(소프트 삭제 + N일 후 물리 삭제)으로 승격한다.
--
-- 기존 행의 값은 하나도 덮지 않는다. 제약만 바꾼다.

ALTER TABLE transcription_sessions
  DROP CONSTRAINT fk_transcription_sessions_note,
  ADD CONSTRAINT fk_transcription_sessions_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

ALTER TABLE transcript_segments
  DROP CONSTRAINT fk_transcript_segments_session,
  ADD CONSTRAINT fk_transcript_segments_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id) ON DELETE CASCADE;

ALTER TABLE analysis_jobs
  DROP CONSTRAINT fk_analysis_jobs_note,
  ADD CONSTRAINT fk_analysis_jobs_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

ALTER TABLE agent_chats
  DROP CONSTRAINT fk_agent_chats_note,
  ADD CONSTRAINT fk_agent_chats_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

ALTER TABLE agent_chat_messages
  DROP CONSTRAINT fk_agent_chat_messages_chat,
  ADD CONSTRAINT fk_agent_chat_messages_chat
    FOREIGN KEY (chat_id) REFERENCES agent_chats (id) ON DELETE CASCADE;

ALTER TABLE note_shared_chats
  DROP CONSTRAINT fk_note_shared_chats_note,
  ADD CONSTRAINT fk_note_shared_chats_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

ALTER TABLE note_shared_chat_messages
  DROP CONSTRAINT fk_note_shared_chat_messages_chat,
  ADD CONSTRAINT fk_note_shared_chat_messages_chat
    FOREIGN KEY (chat_id) REFERENCES note_shared_chats (id) ON DELETE CASCADE;
