-- 화면 언어(PRO-65). 둘 다 NULL 이 「고르지 않음」이다 — 기존 행은 NULL 로 두고 덮지 않는다.
-- users.language: 계정 설정. web 이 쿠키보다 먼저 읽는다.
-- desktop_auth_flows.language: 데스크톱 앱이 로그인을 시작할 때 보낸 언어. 서버가 그리는 인증 완료 화면이 쓴다(구버전 앱은 NULL → 한국어).
-- 되돌리려면 두 열을 DROP 하면 된다. 잃는 것은 사용자가 고른 언어뿐이고 다른 값은 이 열을 읽지 않는다.
ALTER TABLE users
  ADD COLUMN language VARCHAR(2),
  ADD CONSTRAINT ck_users_language CHECK (language IN ('ko', 'en'));

ALTER TABLE desktop_auth_flows
  ADD COLUMN language VARCHAR(2),
  ADD CONSTRAINT ck_desktop_auth_flows_language CHECK (language IN ('ko', 'en'));
