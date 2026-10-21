-- 필수 문서(개인정보처리방침·이용약관) 동의 기록(APP-1276). 한 번 넣으면 바뀌지 않는다 — 같은 사용자·종류·버전은 한 행이고
-- 다시 동의해도 처음 동의한 시각이 남는다. 문서가 새 버전이 되면 새 행이 붙고 옛 버전 행은 증적으로 남는다.
-- 회원 탈퇴 흐름이 아직 없어 FK 는 다른 표처럼 CASCADE 없이 둔다. 탈퇴를 만들 때 보관·삭제를 그 이슈에서 정한다.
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
