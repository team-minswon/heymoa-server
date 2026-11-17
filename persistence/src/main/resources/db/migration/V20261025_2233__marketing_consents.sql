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
