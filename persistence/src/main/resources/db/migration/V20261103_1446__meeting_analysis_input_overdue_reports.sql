-- APP-1482. 종료 뒤 분석 입력이 상한까지 준비되지 않은 회의를 노트마다 한 번만 ERROR 로 알린다
-- (RecoverUnrequestedMeetingAnalysisHandler). 행이 「이미 알렸다」 표시이고, server 여러 대·재기동에도 INSERT 충돌이 한 번을 지킨다.
-- 노트가 지워지면 CASCADE 로 사라진다.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '5s';

CREATE TABLE meeting_analysis_input_overdue_reports (
  note_id     VARCHAR(13) PRIMARY KEY,
  reported_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT fk_meeting_analysis_input_overdue_reports_note FOREIGN KEY (note_id) REFERENCES notes (id) ON DELETE CASCADE
);

-- 1분마다 최근 종료 회의를 찾는다. 종료 회의만 담는 부분 색인이다. 운영 notes 는 200~300행 규모라(코디네이터 확인, 직접 재지 않음)
-- CONCURRENTLY 없이 만들어도 위 5초 안에 끝난다고 본다. 넘으면 트랜잭션이 롤백되고 새 태스크만 기동에 실패한다.
CREATE INDEX idx_notes_meeting_ended_at ON notes (meeting_ended_at) WHERE meeting_status = 'ENDED';

-- 되돌리기: 기존 행은 바꾸지 않는다. DROP INDEX idx_notes_meeting_ended_at; DROP TABLE meeting_analysis_input_overdue_reports;
-- 표를 지우면 알린 기록이 사라져, 아직 조회 창(1일) 안이고 여전히 준비 전인 회의가 한 번 더 알린다.
