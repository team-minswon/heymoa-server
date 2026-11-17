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
