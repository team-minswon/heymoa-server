-- 탈퇴 사유 통계의 시각을 날짜(KST 하루)로 내린다(PRO-69, APP-1420). 탈퇴 시각이 users.deleted_at 과 같은 순간이라 두 표를 시각으로
-- 맞대면 사유(자유 입력 포함)가 누구 것인지 드러난다. 통계에는 하루 단위면 충분하다.
-- 기존 시각은 날짜만 남기고 버린다 — 그 시각 자체가 재식별의 열쇠라 원본을 남길 자리를 두지 않는다. 되돌릴 수 없다(시각은 복원되지
-- 않는다). 날짜는 서비스 달력(Asia/Seoul) 기준이다.
ALTER TABLE account_deletion_reasons ADD COLUMN deleted_on DATE;
UPDATE account_deletion_reasons SET deleted_on = (deleted_at AT TIME ZONE 'Asia/Seoul')::date;
ALTER TABLE account_deletion_reasons ALTER COLUMN deleted_on SET NOT NULL;
ALTER TABLE account_deletion_reasons DROP COLUMN deleted_at;
