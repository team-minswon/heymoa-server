-- 리프레시 토큰 회전의 유예 (APP-347).
--
-- 회전은 token 컬럼을 덮어쓰므로 옛 해시가 그 순간 사라진다. 그래서 같은 토큰으로 거의
-- 동시에 도착한 두 번째 요청은 세션을 못 찾고 거부됐다. 브라우저를 완전히 닫았다가 30분
-- (access token TTL) 뒤에 돌아오면 복원된 탭이 일제히 재발급을 치는데, 하나만 성공하고
-- 나머지는 이 경로로 떨어져 web이 쿠키를 지웠다 — 정상 경쟁이 로그아웃이 됐다.
--
-- 직전 해시를 짧은 유예 동안 남겨 두면 경쟁에서 진 요청도 "이 세션이 맞다"까지는 판정할 수
-- 있다. 유예 안이면 회전 없이 access token만 새로 주고, 유예 밖의 재사용만 침해로 본다.
--
-- 유니크는 token과 같은 이유다 — 서로 다른 세션이 같은 해시를 갖는 상태를 DB가 막는다.
-- Postgres는 NULL을 서로 다르게 보므로 회전한 적 없는 세션이 여럿이어도 걸리지 않는다.
ALTER TABLE sessions
  ADD COLUMN previous_token            VARCHAR(255),
  ADD COLUMN previous_token_expires_at TIMESTAMP(6) WITH TIME ZONE;

CREATE UNIQUE INDEX uk_sessions_previous_token
  ON sessions (previous_token);
