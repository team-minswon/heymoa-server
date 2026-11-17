CREATE TABLE user_mail_daily_counters
(
  user_id    VARCHAR(13)                 NOT NULL,
  cap_group  VARCHAR(30)                 NOT NULL,
  day        DATE                        NOT NULL,
  sent_count INT                         NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_user_mail_daily_counters PRIMARY KEY (user_id, cap_group, day),
  CONSTRAINT fk_user_mail_daily_counters_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
  CONSTRAINT ck_user_mail_daily_counters_sent_count CHECK (sent_count >= 0)
);
