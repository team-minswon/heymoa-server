-- 계정 탈퇴 표시(PRO-69, APP-1377). users 행은 지우지 않는다 — 팀 기록(참석·승인·담당)을 가리키는 FK 가 20여 개라 행을 남기고
-- 이름 외 개인 데이터를 지운다. 이 열이 차 있으면 로그인·토큰·세션 발급이 거절되고, 사용자 id 로 고르는 메일 수신자에서 빠진다.
-- 되돌리기: 열을 지우면 된다(값이 있는 행은 탈퇴한 사용자라 되살릴 수 없다).
ALTER TABLE users
  ADD COLUMN deleted_at TIMESTAMP(6) WITH TIME ZONE;
