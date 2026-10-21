-- APP-1315 (PRO-67-I17). 사용자당 하루 메일 상한을 지키는 카운터(사용자, 상한 묶음, KST 날짜).
-- 중지 리마인더와 자동 종료 안내는 같은 묶음(paused_meeting)으로 함께 센다. 예약은 한 문장의 조건부 UPSERT 라
-- 인스턴스가 둘이어도 상한을 넘지 않고, 발송이 던지면 같은 트랜잭션이 롤백돼 예약도 돌아간다.
--
-- 새 표 하나만 더한다. 기존 행의 값은 덮지 않는다.
-- 되돌리기: 표를 DROP 하면 된다. 잃는 것은 오늘 몇 통 보냈는지뿐이다(지난 날짜 행은 상한 판단에 쓰지 않는다).

CREATE TABLE user_mail_daily_counters
(
  user_id    VARCHAR(13)                 NOT NULL,
  cap_group  VARCHAR(30)                 NOT NULL,
  day        DATE                        NOT NULL,
  sent_count INT                         NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  -- 사용자 FK 의 선두 열 인덱스 요건(IndexCoverageIT)도 이것이 채운다
  CONSTRAINT pk_user_mail_daily_counters PRIMARY KEY (user_id, cap_group, day),
  CONSTRAINT fk_user_mail_daily_counters_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
  CONSTRAINT ck_user_mail_daily_counters_sent_count CHECK (sent_count >= 0)
);
