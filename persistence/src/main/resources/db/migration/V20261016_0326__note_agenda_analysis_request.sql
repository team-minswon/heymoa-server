-- 회의 뒤 분석이 안건을 마지막으로 쓴 요청. 0개로 확정해도 남아, 그 뒤 도착한 회의 중 확정을 거절하는 데 쓴다.
ALTER TABLE notes ADD COLUMN agenda_analysis_request_id VARCHAR(13);

-- 이미 분석이 안건을 쓴 노트를 채운다. 새 열이라 덮는 값은 없다. 분석이 0개로 확정한 노트는 흔적이 없어 비워 둔다.
UPDATE notes n
SET agenda_analysis_request_id = a.source_request_id
FROM (SELECT note_id, max(source_request_id) AS source_request_id
      FROM note_agendas WHERE source_request_id IS NOT NULL GROUP BY note_id) a
WHERE n.id = a.note_id;
