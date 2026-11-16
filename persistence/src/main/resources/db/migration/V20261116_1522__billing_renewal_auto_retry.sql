-- APP-1629: 미납 유예 중 같은 갱신 회차를 같은 카드로 다시 청구하는 자동 재시도의 예약 시각과 횟수.
-- 새 열만 더한다. 기존 행은 예약이 없고(NULL) 횟수 0 이라 지금 미납 중인 구독은 자동 재시도에 들지 않는다(값을 덮지 않는다).
-- 「예약은 PAST_DUE 일 때만」은 도메인 모델이 지킨다. DB CHECK 를 두지 않는 것은 롤링 배포 중 이 열을 모르는 옛 작업자가 상태만
-- ACTIVE·ENDED 로 바꿔도 결과 TX 가 실패하지 않게 하려는 것이다(남은 예약은 새 작업자가 PAST_DUE 가 아니라서 읽지 않는다).
-- 되돌릴 때: 두 열을 지운다. 예약된 재시도는 사라지고 그 구독은 새 카드 등록이나 유예 끝을 기다린다.

ALTER TABLE billing_subscriptions ADD COLUMN auto_retry_at TIMESTAMPTZ;
ALTER TABLE billing_subscriptions ADD COLUMN auto_retries INTEGER NOT NULL DEFAULT 0;
