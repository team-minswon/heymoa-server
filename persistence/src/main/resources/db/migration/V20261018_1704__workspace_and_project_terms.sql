-- 전사 용어 사전(PRO-61, APP-1187). 워크스페이스 단계와 프로젝트 단계 두 표다. 용어 한 줄이 한 행이고 id(TSID, 시간순) 순서가 곧
-- 더한 순서다. term 은 사용자가 쓴 표기, normalized_term 은 대소문자를 무시한 비교 키로 같은 사전 안에서 유일하다.
-- 새 표만 만들고 기존 행은 건드리지 않는다. 되돌리려면 두 표를 DROP 하면 된다(용어는 다른 곳에 복사되지 않는다).
-- normalized_term 이 term 보다 넓은 이유: 대문자로 접으면 글자 수가 늘어나는 문자가 있다(ﬃ→FFI, 최대 3배).
CREATE TABLE workspace_terms
(
  id              VARCHAR(13)                 NOT NULL,
  workspace_id    VARCHAR(13)                 NOT NULL,
  term            VARCHAR(40)                 NOT NULL,
  normalized_term VARCHAR(160)                 NOT NULL,
  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_workspace_terms PRIMARY KEY (id),
  CONSTRAINT uk_workspace_terms_term UNIQUE (workspace_id, normalized_term),
  CONSTRAINT fk_workspace_terms_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE
);

CREATE TABLE project_terms
(
  id              VARCHAR(13)                 NOT NULL,
  project_id      VARCHAR(13)                 NOT NULL,
  term            VARCHAR(40)                 NOT NULL,
  normalized_term VARCHAR(160)                 NOT NULL,
  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_project_terms PRIMARY KEY (id),
  CONSTRAINT uk_project_terms_term UNIQUE (project_id, normalized_term),
  CONSTRAINT fk_project_terms_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE
);
