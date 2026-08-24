-- 회의 종료 시각을 저장합니다 (APP-451). discovery 조회의 「최근 30분 내 종료」 창을 판정할
-- 값이 지금 어디에도 없습니다.
--
-- 세션의 마지막 ended_at 으로 파생하지 않습니다 — 세션 종료가 회의 종료가 아니고, 세션은
-- 재연결로 여러 번 끝나고 다시 열립니다.
--
-- nullable 이고 백필하지 않습니다. NULL 은 「아직 안 끝났거나 이 마이그레이션 이전에 끝난
-- 회의」입니다. 추정해서 채우면 채운 값과 원래 값을 구분할 수 없게 됩니다.
--
-- 되돌리기: ALTER TABLE notes DROP COLUMN meeting_ended_at;  (기존 행의 값을 덮지 않습니다)

ALTER TABLE notes
  ADD COLUMN meeting_ended_at TIMESTAMP(6) WITH TIME ZONE;
