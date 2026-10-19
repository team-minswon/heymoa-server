-- 삭제된 회의가 priorNotes에 들어 있던 요청의 늦은 결과를 차단합니다.
-- 삭제된 ID는 본문 없는 무효화 표식이며 FK로 삭제 회의를 붙잡지 않습니다.
-- 되돌리기: 새 코드를 먼저 되돌린 뒤 이 열을 제거합니다. 삭제한 입력 원문은 백업 없이는 복구할 수 없습니다.
ALTER TABLE meeting_analysis_requests ADD COLUMN invalidated_by_note_id VARCHAR(13);
