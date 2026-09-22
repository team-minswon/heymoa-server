-- 성공한 요약이 어느 판의 것인지를 요약 행이 직접 든다.
--
-- 없을 때는 뒤 요청이 자리를 가져가면 앞 요청의 성공을 통째로 버렸다 — 판 9 가 성공해도
-- 사용자는 빈 FAILED 를 봤다 (APP-676). 판을 알아야 「더 새로운 성공만 덮는다」를 말할 수 있다.
--
-- 기존 행은 NULL 이다. NULL 이면 비교 없이 받는다 — 지금 성공 결과가 있는 행이 없어 손실이 없다.
-- 되돌리려면 두 열을 DROP 하면 된다. 데이터 손실은 없다.
ALTER TABLE project_concept_summaries
    ADD COLUMN success_description_revision BIGINT,
    ADD COLUMN success_approval_version BIGINT;
