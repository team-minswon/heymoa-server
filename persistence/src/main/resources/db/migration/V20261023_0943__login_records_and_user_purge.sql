-- 로그인 기록(PRO-69, APP-1382). 로그인 성공(세션 발급)마다 사용자 id 와 시각만 한 줄 남기고 3개월 지나면 지운다. IP·기기는 남기지
-- 않는다(서버 로그 30일은 그대로). 탈퇴해도 3개월까지 남는다 — users 행은 지우지 않으므로 FK 가 그대로 맞다.
-- 되돌리기: 표를 지우면 된다(기록만 잃는다).
CREATE TABLE login_records
(
  id           BIGINT GENERATED ALWAYS AS IDENTITY,
  user_id      VARCHAR(13)                 NOT NULL,
  logged_in_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_login_records PRIMARY KEY (id),
  CONSTRAINT fk_login_records_user FOREIGN KEY (user_id) REFERENCES users (id)
);

CREATE INDEX idx_login_records_logged_in_at ON login_records (logged_in_at);
CREATE INDEX idx_login_records_user_id ON login_records (user_id);

-- 탈퇴한 사용자의 개인 데이터 정리(USER_DELETED)가 끝난 시각. 비어 있는 탈퇴자 수가 「미처리」 지표다.
-- 되돌리기: 열을 지우면 된다.
ALTER TABLE users
  ADD COLUMN data_purged_at TIMESTAMP(6) WITH TIME ZONE;

CREATE INDEX idx_users_deleted_at ON users (deleted_at) WHERE deleted_at IS NOT NULL;
