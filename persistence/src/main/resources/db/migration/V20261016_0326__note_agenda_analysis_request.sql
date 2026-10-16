-- 회의 뒤 분석이 안건을 마지막으로 쓴 요청. 0개로 확정해도 남아, 그 뒤 도착한 회의 중 확정을 거절하는 데 쓴다.
ALTER TABLE notes ADD COLUMN agenda_analysis_request_id VARCHAR(13);

-- 이미 분석 callback 을 받은 끝난 노트를 채운다. 새 열이라 덮는 값은 없다. 안건 행만으로는 0개 확정이나 기존 안건을
-- 이어 쓴 확정을 못 가려 callback 이 저장된 마지막 요청으로 넓게 잡는다. 안건을 쓰지 않은 요청까지 표시되지만, 그 노트는
-- 회의 중 확정이 409 를 받고 회의 뒤 확정이 스스로 안건을 붙이므로 결과가 같다.
UPDATE notes n
SET agenda_analysis_request_id = r.id
FROM (SELECT DISTINCT ON (note_id) note_id, id
      FROM meeting_analysis_requests
      WHERE callback_body IS NOT NULL
      ORDER BY note_id, id DESC) r
WHERE n.id = r.note_id
  AND n.meeting_status = 'ENDED';
