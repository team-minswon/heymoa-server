CREATE INDEX idx_agent_chats_note_id ON agent_chats (note_id);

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

ALTER TABLE agent_chat_approvals
  ADD COLUMN note_id VARCHAR(13);

UPDATE agent_chat_approvals a
   SET note_id = c.note_id
  FROM (SELECT id, note_id FROM agent_chats
        UNION ALL
        SELECT id, note_id FROM note_shared_chats) c
 WHERE a.chat_id = c.id;

ALTER TABLE agent_chat_approvals
  ADD CONSTRAINT fk_agent_chat_approvals_note
    FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE;

CREATE INDEX idx_agent_chat_approvals_note_id ON agent_chat_approvals (note_id);
