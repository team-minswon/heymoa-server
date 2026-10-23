-- 탈퇴 사유 통계(PRO-69, APP-1381). 사용자와 떼어 낸 표다 — userId·이름·이메일·워크스페이스 id 를 두지 않는다. 사유 코드(고르지
-- 않으면 null), 기타 자유 입력(선택, 500자), 탈퇴 시각, 가입 뒤 지난 날 수만 남긴다. 탈퇴 정리(USER_DELETED)의 대상이 아니다.
-- 자유 입력은 개인정보가 섞일 수 있어 로그·오류·PostHog 어디에도 남기지 않는다.
-- 되돌리기: 표를 지우면 된다(통계만 잃는다).
CREATE TABLE account_deletion_reasons
(
  id                BIGINT GENERATED ALWAYS AS IDENTITY,
  reason_code       VARCHAR(30),
  detail            VARCHAR(500),
  deleted_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  days_since_signup INTEGER                     NOT NULL,
  CONSTRAINT pk_account_deletion_reasons PRIMARY KEY (id),
  CONSTRAINT ck_account_deletion_reasons_code CHECK (reason_code IN (
    'MISSING_FEATURE', 'SECURITY_CONCERN', 'TRANSCRIPTION_QUALITY', 'OTHER_SERVICE', 'RARELY_USED', 'OTHER'
  )),
  CONSTRAINT ck_account_deletion_reasons_days CHECK (days_since_signup >= 0)
);
