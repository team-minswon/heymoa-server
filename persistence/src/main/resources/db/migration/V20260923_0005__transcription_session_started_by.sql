-- APP-685: 전사 세션에 소유자를 둔다.
--
-- 지금 세션에는 소유자 필드가 **아예 없다.** 그래서 「이 마이크의 주인만 끌 수 있다」를
-- notes.meeting_started_by_user_id 로 대신해 왔고, 그 한 컬럼이 ① 오디오를 보내는 기기의 주인
-- ② 재개할 수 있는 사람 ③ 회의록 관리자를 한꺼번에 뜻하게 됐다. 근거가 있는 것은 ① 뿐이다 —
-- 남의 마이크는 내가 못 끄기 때문이다. ②·③ 은 실사용에서 「회의를 끝낼 사람이 없다」로 나타났다.
--
-- 이 컬럼이 생기면 ① 이 세션으로 옮겨가고 notes.meeting_started_by_user_id 는 기록으로만 남는다.
--
-- 기존 행은 백필한다. 세션을 만드는 자리가 하나뿐이고 그 자리가 시작자만 통과시켰으므로
-- 「기존 모든 세션의 생성자 = 그 노트의 시작자」가 불변식이다.
-- NOT NULL 로 올리지 않는다 — V11 이전에 만들어진 노트는 시작자가 null 이라 백필해도 빈다.
--
-- 이전 애플리케이션 버전으로 되돌릴 때는 이 nullable 컬럼을 남긴다. Flyway가 이미 적용된
-- 마이그레이션은 재실행하지 않으므로 컬럼만 지우면 다음 신 버전 기동이 실패한다.
ALTER TABLE transcription_sessions
  ADD COLUMN started_by_user_id VARCHAR(13);

UPDATE transcription_sessions s
SET started_by_user_id = n.meeting_started_by_user_id
FROM notes n
WHERE n.id = s.note_id
  AND n.meeting_started_by_user_id IS NOT NULL;

ALTER TABLE transcription_sessions
  ADD CONSTRAINT fk_transcription_sessions_started_by FOREIGN KEY (started_by_user_id) REFERENCES users (id);
