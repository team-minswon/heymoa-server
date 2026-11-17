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
