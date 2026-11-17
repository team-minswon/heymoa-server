CREATE TABLE notification_settings
(
  user_id                   VARCHAR(13) NOT NULL,
  mute_all                  BOOLEAN     NOT NULL DEFAULT FALSE,
  mute_email                BOOLEAN     NOT NULL DEFAULT FALSE,
  unsubscribe_token_version INTEGER     NOT NULL DEFAULT 0,
  CONSTRAINT pk_notification_settings PRIMARY KEY (user_id),
  CONSTRAINT fk_notification_settings_user FOREIGN KEY (user_id) REFERENCES users (id)
);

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
