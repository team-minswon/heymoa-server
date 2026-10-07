-- APP-120: 회의 시작자 저장. 기존 노트는 시작자를 알 수 없어 null 유지 (종료는 멤버 누구나 규칙으로 안전).
ALTER TABLE notes
  ADD COLUMN meeting_started_by_user_id VARCHAR(13);
ALTER TABLE notes
  ADD CONSTRAINT fk_notes_meeting_starter FOREIGN KEY (meeting_started_by_user_id) REFERENCES users (id);
