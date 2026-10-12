-- 회의 뒤 분석이 안건마다 보내는 한 줄 요약(APP-1074). 덮는 값은 없다: 기존 행은 null 이고 다음 분석 callback 이 채운다.
-- 되돌리기: 이 열을 지운다. 요약 화면은 첫 문장으로 대신 보인다.
ALTER TABLE note_agendas ADD COLUMN summary VARCHAR(1000);
