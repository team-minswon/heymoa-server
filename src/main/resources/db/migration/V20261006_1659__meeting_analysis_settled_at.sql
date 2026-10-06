-- 종결 콜백을 받은 시각입니다. 중간 콜백만 받고 멈춘 요청도 상한을 넘기면 만료로 기록되도록, 만료 스윕이 본문 유무 대신 이 값을 봅니다.
-- 이 칼럼 전에는 종결 콜백만 받았으므로 본문이 있는 행을 갱신 시각으로 채웁니다. 비어 있던 새 칼럼을 채우는 것이라 덮는 값은 없습니다.
ALTER TABLE meeting_analysis_requests
    ADD COLUMN settled_at TIMESTAMP(6) WITH TIME ZONE;

UPDATE meeting_analysis_requests
   SET settled_at = updated_at
 WHERE callback_body IS NOT NULL;
