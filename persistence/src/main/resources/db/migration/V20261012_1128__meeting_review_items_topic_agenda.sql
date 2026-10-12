-- 사람이 검토에서 주제 안에 더한 항목이 그 주제의 노트 안건 id 를 함께 기억한다(APP-925).
-- 회의 뒤 안건 확정 요약은 주제 번호가 안건 행의 순서라, 재분석이 안건을 빼면 번호가 당겨져 항목이 다른 주제에 붙는다.
-- 그래서 번호(topic_ordinal) 대신 이 열로 주제를 찾는다. 덮는 값은 없다: 기존 행은 null 이고 지금처럼 번호로 찾는다.
-- 되돌리기: 이 열을 지운다. 항목은 다시 번호로만 주제를 찾는다.
ALTER TABLE meeting_review_items ADD COLUMN topic_agenda_id VARCHAR(13);
