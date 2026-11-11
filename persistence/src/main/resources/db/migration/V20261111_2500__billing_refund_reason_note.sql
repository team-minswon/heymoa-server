-- 운영자 환불의 사유(PRO-75, 2026-11-11 결정 「환불은 문의로만」). 문의를 받은 운영자가 적은 자유 글이고 PG 로 보내지 않는다(PG 에는 reason_code 를
-- 보낸다). 누가 실행했는지는 requested_by_user_id 다. 다른 출처(보상·대사)는 NULL 이라 NULL 허용 열만 더한다 — 기존 행을 건드리지 않는다.
-- 되돌릴 때는 이 열을 DROP 하면 된다.
ALTER TABLE billing_refunds ADD COLUMN reason_note VARCHAR(500);
