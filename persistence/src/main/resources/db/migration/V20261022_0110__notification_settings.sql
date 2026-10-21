-- 알림 설정 저장소(APP-1303, PRO-67-I08). 둘 다 새 표라 기존 행을 덮지 않고, 되돌릴 때는 두 표를 지우면 된다.
-- 행이 없으면 정책 표(코드 NotificationKind)의 기본값이다. 그래서 종류를 더해도 백필하지 않고, type 에 CHECK 를 두지 않는다.
-- 회원 탈퇴 흐름이 아직 없어 FK 는 user_consents 처럼 CASCADE 없이 둔다.

-- 사용자 한 명당 최대 한 행. unsubscribe_token_version 은 수신거부 링크(I13)를 사용자 단위로 한꺼번에 무효화하는 번호이고,
-- 「기본값으로 되돌리기」도 지우지 않는다(지우면 무효화한 옛 링크가 되살아난다).
CREATE TABLE notification_settings
(
  user_id                   VARCHAR(13) NOT NULL,
  mute_all                  BOOLEAN     NOT NULL DEFAULT FALSE,
  mute_email                BOOLEAN     NOT NULL DEFAULT FALSE,
  unsubscribe_token_version INTEGER     NOT NULL DEFAULT 0,
  CONSTRAINT pk_notification_settings PRIMARY KEY (user_id),
  CONSTRAINT fk_notification_settings_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- 사용자가 고른 (종류, 채널) 값. 전체 끄기는 이 행을 지우지 않고 가린다.
CREATE TABLE notification_preferences
(
  user_id VARCHAR(13) NOT NULL,
  type    VARCHAR(30) NOT NULL,
  channel VARCHAR(10) NOT NULL,
  enabled BOOLEAN     NOT NULL,
  CONSTRAINT pk_notification_preferences PRIMARY KEY (user_id, type, channel),
  CONSTRAINT ck_notification_preferences_channel CHECK (channel IN ('WEB', 'EMAIL')),
  CONSTRAINT fk_notification_preferences_user FOREIGN KEY (user_id) REFERENCES users (id)
);
