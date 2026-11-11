-- APP-1583: 실제 녹음 시각은 보존하고 종료 회의의 업무 날짜만 선택적으로 지정합니다.
-- 되돌림: 애플리케이션을 이전 코드로 되돌리면 기존 실제 시각으로 읽습니다. 열과 업무 값은 보존합니다.
-- 허용 공간 설정은 새 지정을 차단할 뿐 이미 저장한 값의 표시를 끄지는 않습니다.
ALTER TABLE notes ADD COLUMN business_started_at timestamptz;
