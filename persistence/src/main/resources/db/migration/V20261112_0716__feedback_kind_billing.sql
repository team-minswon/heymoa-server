-- 문의 종류에 결제·환불(BILLING)을 더한다(PRO-75, 2026-11-11 「환불은 문의로만」). feedbacks 는 이미 배포된 표라 V20261018_1200 을 고치지 않고
-- CHECK 를 갈아 끼운다. 기존 행은 넷 중 하나라 새 제약을 그대로 통과한다. 되돌리려면 BILLING 행이 없음을 확인한 뒤 옛 목록으로 다시 갈아 끼운다.
ALTER TABLE feedbacks DROP CONSTRAINT ck_feedbacks_kind;
ALTER TABLE feedbacks ADD CONSTRAINT ck_feedbacks_kind CHECK (kind IN ('INCIDENT', 'QUESTION', 'SUGGESTION', 'OTHER', 'BILLING'));
