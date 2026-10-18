-- 사용자가 답변을 읽은 시각(APP-1213). 기존 행은 null(= 안 읽음)로 둔다 — 아직 실제 사용자가 없어 채우지 않는다.
-- 읽음 판정은 answer_seen_at >= answered_at 이라 운영자가 답을 고쳐 answered_at 을 늦추면 다시 새 답변이 된다.
-- 운영자가 answer·answered_at 을 넣는 방식과 ck_feedbacks_answer 는 그대로다. 되돌리려면 이 열만 지우면 된다.
ALTER TABLE feedbacks
  ADD COLUMN answer_seen_at TIMESTAMP(6) WITH TIME ZONE;
