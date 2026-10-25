-- 광고성 정보(제품 소식·혜택 메일) 수신 동의(APP-1392). 새 표라 기존 행을 덮지 않고, 되돌릴 때는 표를 지우면 된다.
-- 사용자 한 명당 최대 한 행이고 행이 없으면 동의하지 않은 것이다(옵트인, 기본 꺼짐). 알림 설정 「기본값으로 되돌리기」는 이 표를
-- 건드리지 않는다 — 법적 동의는 사용자 의사로만 바뀐다. agreed_at·withdrawn_at 은 마지막 동의·철회 일시이고(정보통신망법 제50조의
-- 처리 결과 통지·2년 재확인의 기준), updated_at 은 값이 실제로 바뀐 마지막 시각이다. 탈퇴 정리(UserDataPurgeStore)가 행을 지운다.
CREATE TABLE marketing_consents
(
  user_id      VARCHAR(13) NOT NULL,
  agreed       BOOLEAN     NOT NULL,
  agreed_at    TIMESTAMPTZ,
  withdrawn_at TIMESTAMPTZ,
  updated_at   TIMESTAMPTZ NOT NULL,
  CONSTRAINT pk_marketing_consents PRIMARY KEY (user_id),
  CONSTRAINT fk_marketing_consents_user FOREIGN KEY (user_id) REFERENCES users (id)
);
