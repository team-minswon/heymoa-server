CREATE TABLE user_consents
(
  id               VARCHAR(13)                 NOT NULL,
  user_id          VARCHAR(13)                 NOT NULL,
  document_type    VARCHAR(20)                 NOT NULL,
  document_version VARCHAR(40)                 NOT NULL,
  agreed_at        TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_user_consents PRIMARY KEY (id),
  CONSTRAINT uk_user_consents_version UNIQUE (user_id, document_type, document_version),
  CONSTRAINT ck_user_consents_document_type CHECK (document_type IN ('PRIVACY', 'TERMS')),
  CONSTRAINT fk_user_consents_user FOREIGN KEY (user_id) REFERENCES users (id)
);
