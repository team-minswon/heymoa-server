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

-- CASCADE는 부모 한 행마다 자식 테이블을 뒤진다. 자식의 FK 컬럼에 인덱스가 없으면 그 자리가
-- 매번 순차 스캔이 된다. 나머지 여섯은 이미 선두 컬럼으로 덮이지만 agent_chats.note_id만 없다 --
-- idx_agent_chats_user_id는 user_id뿐이고, uq_agent_chats_active_note는 (user_id, note_id)
-- 부분 인덱스라 note_id 단독 조건을 못 탄다.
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

-- agent_chat_approvals만 위 사슬로 못 온다. chat_id가 agent_chats와 note_shared_chats 둘 중
-- 하나를 가리키는 다형 참조라 FK를 걸 수 없기 때문이다.
--
-- 그래서 노트를 직접 가리키는 컬럼을 따로 둔다. 서비스가 삭제 전에 지우는 방식은 못 쓴다 --
-- 승인 등록(SSE 릴레이)이 별도 트랜잭션이라 삭제와 등록이 겹치면 요청자 ID와 summary가 고아로
-- 남는다. FK만이 그 경합을 막는다.
--
-- nullable인 이유: scope='WORKSPACE'인 개인 챗봇은 노트에 매이지 않는다(V10). 그 승인은
-- note_id가 NULL이고 노트 삭제와 무관하다.
--
-- 되돌리기: 제약과 컬럼을 지우면 된다. 백필은 채팅이 이미 사라진 행을 NULL로 남기는데,
-- 그 행들은 어차피 어느 노트 것인지 알 방법이 없다 -- 복원 대상이 아니다.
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
