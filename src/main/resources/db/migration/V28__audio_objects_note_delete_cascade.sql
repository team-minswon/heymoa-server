-- 소리가 남은 회의를 지울 수 없다 (APP-427 후속)
--
-- V25 가 `audio_objects` 를 만들면서 세션 FK 에 `ON DELETE CASCADE` 를 안 붙였다.
-- 노트 삭제는 `notes → transcription_sessions` 를 CASCADE 로 타고 내려가는데, 그 세션을
-- 참조하는 `audio_objects` 행이 남아 있어 **거기서 막힌다.**
--
--   ERROR: update or delete on table "transcription_sessions" violates foreign key
--          constraint "fk_audio_objects_session"   (SQLState 23503)
--
-- 소리를 남기기 시작한 뒤로 **소리가 있는 회의는 삭제가 통째로 실패한다.** 서비스는
-- 「노트 삭제 완료」를 찍고 끝나는데 커밋에서 터지므로, 로그만 보면 성공한 것처럼 보인다.
--
-- V18 이 세운 삭제 사슬(`note_delete_cascade`)에 이 표만 빠져 있었다. 같은 규칙으로 맞춘다.
--
-- ─────────────────────────────────────────────────────────────────────────────
-- 되돌리기
--
--   ALTER TABLE audio_objects DROP CONSTRAINT fk_audio_objects_session;
--   ALTER TABLE audio_objects ADD CONSTRAINT fk_audio_objects_session
--     FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id);
--
-- **행을 지우지 않는다.** 제약만 바꾸므로 되돌려도 데이터가 그대로다.
-- ─────────────────────────────────────────────────────────────────────────────

ALTER TABLE audio_objects DROP CONSTRAINT fk_audio_objects_session;

ALTER TABLE audio_objects
  ADD CONSTRAINT fk_audio_objects_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id)
    ON DELETE CASCADE;

-- **S3 오브젝트는 같이 안 지워진다.** 행만 사라지고 버킷의 조각은 남는다 — 그것을 지우는
-- 것은 수명주기 규칙이나 별도 정리 작업의 몫이고, 여기서 할 수 있는 일이 아니다.
